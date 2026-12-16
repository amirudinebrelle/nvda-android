package org.talkingeye.nvda.settings

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONArray
import org.talkingeye.nvda.R

/**
 * NVDA's Speech settings panel: 24 items in the order of the spec.
 *
 * Item 0 fixed the list and the reader keys; Item 1 fills the body. Every control writes the
 * [SettingsDraft] only: Apply and OK decide when a value reaches the reader and Cancel can
 * put the old values back, so nothing here calls `set_setting`.
 */
object SpeechPanel {

    const val ITEM_COUNT = 24

    /** NVDA refuses a speech mode cycle with fewer than this many modes left in it. */
    private const val MIN_SPEECH_MODES = 2

    val items: List<SettingsCatalog.SettingsItem> = listOf(
        SettingsCatalog.SettingsItem("change", "synth", "C&hange"),
        SettingsCatalog.SettingsItem("voice", "voice", "&Voice"),
        SettingsCatalog.SettingsItem("variant", "variant", "V&ariant"),
        SettingsCatalog.SettingsItem("rate", "rate", "&Rate"),
        SettingsCatalog.SettingsItem("rate_boost", "rateBoost", "Rate boos&t"),
        SettingsCatalog.SettingsItem("pitch", "pitch", "&Pitch"),
        SettingsCatalog.SettingsItem("volume", "volume", "V&olume"),
        SettingsCatalog.SettingsItem("inflection", "inflection", "&Inflection"),
        SettingsCatalog.SettingsItem(
            "automatic_language_switching",
            "autoLanguage",
            "Automatic language switching (when supported)",
        ),
        SettingsCatalog.SettingsItem(
            "automatic_dialect_switching",
            "autoDialect",
            "Automatic dialect switching (when supported)",
        ),
        SettingsCatalog.SettingsItem(
            "report_language_changes",
            "reportLanguage",
            "Report language changes",
        ),
        SettingsCatalog.SettingsItem(
            "report_unsupported_language",
            "reportNotSupportedLanguage",
            "Report when switching to language is not s&upported by synthesizer",
        ),
        SettingsCatalog.SettingsItem(
            "symbol_level",
            "symbolLevel",
            "Punctuation/symbol &level:",
        ),
        SettingsCatalog.SettingsItem(
            "trust_voice_language",
            "trustVoiceLanguage",
            "Trust voice's language when processing characters and symbols",
        ),
        SettingsCatalog.SettingsItem(
            "unicode_normalization",
            "unicodeNormalization",
            "Unicode normali&zation",
        ),
        SettingsCatalog.SettingsItem(
            "say_all_reading_unit",
            "sayAllReadingUnit",
            "Say all reads by",
        ),
        SettingsCatalog.SettingsItem(
            "report_normalized",
            "reportNormalizedForCharacterNavigation",
            "Report '&Normalized' when navigating by character",
        ),
        SettingsCatalog.SettingsItem(
            "unicode_consortium_data",
            "cldrData",
            "Unicode Consortium data (including emoji)",
        ),
        SettingsCatalog.SettingsItem(
            "capital_pitch",
            "capPitch",
            "Capital pitch change percentage",
        ),
        SettingsCatalog.SettingsItem(
            "say_cap_before_capitals",
            "sayCap",
            "Say &cap before capitals",
        ),
        SettingsCatalog.SettingsItem(
            "beep_for_capitals",
            "beepCaps",
            "&Beep for capitals",
        ),
        SettingsCatalog.SettingsItem(
            "spelling_functionality",
            "spelling",
            "Use &spelling functionality if supported",
        ),
        SettingsCatalog.SettingsItem(
            "delayed_character_descriptions",
            "delayedCharacterDescriptions",
            "&Delayed descriptions for characters on cursor movement",
        ),
        SettingsCatalog.SettingsItem(
            "speech_modes",
            "excludedSpeechModes",
            "&Modes available in the Cycle speech mode command:",
        ),
    )

