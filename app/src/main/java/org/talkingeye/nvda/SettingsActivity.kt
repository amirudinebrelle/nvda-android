package org.talkingeye.nvda

import android.app.AlertDialog
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

/**
 * The settings NVDA owns, shown on Android.
 *
 * Every value is read from NVDA's own config and written straight back to it, so the reader and
 * this screen can never disagree. After each change the value is read again and shown as it really
 * is, so a change that did not stick is visible instead of silent.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var warning: TextView
    private lateinit var rateBar: SeekBar
    private lateinit var rateLabel: TextView
    private lateinit var pitchBar: SeekBar
    private lateinit var pitchLabel: TextView
    private lateinit var sayCapSwitch: Switch
    private lateinit var beepCapsSwitch: Switch
    private lateinit var synthField: EditText
    private lateinit var synthButton: Button
    private lateinit var voiceButton: Button
    private lateinit var volumeLabel: TextView
    private lateinit var volumeBar: SeekBar
    private lateinit var autoLanguageSwitch: Switch
    private lateinit var autoDialectSwitch: Switch
    private var synthIds: List<String> = emptyList()
    private var voiceIds: List<String> = emptyList()
    private lateinit var symbolButton: Button
    private lateinit var echoCharsSwitch: Switch
    private lateinit var echoWordsSwitch: Switch
    private lateinit var variantButton: Button
    private lateinit var rateBoostSwitch: Switch
    private lateinit var inflectionLabel: TextView
    private lateinit var inflectionBar: SeekBar
    private lateinit var spellingSwitch: Switch
    private lateinit var capPitchLabel: TextView
    private lateinit var capPitchBar: SeekBar
    private lateinit var dictionaryDefaultButton: Button
    private lateinit var dictionaryVoiceButton: Button
    private lateinit var dictionaryTempButton: Button
    private lateinit var symbolPronunciationButton: Button
    private lateinit var reportLanguageSwitch: Switch
    private lateinit var reportUnsupportedButton: Button
    private lateinit var delayedCharSwitch: Switch
    private lateinit var speechModeButton: Button
    private lateinit var cldrSwitch: Switch
    private lateinit var modernRegexSwitch: Switch
    private var variantIds: List<String> = emptyList()

    private var applying = false
    private var loaded = false
    private var currentSymbolLevel = 0
    private var rootScrollView: ScrollView? = null
    private var lastFocusedKey: String? = null
    private val keyedViews = HashMap<String, android.view.View>()
    private var gestureSearchQuery: String = ""
    private var gesturesRootColumn: LinearLayout? = null
    private val lastMenuChildByParent = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val section = intent.getStringExtra(EXTRA_SECTION) ?: SECTION_SPEECH
        val gesturesSection = section == SECTION_GESTURES
        val menuSection = section == SECTION_MENU
        val addonsSection = section == SECTION_ADDONS
        val speechSection = section != SECTION_KEYBOARD && !gesturesSection && !menuSection &&
            !addonsSection
        title = getString(
            when {
                gesturesSection -> R.string.settings_gestures_title
                menuSection -> R.string.settings_menu_title
                addonsSection -> R.string.settings_addons_title
                speechSection -> R.string.settings_speech_title
                else -> R.string.settings_keyboard_title
            },
        )

        warning = TextView(this).apply {
            textSize = 18f
            isFocusable = true
            visibility = TextView.GONE
        }

        rateLabel = TextView(this).apply { textSize = 20f }
        rateBar = SeekBar(this).apply {
            max = 100
            contentDescription = getString(R.string.settings_rate)
        }

        pitchLabel = TextView(this).apply { textSize = 20f }
        pitchBar = SeekBar(this).apply {
            max = 100
            contentDescription = getString(R.string.settings_pitch)
        }

        synthField = EditText(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            inputType = 0
            setTextIsSelectable(true)
            textSize = 20f
            maxLines = 3
            contentDescription = getString(R.string.settings_synth)
        }
        synthButton = Button(this).apply { text = getString(R.string.settings_change) }
        voiceButton = Button(this).apply { text = getString(R.string.settings_voice) }

        volumeLabel = TextView(this).apply { textSize = 20f }
        volumeBar = SeekBar(this).apply {
            max = 100
            contentDescription = getString(R.string.settings_volume)
        }

        autoLanguageSwitch = Switch(this).apply { text = getString(R.string.settings_auto_language) }
        autoDialectSwitch = Switch(this).apply { text = getString(R.string.settings_auto_dialect) }

        sayCapSwitch = Switch(this).apply { text = getString(R.string.settings_say_cap) }
        beepCapsSwitch = Switch(this).apply { text = getString(R.string.settings_beep_caps) }

        symbolButton = Button(this).apply {
            setOnClickListener { chooseSymbolLevel() }
        }

        echoCharsSwitch = Switch(this).apply { text = getString(R.string.settings_echo_chars) }
        echoWordsSwitch = Switch(this).apply { text = getString(R.string.settings_echo_words) }

        variantButton = Button(this).apply { text = getString(R.string.settings_variant) }
        rateBoostSwitch = Switch(this).apply { text = getString(R.string.settings_rate_boost) }
        spellingSwitch = Switch(this).apply { text = getString(R.string.settings_spelling) }

        inflectionLabel = TextView(this).apply { textSize = 20f }
        inflectionBar = SeekBar(this).apply {
            max = 100
            contentDescription = getString(R.string.settings_inflection)
        }
        capPitchLabel = TextView(this).apply { textSize = 20f }
        capPitchBar = SeekBar(this).apply {
            max = 100
            contentDescription = getString(R.string.settings_cap_pitch)
        }
        dictionaryDefaultButton = Button(this).apply {
            text = getString(R.string.settings_dictionary_default)
        }
        dictionaryVoiceButton = Button(this).apply {
            text = getString(R.string.settings_dictionary_voice)
        }
        dictionaryTempButton = Button(this).apply {
            text = getString(R.string.settings_dictionary_temp)
        }
        symbolPronunciationButton = Button(this).apply {
            text = getString(R.string.settings_symbol_pronunciation)
        }
        reportLanguageSwitch = Switch(this).apply { text = getString(R.string.settings_report_language) }
        reportUnsupportedButton = Button(this).apply { text = getString(R.string.settings_report_unsupported) }
        delayedCharSwitch = Switch(this).apply { text = getString(R.string.settings_delayed_char_desc) }
        speechModeButton = Button(this).apply { text = getString(R.string.settings_speech_mode) }
        cldrSwitch = Switch(this).apply { text = getString(R.string.settings_cldr) }
        modernRegexSwitch = Switch(this).apply { text = getString(R.string.settings_modern_regex) }

        val closeButton = Button(this).apply { text = getString(R.string.settings_close) }
        closeButton.setOnClickListener { finish() }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(warning)
            if (speechSection) {
                addView(TextView(this@SettingsActivity).apply {
                    text = getString(R.string.settings_synth)
                    textSize = 18f
                })
                addView(synthField)
                addView(synthButton)
                addView(voiceButton)
                addView(variantButton)
                addView(rateLabel)
                addView(rateBar)
                addView(rateBoostSwitch)
                addView(pitchLabel)
                addView(pitchBar)
                addView(inflectionLabel)
                addView(inflectionBar)
                addView(volumeLabel)
                addView(volumeBar)
                addView(spellingSwitch)
                addView(symbolButton)
                addView(TextView(this@SettingsActivity).apply {
                    text = getString(R.string.settings_dictionaries)
                    textSize = 18f
                })
                addView(dictionaryDefaultButton)
                addView(dictionaryVoiceButton)
                addView(dictionaryTempButton)
                addView(symbolPronunciationButton)
                addView(capPitchLabel)
                addView(capPitchBar)
                addView(sayCapSwitch)
                addView(beepCapsSwitch)
                addView(autoLanguageSwitch)
                addView(autoDialectSwitch)
                addView(reportLanguageSwitch)
                addView(reportUnsupportedButton)
                addView(delayedCharSwitch)
                addView(speechModeButton)
                addView(cldrSwitch)
                addView(modernRegexSwitch)
            } else if (gesturesSection) {
                addGestureRows(this)
            } else if (menuSection) {
                addMenuRows(this)
            } else if (addonsSection) {
                addAddonRows(this)
            } else {
                addView(echoCharsSwitch)
                addView(echoWordsSwitch)
            }
            addView(closeButton)
        }

        val scroll = ScrollView(this).apply { addView(column) }
        rootScrollView = scroll
        setContentView(scroll)

        rateBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                showRate(progress)
                if (fromUser && !applying) write("rate", progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        pitchBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                showPitch(progress)
                if (fromUser && !applying) write("pitch", progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        volumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                showVolume(progress)
                if (fromUser && !applying) write("volume", progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        autoLanguageSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("autoLanguage", checked)
        }

        autoDialectSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("autoDialect", checked)
        }

        reportLanguageSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("reportLanguage", checked)
        }
        delayedCharSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("delayedCharacterDescriptions", checked)
        }
        cldrSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("cldrData", checked)
        }
        modernRegexSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("modernRegex", checked)
        }
        reportUnsupportedButton.setOnClickListener { chooseReportUnsupported() }
        speechModeButton.setOnClickListener { chooseSpeechMode() }

        synthButton.setOnClickListener { chooseSynth() }
        voiceButton.setOnClickListener { chooseVoice() }

        sayCapSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("sayCap", checked)
        }

        beepCapsSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("beepCaps", checked)
        }

        echoCharsSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("echoChars", checked)
        }

        echoWordsSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("echoWords", checked)
        }

        variantButton.setOnClickListener { chooseVariant() }
        rateBoostSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("rateBoost", checked)
        }
        spellingSwitch.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            if (!applying) write("spelling", checked)
        }
        inflectionBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                showInflection(progress)
                if (fromUser && !applying) write("inflection", progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        capPitchBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                showCapPitch(progress)
                if (fromUser && !applying) write("capPitch", progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        dictionaryDefaultButton.setOnClickListener { SpeechLists.showDictionary(this, "default") }
        dictionaryVoiceButton.setOnClickListener { SpeechLists.showDictionary(this, "voice") }
        dictionaryTempButton.setOnClickListener { SpeechLists.showDictionary(this, "temp") }
        symbolPronunciationButton.setOnClickListener { SpeechLists.showSymbols(this) }
    }

    /**
     * One row per gesture, and every row reads as one sentence: the gesture, then what it does, or
     * that it is unavailable and why. A blind user hears the whole row, so a bare name would be
     * useless.
     */
    /** The commands, straight from NVDA's own catalogue in Python. */
    private fun commands(): Map<String, Pair<String, String>> {
        val out = LinkedHashMap<String, Pair<String, String>>()
        try {
            val data = JSONObject(module().callAttr("get_commands").toString())
            val list = data.optJSONArray("commands") ?: return out
            for (index in 0 until list.length()) {
                val entry = list.getJSONObject(index)
                out[entry.optString("id")] = Pair(entry.optString("label"), entry.optString("source"))
            }
        } catch (problem: Throwable) {
            Toast.makeText(this, "ERROR: " + problem, Toast.LENGTH_LONG).show()
        }
        return out
    }

    private fun commandLabel(commands: Map<String, Pair<String, String>>, id: String): String {
        val entry = commands[id] ?: return ""
        val suffix = if (entry.second == "port") getString(R.string.settings_port_command) else ""
        return entry.first + suffix
    }

    /**
     * NVDA's add-on manager: what is installed, install a package the user picks, enable, disable,
     * remove. NVDA's own addonHandler does the work in Python; this draws it and picks the file.
     */
    private fun addAddonRows(column: LinearLayout) {
        column.addView(
            TextView(this).apply {
                text = runModule("get_addon_restart_note")
                textSize = 16f
            },
        )
        val installButton = Button(this).apply {
            text = getString(R.string.settings_install_addon)
            setOnClickListener { pickAddonFile() }
        }
        column.addView(installButton)
        // The store is its own window, the way NVDA keeps it separate from the manager.
        column.addView(
            Button(this).apply {
                text = getString(R.string.settings_store_open)
                setOnClickListener {
                    startActivity(
                        android.content.Intent(
                            this@SettingsActivity,
                            org.talkingeye.nvda.settings.AddonStoreActivity::class.java,
                        ),
                    )
                }
            },
        )

        val data = try {
            JSONObject(module().callAttr("get_addons").toString())
        } catch (problem: Throwable) {
            Toast.makeText(this, "ERROR: " + problem, Toast.LENGTH_LONG).show()
            null
        }
        val addons = data?.optJSONArray("addons")
        if (addons == null || addons.length() == 0) {
            column.addView(TextView(this).apply { text = getString(R.string.settings_no_addons); textSize = 18f })
            return
        }
        for (index in 0 until addons.length()) {
            val addon = addons.getJSONObject(index)
            val name = addon.optString("name")
            val summary = addon.optString("summary")
            val version = addon.optString("version")
            val enabled = addon.optBoolean("enabled", false)
            val state = getString(
                if (enabled) R.string.settings_addon_enabled else R.string.settings_addon_disabled,
            )
            val sentence = summary.ifEmpty { name } + " " + version + ": " + state
            column.addView(
                Button(this).apply {
                    text = sentence
                    contentDescription = sentence
                    setOnClickListener { chooseAddonAction(name, enabled) }
                },
            )
        }
    }

    private fun chooseAddonAction(name: String, enabled: Boolean) {
        val labels = arrayOf(
            getString(if (enabled) R.string.settings_disable else R.string.settings_enable),
            getString(R.string.settings_remove),
        )
        AlertDialog.Builder(this)
            .setTitle(name)
            .setItems(labels) { _, which ->
                val result = try {
                    if (which == 0) {
                        module().callAttr("set_addon_enabled", name, !enabled).toString()
                    } else {
                        module().callAttr("remove_addon", name).toString()
                    }
                } catch (problem: Throwable) {
                    "ERROR: " + problem
                }
                say(if (result == "ok") runModule("get_addon_restart_note") else result)
                recreate()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    /** Let the user pick an .nvda-addon file, copy it where Python can read it, then install it. */
    private fun pickAddonFile() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_ADDON)
        } catch (missing: Throwable) {
            Toast.makeText(this, "ERROR: " + missing, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("startActivityForResult keeps this screen free of extra libraries")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_ADDON || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val target = java.io.File(cacheDir, "addon.nvda-addon")
        val copied = try {
            contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        } catch (problem: Throwable) {
            Toast.makeText(this, "ERROR: " + problem, Toast.LENGTH_LONG).show()
            false
        }
        if (!copied) {
            target.delete()
            return
        }
        // NVDA shows the add-on's own details and asks before anything is installed, so the
        // package is read first and nothing is written until the user says yes.
        val manifest = try {
            JSONObject(
                Python.getInstance().getModule("addon_store")
                    .callAttr("read_manifest", target.absolutePath)
                    .toString(),
            )
        } catch (problem: Throwable) {
            JSONObject().put("ok", false).put("error", "ERROR: " + problem)
        }
        if (!manifest.optBoolean("ok", false)) {
            target.delete()
            say(manifest.optString("error", getString(R.string.settings_install_unreadable)))
            return
        }
        confirmInstall(
            name = manifest.optString("name", ""),
            version = manifest.optString("version", ""),
            author = manifest.optString("author", ""),
            summary = manifest.optString("summary", ""),
            description = manifest.optString("description", ""),
            onCancel = { target.delete() },
        ) {
            val result = try {
                module().callAttr("install_addon", target.absolutePath).toString()
            } catch (problem: Throwable) {
                "ERROR: " + problem
            } finally {
                target.delete()
            }
            say(if (result == "ok") runModule("get_addon_restart_note") else result)
            recreate()
        }
    }

    /**
     * The dialog NVDA shows before an add-on is installed, in NVDA's own wording: what the add-on
     * is, then the warning, then a yes that actually installs. Used for a picked file and for a
     * store download, so both paths ask the same question.
     */
    private fun confirmInstall(
        name: String,
        version: String,
        author: String,
        summary: String,
        description: String,
        onCancel: (() -> Unit)? = null,
        onYes: () -> Unit,
    ) {
        val shownSummary = summary.ifBlank { name }
        val details = getString(
            R.string.settings_install_details,
            shownSummary,
            name,
            version.ifBlank { "?" },
            description.ifBlank { "—" },
            author.ifBlank { "—" },
        )
        val message = getString(R.string.settings_install_confirm_ask) + "\n\n" + details
        say(getString(R.string.settings_install_confirm_title) + "\n" + message)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_install_confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.settings_install_yes) { _, _ -> onYes() }
            .setNegativeButton(R.string.settings_install_no) { _, _ -> onCancel?.invoke() }
            .setOnCancelListener { onCancel?.invoke() }
            .show()
    }

    /** NVDA's menu, drawn in its own order with its own names. */
    /** Where the menu screen is: the ids of the headers opened so far, outermost first. */
    private val menuPath = ArrayList<String>()

    /** The column the menu is drawn in, so a level change can redraw just that column. */
    private var menuColumn: LinearLayout? = null

    /**
     * NVDA's menu is nested: تفضيلات holds the settings, أدوات holds the tools, مساعدة holds the
     * help. Drawn as one flat list it was unreadable, so the screen shows one level at a time and
     * a header that has items under it opens the next level, the way NVDA's own menu does.
     */
    private fun addMenuRows(column: LinearLayout) {
        menuColumn = column
        val items = try {
            JSONObject(module().callAttr("get_menu").toString()).optJSONArray("items")
        } catch (problem: Throwable) {
            Toast.makeText(this, "ERROR: " + problem, Toast.LENGTH_LONG).show()
            null
        } ?: return

        val parent = HashMap<String, String?>()
        val children = HashMap<String, MutableList<JSONObject>>()
        val stack = ArrayList<String>()
        for (index in 0 until items.length()) {
            val item = items.getJSONObject(index)
            val depth = item.optInt("depth", 0)
            val id = item.optString("id")
            while (stack.size > depth) stack.removeAt(stack.size - 1)
            val owner = if (depth == 0) null else stack.getOrNull(depth - 1)
            parent[id] = owner
            if (item.optString("kind") == "header") {
                while (stack.size < depth) stack.add("")
                if (stack.size == depth) stack.add(id) else stack[depth] = id
            }
            val key = owner ?: ""
            children.getOrPut(key) { ArrayList() }.add(item)
        }

        val rootId = children[""]?.firstOrNull()?.takeIf { it.optString("kind") == "header" }?.optString("id").orEmpty()
        val here = menuPath.lastOrNull() ?: rootId
        if (menuPath.isNotEmpty()) {
            column.addView(
                Button(this).apply {
                    val backLabel = getString(R.string.settings_back)
                    text = backLabel
                    contentDescription = backLabel
                    setOnClickListener {
                        val leavingId = menuPath.removeAt(menuPath.size - 1)
                        lastFocusedKey = "menu:$leavingId"
                        rebuild()
                    }
                },
            )
        }
        val level = children[here] ?: ArrayList()
        for (item in level) {
            val id = item.optString("id")
            val title = item.optString("title")
            val kind = item.optString("kind")
            val target = item.optString("target")
            val reason = item.optString("reason")
            val nested = children[id]
            if (kind == "header" && here.isEmpty()) {
                // The menu's own title is the screen's title, not a row.
                continue
            }
            if (kind == "header") {
                val hasChildren = !nested.isNullOrEmpty()
                if (!hasChildren) {
                    column.addView(
                        TextView(this).apply {
                            text = title
                            textSize = 18f
                            setPadding(0, 12, 0, 0)
                        },
                    )
                    continue
                }
                val subBtn = Button(this).apply {
                    val subLabel = getString(R.string.settings_submenu, title)
                    text = subLabel
                    contentDescription = subLabel
                    setOnClickListener {
                        lastMenuChildByParent[here] = "menu:$id"
                        lastFocusedKey = "menu:$id"
                        menuPath.add(id)
                        rebuild()
                    }
                }
                keyedViews["menu:$id"] = subBtn
                column.addView(subBtn)
                continue
            }
            val sentence = if (kind == "unavailable") {
                getString(R.string.settings_unavailable_item, title, reason)
            } else {
                title
            }
            val itemBtn = Button(this).apply {
                text = sentence
                contentDescription = sentence
                // Keep unported NVDA menu items clickable so tapping speaks their status/reason
                // instead of appearing unresponsive under Touch Exploration.
                isEnabled = true
                setOnClickListener {
                    lastFocusedKey = "menu:$id"
                    when (kind) {
                        "section" -> openSection(target)
                        "command" -> runCommand(target)
                        "info" -> say(runModule("get_about"))
                        else -> say(sentence)
                    }
                }
            }
            keyedViews["menu:$id"] = itemBtn
            column.addView(itemBtn)
        }
    }

    /** Redraw the menu column after moving a level, keeping the screen reader on the same place. */
    private fun rebuild() {
        val root = menuColumn
        if (root == null) {
            recreate()
            return
        }
        keyedViews.clear()
        root.removeAllViews()
        addMenuRows(root)
        val restored = lastFocusedKey?.let { keyedViews[it] }
            ?: if (root.childCount > 0) root.getChildAt(0) else null
        org.talkingeye.nvda.settings.SettingsControls.restoreAccessibilityFocus(rootScrollView, restored)
    }

    private fun openSection(section: String) {
        // NVDA's Preferences menu is its own screen now, and the two working categories open in
        // the settings window it owns; our gestures screen keeps its own section.
        when (section) {
            "preferences" -> {
                startActivity(android.content.Intent(this, org.talkingeye.nvda.settings.PreferencesScreen::class.java))
                return
            }
            "settings_general", "settings_speech", "settings_privacy", "settings_keyboard", "settings_touch" -> {
                val category = when (section) {
                    "settings_general" -> "general"
                    "settings_speech" -> "speech"
                    "settings_privacy" -> "privacy_security"
                    "settings_touch" -> "touch_interaction"
                    else -> "keyboard"
                }
                startActivity(
                    android.content.Intent(this, org.talkingeye.nvda.settings.NvdaSettingsActivity::class.java)
                        .putExtra(org.talkingeye.nvda.settings.NvdaSettingsActivity.EXTRA_CATEGORY, category),
                )
                return
            }
        }

        val intent = android.content.Intent(this, SettingsActivity::class.java)
        intent.putExtra(EXTRA_SECTION, section)
        startActivity(intent)
    }

    private fun runCommand(commandId: String) {
        try {
            val result = module().callAttr("run_command", commandId).toString()
            if (result != "ok") say(result)
        } catch (problem: Throwable) {
            Toast.makeText(this, "ERROR: " + problem, Toast.LENGTH_LONG).show()
        }
    }

    private fun runModule(name: String): String = try {
        module().callAttr(name).toString()
    } catch (problem: Throwable) {
        "ERROR: " + problem
    }

    /** Speak something through NVDA, so the reason is heard and not just shown. */
    private fun say(text: String) {
        try {
            module().callAttr("on_focus", text)
        } catch (problem: Throwable) {
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun addGestureRows(column: LinearLayout) {
        gesturesRootColumn = column
        keyedViews.clear()
        column.removeAllViews()
        val sdk = android.os.Build.VERSION.SDK_INT
        val commands = commands()
        val layout = GesturePrefs.touchLayout(this)
        val mode = GesturePrefs.touchMode(this)
        val layoutLabel = getString(
            if (layout == GesturePrefs.LAYOUT_NVDA) R.string.nvda_touch_layout_nvda else R.string.nvda_touch_layout_talkback,
        )
        val modeLabel = getString(
            if (mode == GesturePrefs.MODE_TEXT) R.string.nvda_touch_mode_text else R.string.nvda_touch_mode_object,
        )
        val layoutBtn = Button(this).apply {
            text = getString(R.string.nvda_touch_layout) + " " + layoutLabel
            contentDescription = text
            setOnClickListener {
                lastFocusedKey = "gesture_layout"
                val options = arrayOf(
                    getString(R.string.nvda_touch_layout_talkback),
                    getString(R.string.nvda_touch_layout_nvda),
                )
                val ids = arrayOf(GesturePrefs.LAYOUT_TALKBACK, GesturePrefs.LAYOUT_NVDA)
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.nvda_touch_layout)
                    .setSingleChoiceItems(options, ids.indexOf(layout)) { dialog, which ->
                        GesturePrefs.setTouchLayout(this@SettingsActivity, ids[which])
                        ReaderService.notifyServiceFlagsChanged()
                        dialog.dismiss()
                        refreshGesturesInPlace()
                    }
                    .setNegativeButton(R.string.settings_cancel, null)
                    .show()
            }
        }
        keyedViews["gesture_layout"] = layoutBtn
        column.addView(layoutBtn)

        if (layout == GesturePrefs.LAYOUT_NVDA) {
            val modeBtn = Button(this).apply {
                text = getString(R.string.nvda_touch_mode) + " " + modeLabel
                contentDescription = text
                setOnClickListener {
                    lastFocusedKey = "gesture_mode"
                    val options = arrayOf(
                        getString(R.string.nvda_touch_mode_object),
                        getString(R.string.nvda_touch_mode_text),
                    )
                    val ids = arrayOf(GesturePrefs.MODE_OBJECT, GesturePrefs.MODE_TEXT)
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle(R.string.nvda_touch_mode)
                        .setSingleChoiceItems(options, ids.indexOf(mode)) { dialog, which ->
                            GesturePrefs.setTouchMode(this@SettingsActivity, ids[which])
                            dialog.dismiss()
                            refreshGesturesInPlace()
                        }
                        .setNegativeButton(R.string.settings_cancel, null)
                        .show()
                }
            }
            keyedViews["gesture_mode"] = modeBtn
            column.addView(modeBtn)
        }

        val available = GestureCatalog.gestures.count { GestureSupport.gestureReason(it, sdk) == null }
        column.addView(
            TextView(this).apply {
                text = getString(R.string.settings_gestures_layout_mode, layoutLabel, modeLabel) +
                    "\n" + getString(R.string.settings_gestures_summary, GestureCatalog.gestures.size, available)
                textSize = 18f
            },
        )

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val searchBox = EditText(this).apply {
            hint = getString(R.string.settings_search_gestures)
            contentDescription = getString(R.string.settings_search_gestures)
            setSingleLine(true)
            setText(gestureSearchQuery)
        }
        column.addView(searchBox)
        column.addView(listContainer)

        fun renderList(query: String) {
            listContainer.removeAllViews()
            val q = query.trim().lowercase()
            var group = -1
            var matched = 0
            for (gesture in GestureCatalog.gestures) {
                val reason = GestureSupport.gestureReason(gesture, sdk, this)
                val assignedId = GesturePrefs.commandFor(this, gesture.id, layout, mode)
                val assigned = commandLabel(commands, assignedId)
                val title = gesture.title(this)
                val groupName = GestureCatalog.groups(this@SettingsActivity).getOrElse(gesture.group) { "" }
                if (q.isNotEmpty()) {
                    val hay = "$title $assigned $assignedId ${gesture.id} $groupName".lowercase()
                    if (!hay.contains(q)) continue
                }
                matched++
                if (gesture.group != group) {
                    group = gesture.group
                    listContainer.addView(
                        TextView(this@SettingsActivity).apply {
                            text = groupName
                            textSize = 18f
                            isFocusable = true
                            setPadding(0, 12, 0, 4)
                        },
                    )
                }
                val sentence = if (reason != null) {
                    getString(R.string.settings_unavailable_item, title, reason)
                } else {
                    title + ": " + if (assigned.isEmpty()) {
                        getString(R.string.settings_gesture_unassigned)
                    } else {
                        assigned
                    }
                }
                val rowBtn = Button(this).apply {
                    text = sentence
                    contentDescription = sentence
                    isEnabled = reason == null
                    setOnClickListener {
                        lastFocusedKey = "gesture:${gesture.id}"
                        chooseGestureAction(gesture, layout, mode)
                    }
                }
                keyedViews["gesture:${gesture.id}"] = rowBtn
                listContainer.addView(rowBtn)
            }
            if (matched == 0) {
                listContainer.addView(
                    TextView(this).apply {
                        text = getString(R.string.settings_no_matches)
                        textSize = 18f
                        isFocusable = true
                        setPadding(0, 12, 0, 12)
                    },
                )
            }
        }

        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                gestureSearchQuery = s?.toString().orEmpty()
                renderList(gestureSearchQuery)
            }
        })

        renderList(gestureSearchQuery)
        column.addView(
            Button(this).apply {
                text = getString(R.string.settings_reset_gestures)
                setOnClickListener {
                    lastFocusedKey = "gesture_reset"
                    GesturePrefs.reset(this@SettingsActivity, layout)
                    refreshGesturesInPlace()
                }
            }.also { keyedViews["gesture_reset"] = it },
        )
    }

    private fun refreshGesturesInPlace() {
        val column = gesturesRootColumn ?: run {
            recreate()
            return
        }
        addGestureRows(column)
        val target = lastFocusedKey?.let { keyedViews[it] }
        org.talkingeye.nvda.settings.SettingsControls.restoreAccessibilityFocus(rootScrollView, target)
    }

    /** Pick what a gesture does, with live search box and focus restoration. */
    private fun chooseGestureAction(gesture: GestureInfo, layout: String, mode: String) {
        val allNames = ArrayList<String>()
        val allIds = ArrayList<String>()
        allNames.add(getString(R.string.settings_gesture_unassigned))
        allIds.add(GestureCatalog.UNASSIGNED)
        val commands = commands()
        for ((id, _) in commands) {
            allIds.add(id)
            allNames.add(commandLabel(commands, id))
        }
        val current = GesturePrefs.commandFor(this, gesture.id, layout, mode)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = org.talkingeye.nvda.settings.SettingsControls.dp(this@SettingsActivity, 12)
            setPadding(pad, pad, pad, 0)
        }
        val searchField = EditText(this).apply {
            hint = getString(R.string.settings_search_functions)
            contentDescription = getString(R.string.settings_search_functions)
            setSingleLine(true)
        }
        val listView = android.widget.ListView(this).apply {
            choiceMode = android.widget.ListView.CHOICE_MODE_SINGLE
        }
        container.addView(
            searchField,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        container.addView(
            listView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                org.talkingeye.nvda.settings.SettingsControls.dp(this, 360),
            ),
        )

        var filteredIds = ArrayList<String>()
        var filteredNames = ArrayList<String>()
        fun updateFilter(query: String) {
            val q = query.trim().lowercase()
            filteredIds = ArrayList()
            filteredNames = ArrayList()
            for (i in allIds.indices) {
                val id = allIds[i]
                val name = allNames[i]
                if (q.isEmpty() || name.lowercase().contains(q) || id.lowercase().contains(q)) {
                    filteredIds.add(id)
                    filteredNames.add(name)
                }
            }
            val adapter = android.widget.ArrayAdapter(
                this,
                android.R.layout.simple_list_item_single_choice,
                filteredNames,
            )
            listView.adapter = adapter
            val checkedIdx = filteredIds.indexOf(current)
            if (checkedIdx >= 0) {
                listView.setItemChecked(checkedIdx, true)
                listView.setSelection(checkedIdx)
            }
        }

        updateFilter("")
        searchField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateFilter(s?.toString().orEmpty())
            }
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(gesture.title(this))
            .setView(container)
            .setNegativeButton(R.string.settings_cancel, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in filteredIds.indices) {
                GesturePrefs.assign(this, gesture.id, filteredIds[position], layout, mode)
                lastFocusedKey = "gesture:${gesture.id}"
                dialog.dismiss()
                refreshGesturesInPlace()
            }
        }
        dialog.show()
    }

    private fun load() {
        val values = readSettings()
        if (values == null) {
            Toast.makeText(this, R.string.settings_needs_reader, Toast.LENGTH_LONG).show()
            showRate(rateBar.progress)
            showSymbolLevel(0)
            return
        }

        val booted = values.optBoolean("booted", false)
        warning.visibility = if (booted) TextView.GONE else TextView.VISIBLE
        if (!booted) warning.text = getString(R.string.settings_reader_off_warning)

        applying = true
        rateBar.progress = values.optInt("rate", 50)
        pitchBar.progress = values.optInt("pitch", 50)
        echoCharsSwitch.isChecked = values.optBoolean("echoChars", true)
        echoWordsSwitch.isChecked = values.optBoolean("echoWords", false)
        sayCapSwitch.isChecked = values.optBoolean("sayCap", false)
        beepCapsSwitch.isChecked = values.optBoolean("beepCaps", false)
        applying = false

        showRate(rateBar.progress)
        showPitch(pitchBar.progress)
        showSymbolLevel(values.optInt("symbolLevel", 0))
        showSynth(values)
        showVoice(values)
        showVariant(values)
        applying = true
        volumeBar.progress = values.optInt("volume", 100).coerceIn(0, 100)
        autoLanguageSwitch.isChecked = values.optBoolean("autoLanguage", true)
        autoDialectSwitch.isChecked = values.optBoolean("autoDialect", false)
        rateBoostSwitch.isChecked = values.optBoolean("rateBoost", false)
        spellingSwitch.isChecked = values.optBoolean("spelling", true)
        inflectionBar.progress = values.optInt("inflection", 50).coerceIn(0, 100)
        // NVDA stores the capital pitch change from -100 to 100; the bar shows 0 to 100.
        capPitchBar.progress = (values.optInt("capPitch", 30) + 100).coerceIn(0, 100) / 2
        reportLanguageSwitch.isChecked = values.optBoolean("reportLanguage", false)
        delayedCharSwitch.isChecked = values.optBoolean("delayedCharacterDescriptions", false)
        cldrSwitch.isChecked = values.optBoolean("cldrData", false)
        modernRegexSwitch.isChecked = values.optBoolean("modernRegex", false)
        applying = false
        showReportUnsupported(values)
        showSpeechMode(values)
        showVolume(volumeBar.progress)
        showInflection(inflectionBar.progress)
        showCapPitch(capPitchBar.progress)
    }

    private fun readSettings(): JSONObject? = try {
        JSONObject(module().callAttr("get_settings").toString())
    } catch (problem: Throwable) {
        null
    }

    /** Write one value, then read NVDA's config again so the screen shows what is really stored. */
    private fun write(name: String, value: Any) {
        val stored = if (name == "capPitch" && value is Int) value * 2 - 100 else value
        val result = try {
            module().callAttr("set_setting", name, stored).toString()
        } catch (problem: Throwable) {
            getString(R.string.settings_needs_reader)
        }
        if (result != "ok") {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show()
        }
        refresh()
    }

    private fun refresh() {
        val values = readSettings() ?: return
        applying = true
        rateBar.progress = values.optInt("rate", 50)
        pitchBar.progress = values.optInt("pitch", 50)
        echoCharsSwitch.isChecked = values.optBoolean("echoChars", true)
        echoWordsSwitch.isChecked = values.optBoolean("echoWords", false)
        sayCapSwitch.isChecked = values.optBoolean("sayCap", false)
        beepCapsSwitch.isChecked = values.optBoolean("beepCaps", false)
        applying = false
        showRate(rateBar.progress)
        showPitch(pitchBar.progress)
        showSymbolLevel(values.optInt("symbolLevel", 0))
        showSynth(values)
        showVoice(values)
        showVariant(values)
        applying = true
        volumeBar.progress = values.optInt("volume", 100).coerceIn(0, 100)
        autoLanguageSwitch.isChecked = values.optBoolean("autoLanguage", true)
        autoDialectSwitch.isChecked = values.optBoolean("autoDialect", false)
        rateBoostSwitch.isChecked = values.optBoolean("rateBoost", false)
        spellingSwitch.isChecked = values.optBoolean("spelling", true)
        inflectionBar.progress = values.optInt("inflection", 50).coerceIn(0, 100)
        capPitchBar.progress = (values.optInt("capPitch", 30) + 100).coerceIn(0, 100) / 2
        reportLanguageSwitch.isChecked = values.optBoolean("reportLanguage", false)
        delayedCharSwitch.isChecked = values.optBoolean("delayedCharacterDescriptions", false)
        cldrSwitch.isChecked = values.optBoolean("cldrData", false)
        modernRegexSwitch.isChecked = values.optBoolean("modernRegex", false)
        applying = false
        showReportUnsupported(values)
        showSpeechMode(values)
        showVolume(volumeBar.progress)
        showInflection(inflectionBar.progress)
        showCapPitch(capPitchBar.progress)
    }

    private fun showSynth(values: JSONObject) {
        val name = values.optString("synthName", values.optString("synth", ""))
        synthField.setText(name)
        val synths = values.optJSONArray("synths")
        val ids = ArrayList<String>()
        if (synths != null) {
            for (index in 0 until synths.length()) {
                ids.add(synths.getJSONArray(index).optString(0))
            }
        }
        synthIds = ids
    }

    private fun showVoice(values: JSONObject) {
        val voices = values.optJSONArray("voices")
        val ids = ArrayList<String>()
        var label = getString(R.string.settings_voice)
        val current = values.optString("voice", "")
        if (voices != null) {
            for (index in 0 until voices.length()) {
                val entry = voices.getJSONArray(index)
                ids.add(entry.optString(0))
                if (entry.optString(0) == current) label = label + ": " + entry.optString(1)
            }
        }
        voiceIds = ids
        voiceButton.text = label
        voiceButton.contentDescription = label
        voiceButton.isEnabled = ids.isNotEmpty()
    }

    private fun showVolume(value: Int) {
        val text = getString(R.string.settings_rate_value, value)
        volumeLabel.text = getString(R.string.settings_volume) + ": " + text
        volumeBar.contentDescription = getString(R.string.settings_volume) + getString(R.string.reader_separator) + text
    }

    private fun chooseSynth() {
        val values = readSettings() ?: return
        val synths = values.optJSONArray("synths") ?: return
        val names = ArrayList<String>()
        val ids = ArrayList<String>()
        for (index in 0 until synths.length()) {
            val entry = synths.getJSONArray(index)
            ids.add(entry.optString(0))
            names.add(entry.optString(1))
        }
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_synth)
            .setSingleChoiceItems(names.toTypedArray(), ids.indexOf(values.optString("synth"))) { dialog, which ->
                write("synth", ids[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_close, null)
            .show()
    }

    private fun chooseVoice() {
        val values = readSettings() ?: return
        val voices = values.optJSONArray("voices") ?: return
        val names = ArrayList<String>()
        val ids = ArrayList<String>()
        for (index in 0 until voices.length()) {
            val entry = voices.getJSONArray(index)
            ids.add(entry.optString(0))
            names.add(entry.optString(1))
        }
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_voice)
            .setSingleChoiceItems(names.toTypedArray(), ids.indexOf(values.optString("voice"))) { dialog, which ->
                write("voice", ids[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_close, null)
            .show()
    }

    private fun showVariant(values: JSONObject) {
        val variants = values.optJSONArray("variants")
        val ids = ArrayList<String>()
        var label = getString(R.string.settings_variant)
        val current = values.optString("variant", "")
        if (variants != null) {
            for (index in 0 until variants.length()) {
                val entry = variants.getJSONArray(index)
                ids.add(entry.optString(0))
                if (entry.optString(0) == current) label = label + ": " + entry.optString(1)
            }
        }
        variantIds = ids
        variantButton.text = label
        variantButton.contentDescription = label
        variantButton.isEnabled = ids.isNotEmpty()
    }

    private fun showInflection(value: Int) {
        val text = getString(R.string.settings_rate_value, value)
        inflectionLabel.text = getString(R.string.settings_inflection) + ": " + text
        inflectionBar.contentDescription = getString(R.string.settings_inflection) + getString(R.string.reader_separator) + text
    }

    private fun showCapPitch(position: Int) {
        val percent = position * 2 - 100
        val text = getString(R.string.settings_rate_value, percent)
        capPitchLabel.text = getString(R.string.settings_cap_pitch) + ": " + text
        capPitchBar.contentDescription = getString(R.string.settings_cap_pitch) + getString(R.string.reader_separator) + text
    }

    private fun chooseVariant() {
        val values = readSettings() ?: return
        val variants = values.optJSONArray("variants") ?: return
        val names = ArrayList<String>()
        val ids = ArrayList<String>()
        for (index in 0 until variants.length()) {
            val entry = variants.getJSONArray(index)
            ids.add(entry.optString(0))
            names.add(entry.optString(1))
        }
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_variant)
            .setSingleChoiceItems(names.toTypedArray(), ids.indexOf(values.optString("variant"))) { dialog, which ->
                write("variant", ids[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_close, null)
            .show()
    }

    /** The three options NVDA offers for an unsupported language: speech, beep, off. */
    private fun chooseReportUnsupported() {
        val options = arrayOf("speech", "beep", "off")
        val labels = arrayOf(
            getString(R.string.settings_report_unsupported_speech),
            getString(R.string.settings_report_unsupported_beep),
            getString(R.string.settings_report_unsupported_off),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_report_unsupported)
            .setItems(labels) { _, which -> write("reportNotSupportedLanguage", options[which]) }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    /** NVDA's speech modes, with NVDA's own names for them. */
    private fun chooseSpeechMode() {
        val values = readSettings() ?: return
        val modes = values.optJSONArray("speechModes") ?: return
        val names = ArrayList<String>()
        val labels = ArrayList<String>()
        for (index in 0 until modes.length()) {
            val entry = modes.getJSONArray(index)
            names.add(entry.optString(0))
            labels.add(entry.optString(1))
        }
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_speech_mode)
            .setItems(labels.toTypedArray()) { _, which -> write("speechMode", names[which]) }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun showReportUnsupported(values: JSONObject) {
        val choice = values.optString("reportNotSupportedLanguage", "speech")
        val shown = when (choice) {
            "beep" -> getString(R.string.settings_report_unsupported_beep)
            "off" -> getString(R.string.settings_report_unsupported_off)
            else -> getString(R.string.settings_report_unsupported_speech)
        }
        reportUnsupportedButton.text = getString(R.string.settings_report_unsupported) + ": " + shown
    }

    private fun showSpeechMode(values: JSONObject) {
        val current = values.optString("speechMode", "talk")
        val modes = values.optJSONArray("speechModes")
        var shown = current
        if (modes != null) {
            for (index in 0 until modes.length()) {
                val entry = modes.getJSONArray(index)
                if (entry.optString(0) == current) shown = entry.optString(1)
            }
        }
        speechModeButton.text = getString(R.string.settings_speech_mode) + ": " + shown
    }

    private fun chooseSymbolLevel() {
        val labels = SYMBOL_LABELS.map { getString(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_symbol_level)
            .setSingleChoiceItems(labels, currentSymbolLevel) { dialog, which ->
                write("symbolLevel", which)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_close, null)
            .show()
    }

    private fun module() = Python.getInstance().getModule("reader")

    private fun showRate(value: Int) {
        val text = getString(R.string.settings_rate_value, value)
        rateLabel.text = getString(R.string.settings_rate) + ": " + text
        rateBar.contentDescription = getString(R.string.settings_rate) + getString(R.string.reader_separator) + text
    }

    private fun showPitch(value: Int) {
        val text = getString(R.string.settings_rate_value, value)
        pitchLabel.text = getString(R.string.settings_pitch) + ": " + text
        pitchBar.contentDescription = getString(R.string.settings_pitch) + getString(R.string.reader_separator) + text
    }

    private fun showSymbolLevel(value: Int) {
        currentSymbolLevel = value.coerceIn(0, SYMBOL_LABELS.size - 1)
        val text = getString(R.string.settings_symbol_level) + ": " + getString(SYMBOL_LABELS[currentSymbolLevel])
        symbolButton.text = text
        symbolButton.contentDescription = text
    }

    override fun onResume() {
        super.onResume()
        val key = lastFocusedKey
        val target = key?.let { keyedViews[it] }
        if (target != null) {
            org.talkingeye.nvda.settings.SettingsControls.restoreAccessibilityFocus(rootScrollView, target)
        }
        if (!DeviceStorage.ensurePythonStarted(this)) {
            Toast.makeText(this, R.string.settings_needs_reader, Toast.LENGTH_LONG).show()
            return
        }
        if (!loaded) {
            loaded = true
            load()
        }
    }

    companion object {
        const val EXTRA_SECTION = "section"
        const val SECTION_SPEECH = "speech"
        const val SECTION_KEYBOARD = "keyboard"
        const val SECTION_GESTURES = "gestures"
        const val SECTION_MENU = "menu"
        const val SECTION_ADDONS = "addons"
        private const val REQUEST_ADDON = 4711

        private val SYMBOL_LABELS = intArrayOf(
            R.string.settings_symbol_none,
            R.string.settings_symbol_some,
            R.string.settings_symbol_most,
            R.string.settings_symbol_all
        )
    }
}
