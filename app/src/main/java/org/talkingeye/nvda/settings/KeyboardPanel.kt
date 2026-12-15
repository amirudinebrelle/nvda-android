package org.talkingeye.nvda.settings

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import org.talkingeye.nvda.R

/**
 * NVDA's Keyboard settings panel: 11 items in the order of the spec.
 *
 * Item 0 fixed the list and the reader keys; Item 2 fills the body. Every control writes the
 * [SettingsDraft] only: Apply and OK decide when a value reaches the reader and Cancel can
 * put the old values back, so nothing here calls `set_setting`.
 *
 * The two typing echo items are three-way choices in NVDA (Off, Only in edit controls,
 * Always), not switches: the old screen's switches could not express the middle choice.
 */
object KeyboardPanel {

    const val ITEM_COUNT = 11

    /** NVDA's own limits for the multiple key press timeout, from config/configSpec.py. */
    private const val MULTI_PRESS_MIN = 100
    private const val MULTI_PRESS_MAX = 20000

    val items: List<SettingsCatalog.SettingsItem> = listOf(
        SettingsCatalog.SettingsItem("keyboard_layout", "keyboardLayout", "&Keyboard layout:"),
        SettingsCatalog.SettingsItem(
            "speak_typed_characters",
            "speakTypedCharacters",
            "Speak typed &characters:",
        ),
        SettingsCatalog.SettingsItem(
            "speak_typed_words",
            "speakTypedWords",
            "Speak typed &words:",
        ),
        SettingsCatalog.SettingsItem(
            "speak_command_keys",
            "speakCommandKeys",
            "Speak c&ommand keys",
        ),
        SettingsCatalog.SettingsItem(
            "speech_interrupt_typed_characters",
            "speechInterruptForCharacters",
            "Speech &interrupt for typed characters",
        ),
        SettingsCatalog.SettingsItem(
            "speech_interrupt_enter",
            "speechInterruptForEnter",
            "Speech i&nterrupt for Enter key",
        ),
        SettingsCatalog.SettingsItem(
            "allow_skim_reading",
            "allowSkimReadingInSayAll",
            "Allow skim &reading in Say All",
        ),
        SettingsCatalog.SettingsItem(
            "beep_lowercase_capslock",
            "beepForLowercaseWithCapslock",
            "&Beep if typing lowercase letters when caps lock is on",
        ),
        SettingsCatalog.SettingsItem(
            "alert_spelling_errors",
            "alertForSpellingErrors",
            "Play sound for &spelling errors while typing",
        ),
        SettingsCatalog.SettingsItem(
            "handle_injected_keys",
            "handleInjectedKeys",
            "Handle keys from other &applications",
        ),
        SettingsCatalog.SettingsItem(
            "multi_press_timeout",
            "multiPressTimeout",
            "&Multiple key press timeout (ms):",
        ),
    )

    /** The panel for the keyboard category, in the spec's order from top to bottom. */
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

        // 1. Keyboard layout: the desktop or the laptop layout, named as NVDA names them.
        add(
            choiceRow(
                context,
                context.getString(R.string.nvda_keyboard_layout),
                listOf(
                    "desktop" to context.getString(R.string.nvda_keyboard_layout_desktop),
                    "laptop" to context.getString(R.string.nvda_keyboard_layout_laptop),
                ),
                draft.getString("keyboardLayout", "desktop"),
            ) { draft.set("keyboardLayout", it) },
        )

        // 2. Speak typed characters: off, only in edit controls, or always.
        add(
            echoRow(
                context,
                context.getString(R.string.nvda_keyboard_speak_typed_characters),
                "speakTypedCharacters",
                draft,
                1,
            ),
        )

        // 3. Speak typed words, with the same three choices.
        add(
            echoRow(
                context,
                context.getString(R.string.nvda_keyboard_speak_typed_words),
                "speakTypedWords",
                draft,
                0,
            ),
        )

        // 4. Speak command keys.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_speak_command_keys),
                draft.getBoolean("speakCommandKeys", false),
            ) { draft.set("speakCommandKeys", it) },
        )

        // 5. Interrupt speech while a character is typed.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_speech_interrupt_characters),
                draft.getBoolean("speechInterruptForCharacters", true),
            ) { draft.set("speechInterruptForCharacters", it) },
        )

        // 6. Interrupt speech on the Enter key.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_speech_interrupt_enter),
                draft.getBoolean("speechInterruptForEnter", true),
            ) { draft.set("speechInterruptForEnter", it) },
        )

        // 7. Allow skim reading in Say all.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_allow_skim_reading),
                draft.getBoolean("allowSkimReadingInSayAll", false),
            ) { draft.set("allowSkimReadingInSayAll", it) },
        )

        // 8. Beep when lowercase letters are typed while caps lock is on.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_beep_lowercase_capslock),
                draft.getBoolean("beepForLowercaseWithCapslock", true),
            ) { draft.set("beepForLowercaseWithCapslock", it) },
        )

        // 9. Play a sound for spelling errors while typing.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_alert_spelling_errors),
                draft.getBoolean("alertForSpellingErrors", true),
            ) { draft.set("alertForSpellingErrors", it) },
        )

        // 10. Handle keys that other applications inject.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_handle_injected_keys),
                draft.getBoolean("handleInjectedKeys", true),
            ) { draft.set("handleInjectedKeys", it) },
        )

        // 11. Multiple key press timeout, from 100 to 20000 milliseconds. NVDA's label
        // already ends with a colon and the numeric row adds one before the value, so the
        // colon is trimmed here and the row puts it back where the value begins.
        val timeoutLabel = context.getString(R.string.nvda_keyboard_multi_press_timeout)
            .trimEnd()
            .removeSuffix(":")
        add(
            SettingsControls.numericRow(
                context,
                timeoutLabel,
                draft.getInt("multiPressTimeout", 500)
                    .coerceIn(MULTI_PRESS_MIN, MULTI_PRESS_MAX),
                MULTI_PRESS_MIN,
                MULTI_PRESS_MAX,
            ) { draft.set("multiPressTimeout", it) },
        )

        return column
    }

    /** One typing echo row: NVDA stores 0 for off, 1 for edit controls and 2 for always. */
    private fun echoRow(
        context: Context,
        label: String,
        key: String,
        draft: SettingsDraft,
        fallback: Int,
    ): Button {
        val options = listOf(
            "0" to context.getString(R.string.nvda_keyboard_echo_off),
            "1" to context.getString(R.string.nvda_keyboard_echo_edit_controls),
            "2" to context.getString(R.string.nvda_keyboard_echo_always),
        )
        val current = draft.getInt(key, fallback).coerceIn(0, 2)
        return choiceRow(context, label, options, current.toString()) {
            draft.set(key, it.toInt())
        }
    }

    /**
     * A button that shows its choice and opens a single-choice dialog.
     *
     * The dialog is built from the current index on every tap, so reopening it always marks
     * the value that is really in the draft. The label stays exactly as the translation
     * package gives it, with the value after it.
     */
    private fun choiceRow(
        context: Context,
        label: String,
        options: List<Pair<String, String>>,
        current: String,
        onChoose: (String) -> Unit,
    ): Button {
        val values = options.map { it.first }
        val names = options.map { it.second }
        var selected = values.indexOf(current)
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
                    onChoose(values[which])
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
        return button
    }

    /** The row text: the label exactly as the translation package gives it, then its value. */
    private fun rowText(label: String, value: String): String =
        if (label.trimEnd().endsWith(":")) label + " " + value else label + ": " + value
}
