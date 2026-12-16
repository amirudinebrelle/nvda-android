package org.talkingeye.nvda

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import com.chaquo.python.Python
import java.util.ArrayDeque
import org.json.JSONObject
import java.util.Locale

class SpeechController(appContext: Context) {

    private class Utterance(val text: String, val flush: Boolean, val id: String)

    private val context = appContext.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var speaksArabic = false
    private var initGeneration = 0
    private var activeEnginePackage: String? = null
    private var recoveryAttempts = 0
    private var lastRecoveryAt = 0L

    @Volatile
    private var ready = false

    @Volatile
    private var speechRate = 1.0f

    @Volatile
    private var speechPitch = 1.0f

    @Volatile
    private var recovering = false

    @Volatile
    private var released = false

    @Volatile
    private var activeSpeak = false

    private val pending = ArrayDeque<Utterance>()
    private val pendingLock = Any()

    private val progressListener = object : UtteranceProgressListener() {

        override fun onStart(utteranceId: String?) {
            DiagnosticLog.detailed("SPEECH onStart id=$utteranceId")
        }

        override fun onDone(utteranceId: String?) {
            activeSpeak = false
            DiagnosticLog.detailed("SPEECH onDone id=$utteranceId")
            notifyPythonDone(utteranceId.orEmpty())
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            activeSpeak = false
            DiagnosticLog.detailed("SPEECH onStop id=$utteranceId interrupted=$interrupted")
            notifyPythonDone(utteranceId.orEmpty())
        }

        @Suppress("DEPRECATION")
        override fun onError(utteranceId: String?) {
            activeSpeak = false
            DiagnosticLog.add("SPEECH onError id=$utteranceId")
            notifyPythonDone(utteranceId.orEmpty())
            requestRecovery()
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            activeSpeak = false
            DiagnosticLog.add("SPEECH onError id=$utteranceId code=$errorCode")
            notifyPythonDone(utteranceId.orEmpty())
            requestRecovery()
        }
    }

    private fun notifyPythonDone(utteranceId: String) {
        if (utteranceId.isEmpty() || !Python.isStarted()) return
        try {
            Python.getInstance().getModule("reader").callAttr("on_speech_done", utteranceId)
        } catch (ignored: Throwable) {
        }
    }

    fun attach(onReady: () -> Unit) {
        val unlocked = DeviceStorage.isUserUnlocked(context)
        val saved = if (unlocked) savedEnginePackage() else null
        val targetEngine = when {
            !unlocked -> findSystemTtsPackage()
            !saved.isNullOrBlank() -> saved
            else -> null
        }
        Log.i(TAG, "attach() called, unlocked=$unlocked engine=${targetEngine ?: "system default"}")
        DiagnosticLog.info("SPEECH attach unlocked=$unlocked engine=${targetEngine ?: "system default"}")
        logAudioEnvironment("attach")
        createEngine(targetEngine, onReady)
    }

    private fun speechPrefs() = DeviceStorage.prefs(context, SPEECH_PREFS_FILE)

    private fun savedEnginePackage(): String? =
        speechPrefs().getString(KEY_ANDROID_TTS_ENGINE, null)?.takeIf { it.isNotBlank() && it != "default" }

    private fun savedVoiceName(): String? =
        speechPrefs().getString(KEY_ANDROID_TTS_VOICE, null)?.takeIf { it.isNotBlank() && it != "default" }

