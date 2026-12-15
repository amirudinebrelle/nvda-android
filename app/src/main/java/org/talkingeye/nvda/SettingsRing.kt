package org.talkingeye.nvda

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import org.json.JSONObject

internal interface ReadingCallbacks {
    fun canAdjustFocus(): Boolean
    fun adjustFocus(increase: Boolean)
    fun moveObject(forward: Boolean)
    fun moveGranularity(unit: String, forward: Boolean)
    fun moveHeading(forward: Boolean)
    fun moveControl(forward: Boolean)
    fun moveContainer(forward: Boolean)
    fun cycleWindow(forward: Boolean)
}

/**
 * TalkBack-style Reading Control Ring unified with NVDA's speech settings.
 *
 * One gesture (e.g. three-finger swipe left/right) cycles between object navigation,
 * contextual SeekBar adjustment, text granularities (characters, words, lines, sentences,
 * paragraphs), structural navigation (headings, controls, containers, windows), and NVDA
 * speech settings (rate, pitch, volume, etc.). Swipe up/down acts on the selected mode.
 */
internal class SettingsRing(
    private val context: Context,
    private val speak: (String) -> Unit,
    private val reading: ReadingCallbacks,
) {

    private var currentId: String = MODE_DEFAULT

    private fun visibleSettings(): List<String> {
        val list = ArrayList<String>(ALL_SETTINGS.size)
        for (item in ALL_SETTINGS) {
            if (item == MODE_ADJUST && !reading.canAdjustFocus()) continue
            list.add(item)
        }
        return list
    }

    fun next() = move(1)

    fun previous() = move(-1)

    /**
     * Act on the currently selected ring item.
     * [forward] is true for SELECTED_SETTING_NEXT_ACTION (swipe down) and false for
     * SELECTED_SETTING_PREVIOUS_ACTION (swipe up).
     */
    fun change(forward: Boolean) {
        val active = resolveCurrentId()
        when (active) {
            MODE_DEFAULT -> {
                if (reading.canAdjustFocus()) {
                    reading.adjustFocus(increase = !forward)
                } else {
                    reading.moveObject(forward)
                }
            }
            MODE_ADJUST -> {
                if (reading.canAdjustFocus()) {
                    reading.adjustFocus(increase = !forward)
                } else {
                    currentId = MODE_DEFAULT
                    reading.moveObject(forward)
                }
            }
            "characters", "words", "lines", "sentences", "paragraphs" ->
                reading.moveGranularity(active, forward)
            "headings" -> reading.moveHeading(forward)
            "controls" -> reading.moveControl(forward)
            "containers" -> reading.moveContainer(forward)
            "windows" -> reading.cycleWindow(forward)
            else -> changeSpeechSetting(active, forward)
        }
    }

    private fun resolveCurrentId(): String {
        if (currentId == MODE_ADJUST && !reading.canAdjustFocus()) {
            currentId = MODE_DEFAULT
        }
        return currentId
    }

    private fun changeSpeechSetting(name: String, forward: Boolean) {
        val values = read()
        val increase = !forward
        when (name) {
            "rate", "pitch", "volume", "inflection" -> {
                val current = values.optInt(name, 50)
                val next = (current + if (increase) STEP else -STEP).coerceIn(0, 100)
                write(name, next)
                Log.i("TalkingEye", "ring speech " + name + "=" + next)
                DiagnosticLog.info("ring speech " + name + "=" + next)
                speak(label(name) + ": " + next)
            }
            "variant" -> cycleVariant(values, forward)
            "speechMode" -> {
                // NVDA's own cycle, in Python, so the exclusion list and the mode names are
                // NVDA's and not a second copy kept here.
                val result = try {
                    module().callAttr("cycle_speech_mode", forward).toString()
                } catch (problem: Throwable) {
                    problem.toString()
                }
                Log.i("TalkingEye", "ring speech speechMode=" + result)
                speak(label("speechMode") + ": " + speechModeLabel(read(), result))
            }
            "symbolLevel" -> {
                val current = values.optInt("symbolLevel", 0)
                val next = (current + if (increase) 1 else -1).coerceIn(0, 3)
                write(name, next)
                Log.i("TalkingEye", "ring speech symbolLevel=" + next)
                speak(label(name) + ": " + symbolLevelLabel(next))
            }
            else -> {
                val current = values.optBoolean(name, false)
                write(name, !current)
                Log.i("TalkingEye", "ring speech " + name + "=" + !current)
                val stateLabel = l10n().getString(if (!current) R.string.reader_on else R.string.reader_off)
                speak(label(name) + ": " + stateLabel)
            }
        }
    }

    private fun move(direction: Int) {
        val list = visibleSettings()
        if (list.isEmpty()) return
        val currentIndex = list.indexOf(currentId)
        val nextIndex = if (currentIndex < 0) {
            if (direction > 0) 0 else list.lastIndex
        } else {
            (currentIndex + direction + list.size) % list.size
        }
        currentId = list[nextIndex]
        Log.i("TalkingEye", "ring select -> " + currentId)
        DiagnosticLog.info("ring select -> " + currentId)
        if (currentId in NAVIGATION_MODES) {
            speak(label(currentId))
            return
        }
        val values = read()
        val shown = when (currentId) {
            "variant" -> variantName(values, values.optString("variant", ""))
            "speechMode" -> speechModeLabel(values, values.optString("speechMode", ""))
            "symbolLevel" -> symbolLevelLabel(values.optInt("symbolLevel", 0))
            "spelling", "rateBoost", "autoLanguage", "autoDialect" ->
                l10n().getString(if (values.optBoolean(currentId, false)) R.string.reader_on else R.string.reader_off)
            else -> values.optInt(currentId, 50).toString()
        }
        speak(label(currentId) + ": " + shown)
    }

    private fun cycleVariant(values: JSONObject, forward: Boolean) {
        val variants = values.optJSONArray("variants") ?: return
        if (variants.length() == 0) return
        val ids = ArrayList<String>()
        for (i in 0 until variants.length()) ids.add(variants.getJSONArray(i).optString(0))
        val current = ids.indexOf(values.optString("variant", ""))
        val next = if (current < 0) 0 else (current + (if (forward) 1 else -1) + ids.size) % ids.size
        write("variant", ids[next])
        speak(label("variant") + ": " + variantName(values, ids[next]))
    }

    /** The spoken name of a speech mode, in NVDA's own Arabic wording where it has one. */
    private fun speechModeLabel(values: JSONObject, name: String): String {
        val modes = values.optJSONArray("speechModes") ?: return name
        for (i in 0 until modes.length()) {
            val entry = modes.getJSONArray(i)
            if (entry.optString(0) == name) return entry.optString(1)
        }
        return name
    }

    private fun variantName(values: JSONObject, id: String): String {
        val variants = values.optJSONArray("variants") ?: return id
        for (i in 0 until variants.length()) {
            val entry = variants.getJSONArray(i)
            if (entry.optString(0) == id) return entry.optString(1)
        }
        return id
    }

    private fun read(): JSONObject = try {
        JSONObject(module().callAttr("get_settings").toString())
    } catch (problem: Throwable) {
        JSONObject()
    }

    private fun write(name: String, value: Any) {
        try {
            val result = module().callAttr("set_setting", name, value).toString()
            if (result != "ok") speak(result)
        } catch (problem: Throwable) {
            speak(problem.toString())
        }
    }

    private fun module() = Python.getInstance().getModule("reader")

    private fun l10n(): Context = LocaleHelper.localizedContext(context)

    private fun label(name: String): String = l10n().getString(
        when (name) {
            MODE_DEFAULT -> R.string.ring_mode_default
            MODE_ADJUST -> R.string.ring_mode_adjust
            "characters" -> R.string.ring_unit_characters
            "words" -> R.string.ring_unit_words
            "lines" -> R.string.ring_unit_lines
            "sentences" -> R.string.ring_unit_sentences
            "paragraphs" -> R.string.ring_unit_paragraphs
            "headings" -> R.string.ring_unit_headings
            "controls" -> R.string.ring_unit_controls
            "containers" -> R.string.ring_unit_containers
            "windows" -> R.string.ring_unit_windows
            "rate" -> R.string.settings_rate
            "pitch" -> R.string.settings_pitch
            "volume" -> R.string.settings_volume
            "inflection" -> R.string.settings_inflection
            "variant" -> R.string.settings_variant
            "symbolLevel" -> R.string.settings_symbol_level
            "spelling" -> R.string.settings_spelling
            "rateBoost" -> R.string.settings_rate_boost
            "autoLanguage" -> R.string.settings_auto_language
            "speechMode" -> R.string.settings_speech_mode
            else -> R.string.settings_auto_dialect
        },
    )

    private fun symbolLevelLabel(position: Int): String = l10n().getString(
        when (position.coerceIn(0, 3)) {
            0 -> R.string.settings_symbol_none
            1 -> R.string.settings_symbol_some
            2 -> R.string.settings_symbol_most
            else -> R.string.settings_symbol_all
        },
    )

    companion object {
        private const val STEP = 5
        private const val MODE_DEFAULT = "default"
        private const val MODE_ADJUST = "adjust"

        private val NAVIGATION_MODES = setOf(
            MODE_DEFAULT,
            MODE_ADJUST,
            "characters",
            "words",
            "lines",
            "sentences",
            "paragraphs",
            "headings",
            "controls",
            "containers",
            "windows",
        )

        private val ALL_SETTINGS = listOf(
            MODE_DEFAULT,
            MODE_ADJUST,
            "characters",
            "words",
            "lines",
            "sentences",
            "paragraphs",
            "headings",
            "controls",
            "containers",
            "windows",
            "rate",
            "pitch",
            "volume",
            "inflection",
            "variant",
            "symbolLevel",
            "spelling",
            "rateBoost",
            "autoLanguage",
            "autoDialect",
            "speechMode",
        )
    }
}