    /** The panel for the speech category, in the spec's order from top to bottom. */
    fun createView(context: Context, draft: SettingsDraft): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun add(view: View) {
            column.addView(
                view,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        // 1. Change. NVDA shows the synthesizer combo next to this button; the spec fixes 24
        // items, so the button is the only control, and its description says which
        // synthesizer the reader is using now.
        val synths = listPairs(draft.get("synths"))
        val synthLabel = context.getString(R.string.nvda_speech_change)
        lateinit var synthButton: Button
        lateinit var updateVoiceChoices: (List<Pair<String, String>>, String) -> Unit
        lateinit var updateVariantChoices: (List<Pair<String, String>>, String) -> Unit
        fun showSynth(name: String) {
            val description = synths.firstOrNull { it.first == name }?.second ?: name
            val labelText = if (description.isEmpty()) synthLabel else rowText(synthLabel, description)
            synthButton.text = labelText
            synthButton.contentDescription = labelText
        }
        synthButton = SettingsControls.actionButton(context, synthLabel) {
            if (synths.isNotEmpty()) {
                AlertDialog.Builder(context)
                    .setTitle(synthLabel)
                    .setItems(synths.map { it.second }.toTypedArray()) { _, which ->
                        val nextSynth = synths[which].first
                        draft.set("synth", nextSynth)
                        showSynth(nextSynth)
                        val opts = fetchSynthOptions(nextSynth)
                        val nextVoices = opts.first
                        val nextVariants = opts.second
                        val nextVoice = if (nextSynth == "androidTts") {
                            org.talkingeye.nvda.SpeechBridge.getCurrentVoice().takeIf { v ->
                                nextVoices.any { it.first == v }
                            } ?: nextVoices.firstOrNull()?.first.orEmpty()
                        } else {
                            nextVoices.firstOrNull()?.first.orEmpty()
                        }
                        val nextVariant = if (nextSynth == "androidTts") {
                            org.talkingeye.nvda.SpeechBridge.getCurrentEngine().takeIf { v ->
                                nextVariants.any { it.first == v }
                            } ?: nextVariants.firstOrNull()?.first.orEmpty()
                        } else {
                            nextVariants.firstOrNull()?.first.orEmpty()
                        }
                        draft.set("voice", nextVoice)
                        draft.set("variant", nextVariant)
                        updateVoiceChoices(nextVoices, nextVoice)
                        updateVariantChoices(nextVariants, nextVariant)
                    }
                    .setNegativeButton(R.string.settings_cancel, null)
                    .show()
            }
        }
        showSynth(draft.getString("synth", ""))
        add(synthButton)

        // 2. Voice, as the active synthesizer names its voices.
        val voiceRow = dynamicSingleChoiceRow(
            context,
            context.getString(R.string.nvda_speech_voice),
            listPairs(draft.get("voices")),
            draft.getString("voice", ""),
        ) { draft.set("voice", it) }
        updateVoiceChoices = voiceRow.second
        add(voiceRow.first)

        // 3. Variant (or installed Android TTS engine when androidTts is selected).
        val variantRow = dynamicSingleChoiceRow(
            context,
            context.getString(R.string.nvda_speech_variant),
            listPairs(draft.get("variants")),
            draft.getString("variant", ""),
        ) { chosen ->
            draft.set("variant", chosen)
            if (draft.getString("synth", "") == "androidTts") {
                org.talkingeye.nvda.SpeechBridge.setEngine(chosen)
                column.postDelayed({
                    val refreshed = fetchSynthOptions("androidTts").first
                    val nextVoice = refreshed.firstOrNull()?.first.orEmpty()
                    draft.set("voice", nextVoice)
                    updateVoiceChoices(refreshed, nextVoice)
                }, 400L)
            }
        }
        updateVariantChoices = variantRow.second
        add(variantRow.first)

        // 4. Rate.
        add(
            SettingsControls.sliderRow(
                context,
                context.getString(R.string.nvda_speech_rate),
                draft.getInt("rate", 50).coerceIn(0, 100),
                0,
                100,
            ) { draft.set("rate", it) },
        )

        // 5. Rate boost.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_rate_boost),
                draft.getBoolean("rateBoost", false),
            ) { draft.set("rateBoost", it) },
        )

