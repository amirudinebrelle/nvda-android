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

        // 1. Keyboard layout: desktop only (not ported to Android yet).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                choiceRow(
                    context,
                    context.getString(R.string.nvda_keyboard_layout),
                    listOf(
                        "desktop" to context.getString(R.string.nvda_keyboard_layout_desktop),
                        "laptop" to context.getString(R.string.nvda_keyboard_layout_laptop),
                    ),
                    draft.getString("keyboardLayout", "desktop"),
                ) { draft.set("keyboardLayout", it) },
            ),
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

        // 4. Speak command keys (not available yet on Android).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_speak_command_keys),
                    draft.getBoolean("speakCommandKeys", false),
                ) { draft.set("speakCommandKeys", it) },
            ),
        )

        // 5. Interrupt speech while a character is typed.
        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_keyboard_speech_interrupt_characters),
                draft.getBoolean("speechInterruptForCharacters", true),
            ) { draft.set("speechInterruptForCharacters", it) },
        )

        // 6. Interrupt speech on the Enter key (not available yet on Android).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_speech_interrupt_enter),
                    draft.getBoolean("speechInterruptForEnter", true),
                ) { draft.set("speechInterruptForEnter", it) },
            ),
        )

        // 7. Allow skim reading in Say all (not available yet on Android).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_allow_skim_reading),
                    draft.getBoolean("allowSkimReadingInSayAll", false),
                ) { draft.set("allowSkimReadingInSayAll", it) },
            ),
        )

        // 8. Beep when lowercase letters are typed while caps lock is on (not available yet).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_beep_lowercase_capslock),
                    draft.getBoolean("beepForLowercaseWithCapslock", true),
                ) { draft.set("beepForLowercaseWithCapslock", it) },
            ),
        )

        // 9. Play a sound for spelling errors while typing (not available yet).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_alert_spelling_errors),
                    draft.getBoolean("alertForSpellingErrors", true),
                ) { draft.set("alertForSpellingErrors", it) },
            ),
        )

        // 10. Handle keys that other applications inject (not available yet).
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.switchRow(
                    context,
                    context.getString(R.string.nvda_keyboard_handle_injected_keys),
                    draft.getBoolean("handleInjectedKeys", true),
                ) { draft.set("handleInjectedKeys", it) },
            ),
        )

        // 11. Multiple key press timeout (not available yet).
        val timeoutLabel = context.getString(R.string.nvda_keyboard_multi_press_timeout)
            .trimEnd()
            .removeSuffix(":")
        add(
            SettingsControls.markNotAvailableYet(
                context,
                SettingsControls.numericRow(
                    context,
                    timeoutLabel,
                    draft.getInt("multiPressTimeout", 500)
                        .coerceIn(MULTI_PRESS_MIN, MULTI_PRESS_MAX),
                    MULTI_PRESS_MIN,
                    MULTI_PRESS_MAX,
                ) { draft.set("multiPressTimeout", it) },
            ),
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

    private fun choiceRow(
        context: Context,
        label: String,
        options: List<Pair<String, String>>,
        current: String,
        onChoose: (String) -> Unit,
    ): Button = SettingsControls.namedChoiceRow(context, label, options, current, onChoose)
}