    private fun findSystemTtsPackage(): String? {
        return try {
            val probe = IntentLike@ android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            val resolved = context.packageManager.queryIntentServices(probe, 0)
            // Prefer Google TTS or any direct-boot/system TTS engine when credential storage is locked.
            val systemServices = resolved.filter {
                val appInfo = it.serviceInfo?.applicationInfo
                appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            }
            systemServices.firstOrNull { it.serviceInfo?.packageName == "com.google.android.tts" }
                ?.serviceInfo?.packageName
                ?: systemServices.firstOrNull()?.serviceInfo?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    private fun logAudioEnvironment(why: String) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val a11yVol = am.getStreamVolume(AudioManager.STREAM_ACCESSIBILITY)
            val a11yMax = am.getStreamMaxVolume(AudioManager.STREAM_ACCESSIBILITY)
            val musicVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val musicMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val btOutputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).count {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            DiagnosticLog.info(
                "audioEnv[$why] a11yVol=$a11yVol/$a11yMax musicVol=$musicVol/$musicMax ringer=${am.ringerMode} btOutputs=$btOutputs",
            )
        } catch (_: Throwable) {
        }
    }

    private fun createEngine(enginePackage: String?, onReady: () -> Unit) {
        val generation = ++initGeneration
        activeEnginePackage = enginePackage

        val listener = TextToSpeech.OnInitListener { status ->
            mainHandler.post { onEngineInit(generation, enginePackage, status, onReady) }
        }

        tts = if (enginePackage == null) {
            TextToSpeech(context, listener)
        } else {
            TextToSpeech(context, listener, enginePackage)
        }
    }

    private fun onEngineInit(
        generation: Int,
        enginePackage: String?,
        status: Int,
        onReady: () -> Unit
    ) {
        if (generation != initGeneration || released) return

        if (status != TextToSpeech.SUCCESS) {
            Log.e(TAG, "TTS init FAILED, status=$status, engine=${enginePackage ?: "system default"}")
            DiagnosticLog.add(
                "SPEECH init failed status=$status engine=${enginePackage ?: "system default"}"
            )

            if (enginePackage != null) {
                tts?.shutdown()
                tts = null
                createEngine(null, onReady)
            } else {
                recovering = false
                if (DIAGNOSTICS_ENABLED) {
                    showDiagnostic("Speech engine init failed: status=$status")
                }
                mainHandler.postDelayed({
                    if (generation == initGeneration && !released) recover()
                }, RETRY_DELAY_MS)
            }
            return
        }

        val defaultEngine = tts?.defaultEngine
        val engineList = tts?.engines.orEmpty()
        val engineSummary = engineList.joinToString("; ") { "${it.label} (${it.name})" }

        Log.i(TAG, "TTS init SUCCESS, default=$defaultEngine")
        Log.i(TAG, "installed engines:\n$engineSummary")
        DiagnosticLog.info("SPEECH init ok requested=${enginePackage ?: "default"} default=$defaultEngine engines=[$engineSummary]")

        if (DIAGNOSTICS_ENABLED) {
            showDiagnostic("Default: $defaultEngine\n\nInstalled engines:\n$engineSummary")
        }

        configureVoice()
        applySavedOrExplicitVoice(savedVoiceName())
        tts?.setSpeechRate(speechRate)
        tts?.setPitch(speechPitch)
        if (Python.isStarted()) {
            applyRateFromNvda()
        }
        tts?.setOnUtteranceProgressListener(progressListener)
        ready = true
        onReady()
        flushPending()
    }

    private fun requestRecovery() {
        mainHandler.post { recover() }
    }