        // 6. Pitch.
        add(
            SettingsControls.sliderRow(
                context,
                context.getString(R.string.nvda_speech_pitch),
                draft.getInt("pitch", 50).coerceIn(0, 100),
                0,
                100,
            ) { draft.set("pitch", it) },
        )

        // 7. Volume.
        add(
            SettingsControls.sliderRow(
                context,
                context.getString(R.string.nvda_speech_volume),
                draft.getInt("volume", 100).coerceIn(0, 100),
                0,
                100,
            ) { draft.set("volume", it) },
        )

        // 8. Inflection.
        add(
            SettingsControls.sliderRow(
                context,
                context.getString(R.string.nvda_speech_inflection),
                draft.getInt("inflection", 50).coerceIn(0, 100),
                0,
                100,
            ) { draft.set("inflection", it) },
        )

        // 9. Automatic language switching.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_auto_language),
                draft.getBoolean("autoLanguage", true),
            ) { draft.set("autoLanguage", it) },
        )

        // 10. Automatic dialect switching.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_auto_dialect),
                draft.getBoolean("autoDialect", false),
            ) { draft.set("autoDialect", it) },
        )

        // 11. Report language changes.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_report_language),
                draft.getBoolean("reportLanguage", false),
            ) { draft.set("reportLanguage", it) },
        )

        // 12. Report when the synthesizer does not support the text's language.
        add(
            singleChoiceRow(
                context,
                context.getString(R.string.nvda_speech_report_unsupported),
                listOf(
                    "speech" to context.getString(R.string.settings_report_unsupported_speech),
                    "beep" to context.getString(R.string.settings_report_unsupported_beep),
                    "off" to context.getString(R.string.settings_report_unsupported_off),
                ),
                draft.getString("reportNotSupportedLanguage", "speech"),
            ) { draft.set("reportNotSupportedLanguage", it) },
        )

        // 13. Punctuation/symbol level: NVDA stores 0, 100, 200, 300; the reader hands the
        // screen the position 0 to 3, which is what the row holds.
        add(
            singleChoiceRow(
                context,
                context.getString(R.string.nvda_speech_symbol_level),
                listOf(
                    "0" to context.getString(R.string.settings_symbol_none),
                    "1" to context.getString(R.string.settings_symbol_some),
                    "2" to context.getString(R.string.settings_symbol_most),
                    "3" to context.getString(R.string.settings_symbol_all),
                ),
                draft.getInt("symbolLevel", 0).coerceIn(0, 3).toString(),
            ) { draft.set("symbolLevel", it.toInt()) },
        )

        // 14. Trust the voice's language for characters and symbols.
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_speech_trust_voice),
                    draft.getBoolean("trustVoiceLanguage", true),
                ) { draft.set("trustVoiceLanguage", it) },
            ),
        )

        // 15. Unicode normalization: default, enabled or disabled, as NVDA's feature flag.
        add(
            singleChoiceRow(
                context,
                context.getString(R.string.nvda_speech_unicode_normalization),
                listOf(
                    "default" to context.getString(R.string.nvda_option_default),
                    "enabled" to context.getString(R.string.nvda_option_enabled),
                    "disabled" to context.getString(R.string.nvda_option_disabled),
                ),
                draft.getString("unicodeNormalization", "default"),
            ) { draft.set("unicodeNormalization", it) },
        )

        // 16. What Say all advances by. Keep NVDA's explicit "default" option alongside choices.
        val sayAllUnit = draft.getString("sayAllReadingUnit", "default")
        add(
            singleChoiceRow(
                context,
                context.getString(R.string.nvda_speech_say_all_unit),
                listOf(
                    "default" to context.getString(R.string.nvda_option_default),
                    "sentence" to context.getString(R.string.nvda_say_all_sentence),
                    "paragraph" to context.getString(R.string.nvda_say_all_paragraph),
                    "line" to context.getString(R.string.nvda_say_all_line),
                ),
                sayAllUnit,
            ) { draft.set("sayAllReadingUnit", it) },
        )

        // 17. Report "Normalized" when navigating by character.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_report_normalized),
                draft.getBoolean("reportNormalizedForCharacterNavigation", true),
            ) { draft.set("reportNormalizedForCharacterNavigation", it) },
        )

        // 18. Unicode Consortium data, which NVDA keeps as the "cldr" symbol dictionary.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_cldr),
                draft.getBoolean("cldrData", true),
            ) { draft.set("cldrData", it) },
        )

        // 19. Capital pitch change percentage, from -100 to 100.
        add(
            SettingsControls.numericRow(
                context,
                context.getString(R.string.nvda_speech_cap_pitch),
                draft.getInt("capPitch", 30).coerceIn(-100, 100),
                -100,
                100,
            ) { draft.set("capPitch", it) },
        )

        // 20. Say cap before capitals.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_say_cap),
                draft.getBoolean("sayCap", false),
            ) { draft.set("sayCap", it) },
        )

        // 21. Beep for capitals.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_beep_caps),
                draft.getBoolean("beepCaps", false),
            ) { draft.set("beepCaps", it) },
        )

        // 22. Use the synthesizer's spelling functionality.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_spelling),
                draft.getBoolean("spelling", true),
            ) { draft.set("spelling", it) },
        )

        // 23. Delayed character descriptions on cursor movement.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_speech_delayed_descriptions),
                draft.getBoolean("delayedCharacterDescriptions", false),
            ) { draft.set("delayedCharacterDescriptions", it) },
        )

        // 24. Modes available in the Cycle speech mode command: a checkable list of every
        // speech mode. The reader stores the modes that are left out, and NVDA requires at
        // least two modes to stay, so a cycle can never leave the reader stuck in one mode.
        val modes = speechModes(draft)
        val modesLabel = context.getString(R.string.nvda_speech_modes)
        var excluded = excludedModes(draft)
        val modesButton = SettingsControls.actionButton(context, modesLabel) {}
        fun showModes() {
            val kept = modes.filter { it.value !in excluded }.map { it.label }
            modesButton.text = modesLabel
            modesButton.contentDescription = if (kept.isEmpty()) {
                modesLabel
            } else {
                rowText(modesLabel, kept.joinToString(context.getString(R.string.reader_separator)))
            }
            modesButton.isEnabled = modes.isNotEmpty()
        }
        showModes()
        modesButton.setOnClickListener {
            if (modes.isEmpty()) return@setOnClickListener
            val checked = BooleanArray(modes.size) { modes[it].value !in excluded }
            val choices = modes.map { it.label }.toTypedArray()
            val dialog = AlertDialog.Builder(context)
                .setTitle(modesLabel)
                .setMultiChoiceItems(choices, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton(R.string.settings_ok, null)
                .setNegativeButton(R.string.settings_cancel, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener positive@{
                    val next = modes
                        .filterIndexed { index, _ -> !checked[index] }
                        .map { it.value }
                        .toSet()
                    if (modes.size - next.size < MIN_SPEECH_MODES) {
                        Toast.makeText(
                            context,
                            R.string.nvda_speech_modes_minimum,
                            Toast.LENGTH_LONG,
                        ).show()
                        return@positive
                    }
                    if (next != excluded) {
                        excluded = next
                        draft.set("excludedSpeechModes", next.sorted().toIntArray())
                    }
                    showModes()
                    dialog.dismiss()
                }
            }
            dialog.show()
        }
        add(modesButton)

        return column
    }

    /**
     * A button that shows its choice and opens a single-choice dialog.
     *
     * The dialog is built from the current index on every tap, so reopening it always marks
     * the value that is really in the draft. The label stays exactly as the translation
     * package gives it, with the value after it.
     */
    private fun singleChoiceRow(
        context: Context,
        label: String,
        pairs: List<Pair<String, String>>,
        current: String,
        onChoose: (String) -> Unit,
    ): Button = dynamicSingleChoiceRow(context, label, pairs, current, onChoose).first

    private fun dynamicSingleChoiceRow(
        context: Context,
        label: String,
        initialPairs: List<Pair<String, String>>,
        initialCurrent: String,
        onChoose: (String) -> Unit,
    ): Pair<Button, (List<Pair<String, String>>, String) -> Unit> {
        var ids = initialPairs.map { it.first }
        var names = initialPairs.map { it.second }
        var selected = ids.indexOf(initialCurrent)
        val button = SettingsControls.actionButton(context, label) {}
        fun show() {
            if (selected in names.indices) {
                button.text = rowText(label, names[selected])
                button.contentDescription = button.text
            } else {
                button.text = label
                button.contentDescription = label
            }
            button.isEnabled = names.isNotEmpty()
        }
        show()
        button.setOnClickListener {
            if (names.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(context)
                .setTitle(label)
                .setSingleChoiceItems(names.toTypedArray(), selected) { dialog, which ->
                    selected = which
                    show()
                    onChoose(ids[which])
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
        val update: (List<Pair<String, String>>, String) -> Unit = { newPairs, newCurrent ->
            ids = newPairs.map { it.first }
            names = newPairs.map { it.second }
            selected = ids.indexOf(newCurrent)
            show()
        }
        return button to update
    }

    private fun fetchSynthOptions(synthName: String): Pair<List<Pair<String, String>>, List<Pair<String, String>>> {
        return try {
            val raw = com.chaquo.python.Python.getInstance()
                .getModule("reader")
                .callAttr("synth_options", synthName)
                .toString()
            val obj = org.json.JSONObject(raw)
            listPairs(obj.optJSONArray("voices")) to listPairs(obj.optJSONArray("variants"))
        } catch (ignored: Throwable) {
            emptyList<Pair<String, String>>() to emptyList()
        }
    }

    /** The row text: the label exactly as the translation package gives it, then its value. */
    private fun rowText(label: String, value: String): String =
        if (label.trimEnd().endsWith(":")) label + " " + value else label + ": " + value

    /** The [name, label] pairs of one of the reader's lists, such as the synthesizers. */
    private fun listPairs(value: Any?): List<Pair<String, String>> {
        val array = value as? JSONArray ?: return emptyList()
        val pairs = ArrayList<Pair<String, String>>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONArray(index) ?: continue
            val name = entry.optString(0)
            if (name.isEmpty()) continue
            val label = entry.optString(1)
            pairs.add(name to if (label.isEmpty()) name else label)
        }
        return pairs
    }

    /** One speech mode: NVDA's integer value and its own translated name. */
    private data class SpeechMode(val value: Int, val label: String)

    /** All speech modes NVDA offers, in the order the reader reports them. */
    private fun speechModes(draft: SettingsDraft): List<SpeechMode> {
        val array = draft.get("speechModes") as? JSONArray ?: return emptyList()
        val modes = ArrayList<SpeechMode>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONArray(index) ?: continue
            val label = entry.optString(1)
            if (label.isEmpty()) continue
            modes.add(SpeechMode(entry.optInt(2, index), label))
        }
        return modes
    }

    /** The speech modes the user has already left out of the cycle. */
    private fun excludedModes(draft: SettingsDraft): Set<Int> {
        val values = LinkedHashSet<Int>()
        when (val raw = draft.get("excludedSpeechModes")) {
            is JSONArray -> for (index in 0 until raw.length()) values.add(raw.optInt(index))
            is IntArray -> for (value in raw) values.add(value)
            is List<*> -> for (value in raw) if (value is Number) values.add(value.toInt())
        }
        return values
    }
}