    private fun recover() {
        if (released || recovering) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastRecoveryAt > RECOVERY_WINDOW_MS) {
            recoveryAttempts = 0
        }
        if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            DiagnosticLog.add("SPEECH recovery skipped: too many attempts")
            return
        }

        recoveryAttempts++
        lastRecoveryAt = now
        recovering = true
        ready = false
        DiagnosticLog.add("SPEECH recovering attempt=$recoveryAttempts")

        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (problem: Throwable) {
            Log.w(TAG, "old engine shutdown failed", problem)
        }

        createEngine(null) {
            recovering = false
            DiagnosticLog.add("SPEECH recovered")
        }

        val generation = initGeneration
        mainHandler.postDelayed({
            if (recovering && generation == initGeneration && !released) {
                DiagnosticLog.add("SPEECH init timed out")
                recovering = false
                recover()
            }
        }, INIT_TIMEOUT_MS)
    }

    private fun showDiagnostic(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(DIAG_CLIP_LABEL, text))
    }

    private fun configureVoice() {
        val engine = tts ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }

        val preferred = LocaleHelper.toLocale(context)
        val candidates = listOf(
            preferred,
            Locale.ENGLISH,
            Locale.getDefault(),
            Locale("ar"),
        ).distinctBy { it.toLanguageTag() }

        for (locale in candidates) {
            val result = engine.setLanguage(locale)
            val available = result == TextToSpeech.LANG_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE

            if (available) {
                speaksArabic = locale.language == "ar"
                Log.i(TAG, "language selected: ${locale.language}")
                DiagnosticLog.info("SPEECH language=${locale.toLanguageTag()}")
                return
            }
        }

        speaksArabic = false
        Log.w(TAG, "no candidate language available on this device")
    }

    /** Switch Android TTS voice language when NVDA language setting changes. */
    fun updateLanguage(nvdaLang: String) {
        val engine = tts ?: return
        val preferred = LocaleHelper.toLocale(context, nvdaLang)
        mainHandler.post {
            val result = engine.setLanguage(preferred)
            val available = result == TextToSpeech.LANG_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            if (available) {
                speaksArabic = preferred.language == "ar"
                Log.i(TAG, "TTS language updated: ${preferred.toLanguageTag()}")
            } else {
                configureVoice()
            }
        }
    }

    /** Return JSON array of installed Android TTS engines: [["default", "..."], [pkg, label], ...]. */
    fun getEnginesJson(): String {
        val arr = org.json.JSONArray()
        arr.put(org.json.JSONArray().put("default").put(context.getString(R.string.nvda_option_default)))
        val list = try {
            val fromTts = tts?.engines.orEmpty()
            if (fromTts.isNotEmpty()) {
                fromTts.map { it.name to it.label }
            } else {
                val probe = android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
                context.packageManager.queryIntentServices(probe, 0).mapNotNull { ri ->
                    val pkg = ri.serviceInfo?.packageName ?: return@mapNotNull null
                    val label = ri.loadLabel(context.packageManager)?.toString()?.ifBlank { pkg } ?: pkg
                    pkg to label
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
        val seen = HashSet<String>()
        for ((pkg, label) in list) {
            if (pkg.isBlank() || !seen.add(pkg)) continue
            arr.put(org.json.JSONArray().put(pkg).put(label.ifBlank { pkg }))
        }
        return arr.toString()
    }

    /** Return JSON array of voices supported by the active Android TTS engine. */
    fun getVoicesJson(): String {
        val arr = org.json.JSONArray()
        arr.put(org.json.JSONArray().put("default").put(context.getString(R.string.nvda_option_default)))
        val engine = tts ?: return arr.toString()
        val voices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        val preferredLang = LocaleHelper.toLocale(context).language
        val sorted = voices.sortedWith(
            compareByDescending<android.speech.tts.Voice> { it.locale?.language == preferredLang }
                .thenBy { it.isNetworkConnectionRequired }
                .thenBy { it.locale?.displayName ?: "" }
                .thenBy { it.name },
        )
        for (v in sorted) {
            val loc = v.locale?.displayName?.takeIf { it.isNotBlank() } ?: v.locale?.toLanguageTag().orEmpty()
            val label = if (loc.isNotBlank()) "$loc — ${v.name}" else v.name
            arr.put(org.json.JSONArray().put(v.name).put(label))
        }
        return arr.toString()
    }

    /** Switch the active Android TTS engine package ("default" uses system default). */
    fun setEngine(enginePkg: String?) {
        val normalized = enginePkg?.trim().orEmpty()
        val persisted = if (normalized.isEmpty() || normalized == "default") "" else normalized
        speechPrefs().edit().putString(KEY_ANDROID_TTS_ENGINE, persisted).apply()
        val target = persisted.ifEmpty { null }
        mainHandler.post {
            if (released) return@post
            val currentDefault = activeEnginePackage ?: tts?.defaultEngine
            if (tts != null && ready && ((target == null && activeEnginePackage == null) || target == currentDefault)) {
                return@post
            }
            ready = false
            recovering = true
            val old = tts
            tts = null
            try {
                old?.stop()
                old?.shutdown()
            } catch (_: Throwable) {
            }
            DiagnosticLog.info("SPEECH switching engine=${target ?: "system default"}")
            createEngine(target) {
                recovering = false
                DiagnosticLog.info("SPEECH engine switched ok engine=${target ?: "system default"}")
            }
        }
    }

    /** Select an Android TTS voice by name on the active engine. */
    fun setVoice(voiceName: String?) {
        val normalized = voiceName?.trim().orEmpty()
        val persisted = if (normalized.isEmpty() || normalized == "default") "" else normalized
        speechPrefs().edit().putString(KEY_ANDROID_TTS_VOICE, persisted).apply()
        mainHandler.post {
            if (persisted.isEmpty()) {
                configureVoice()
            } else {
                applySavedOrExplicitVoice(persisted)
            }
        }
    }

    private fun applySavedOrExplicitVoice(voiceName: String?) {
        if (voiceName.isNullOrBlank() || voiceName == "default") return
        val engine = tts ?: return
        try {
            val match = engine.voices?.firstOrNull { it.name == voiceName }
            if (match != null) {
                engine.voice = match
                speaksArabic = match.locale?.language == "ar"
                DiagnosticLog.info("SPEECH voice selected=${match.name} locale=${match.locale?.toLanguageTag()}")
            }
        } catch (_: Throwable) {
        }
    }

    fun getCurrentEngine(): String = savedEnginePackage() ?: "default"

    fun getCurrentVoice(): String = savedVoiceName() ?: "default"

    fun speak(text: String, flush: Boolean = true, utteranceId: String = newUtteranceId()) {
        if (text.isBlank()) {
            notifyPythonDone(utteranceId)
            return
        }

        val engine = tts
        if (!ready || engine == null) {
            synchronized(pendingLock) {
                if (pending.size >= MAX_PENDING_UTTERANCES) {
                    pending.removeFirst()
                }
                pending.addLast(Utterance(text, flush, utteranceId))
            }
            Log.w(TAG, "speak() deferred: ready=$ready recovering=$recovering")
            return
        }

        val queueMode = if (flush) {
            TextToSpeech.QUEUE_FLUSH
        } else {
            TextToSpeech.QUEUE_ADD
        }

        DiagnosticLog.detailed("SPEECH speak id=$utteranceId len=${text.length} flush=$flush")
        activeSpeak = true
        val result = engine.speak(text, queueMode, null, utteranceId)

        if (result == TextToSpeech.ERROR) {
            activeSpeak = false
            DiagnosticLog.add("SPEECH speak() returned ERROR id=$utteranceId")
            synchronized(pendingLock) {
                pending.addFirst(Utterance(text, flush, utteranceId))
            }
            requestRecovery()
            return
        }

        Log.i(TAG, "speak() engine result=$result length=${text.length} id=$utteranceId")
    }

    private fun flushPending() {
        val items = synchronized(pendingLock) {
            val copy = pending.toList()
            pending.clear()
            copy
        }
        for (item in items) {
            speak(item.text, item.flush, item.id)
        }
    }

    private fun newUtteranceId(): String = UTTERANCE_PREFIX + System.nanoTime()

    /**
     * Ask NVDA for the rate it has saved and use it on the new engine. NVDA's synth driver pushes
     * the rate whenever it changes, but that can happen before this engine exists, so the value is
     * picked up again here.
     */
    private fun applyRateFromNvda() {
        Thread {
            try {
                val json = Python.getInstance().getModule("reader").callAttr("get_settings").toString()
                val values = JSONObject(json)
                val rate = values.optInt("rate", 50)
                val pitch = values.optInt("pitch", 50)
                val rateScale = (rate / 50.0).toFloat().coerceIn(0.5f, 3.0f)
                val pitchScale = (pitch / 50.0).toFloat().coerceIn(0.5f, 2.0f)
                mainHandler.post {
                    setRate(rateScale)
                    setPitch(pitchScale)
                }
            } catch (ignored: Throwable) {
            }
        }.start()
    }

    /** Speed for everything spoken from here on. 1.0 is the engine's normal speed. */
    fun setRate(scale: Float) {
        speechRate = scale
        tts?.setSpeechRate(scale)
    }

    /** Pitch for everything spoken from here on. 1.0 is the engine's normal pitch. */
    fun setPitch(scale: Float) {
        speechPitch = scale
        tts?.setPitch(scale)
    }

    fun speakStarted() {
        speak(if (LocaleHelper.isArabic(context)) STARTED_AR else STARTED_EN)
    }

    fun speakStopped() {
        speak(if (LocaleHelper.isArabic(context)) STOPPED_AR else STOPPED_EN)
    }

    fun stop() {
        synchronized(pendingLock) {
            pending.clear()
        }
        if (activeSpeak) {
            activeSpeak = false
            tts?.stop()
        }
    }

    /** Reload TTS engines once user unlocks credential storage so third-party engines become visible. */
    fun onUserUnlocked() {
        mainHandler.post {
            if (!released) {
                DiagnosticLog.info("SPEECH reloading engine after user unlock")
                reinit()
            }
        }
    }

    fun isReady(): Boolean = ready

    /**
     * Throw the engine away and build a fresh one. Used when another screen reader has had the
     * TTS engine for a while: the old binding stays dead after it lets go, so a new one is needed
     * before we can speak again.
     */
    fun reinit() {
        if (released) return

        ready = false
        recovering = true
        recoveryAttempts = 0

        // Anything still waiting will never be spoken, so NVDA must be told it is over,
        // otherwise its speech manager waits for indexes that never come back.
        val dropped = synchronized(pendingLock) {
            val copy = pending.toList()
            pending.clear()
            copy
        }
        for (item in dropped) {
            notifyPythonDone(item.id)
        }

        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (problem: Throwable) {
            Log.w(TAG, "old engine shutdown failed", problem)
        }

        val target = if (DeviceStorage.isUserUnlocked(context)) savedEnginePackage() else findSystemTtsPackage()
        Log.i(TAG, "reinit() called")
        createEngine(target) {
            recovering = false
            Log.i(TAG, "reinit() done")
        }
    }

    fun shutdown() {
        released = true
        initGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        synchronized(pendingLock) {
            pending.clear()
        }
        recovering = false

        tts?.let { engine ->
            engine.stop()
            engine.shutdown()
        }
        tts = null
        ready = false
    }

    private companion object {
        const val TAG = "TalkingEye"
        const val DIAGNOSTICS_ENABLED = false
        const val DIAG_CLIP_LABEL = "talkingeye-diagnostic"
        const val UTTERANCE_PREFIX = "talkingeye-"
        const val STARTED_AR = "العين المتكلمة تعمل الآن"
        const val STOPPED_AR = "العين المتكلمة تتوقف"
        const val STARTED_EN = "Talking Eye is on"
        const val STOPPED_EN = "Talking Eye is off"
        const val MAX_RECOVERY_ATTEMPTS = 3
        const val RECOVERY_WINDOW_MS = 30000L
        const val RETRY_DELAY_MS = 2000L
        const val INIT_TIMEOUT_MS = 6000L
        const val MAX_PENDING_UTTERANCES = 8
        const val SPEECH_PREFS_FILE = "gestures"
        const val KEY_ANDROID_TTS_ENGINE = "__pref_android_tts_engine"
        const val KEY_ANDROID_TTS_VOICE = "__pref_android_tts_voice"
    }
}