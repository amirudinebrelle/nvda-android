package org.talkingeye.nvda.settings

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import org.talkingeye.nvda.GesturePrefs
import org.talkingeye.nvda.R
import org.talkingeye.nvda.SettingsActivity

/**
 * NVDA's Touch Interaction panel: lets the user choose between TalkBack and NVDA
 * touch gesture layouts, pick the active NVDA touch mode, enable reading of the Android
 * status bar, and jump straight to customizing individual gestures.
 */
object TouchPanel {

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

        val currentLayout = draft.getString("touchLayout", GesturePrefs.touchLayout(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_layout),
                listOf(
                    GesturePrefs.LAYOUT_TALKBACK to context.getString(R.string.nvda_touch_layout_talkback),
                    GesturePrefs.LAYOUT_NVDA to context.getString(R.string.nvda_touch_layout_nvda),
                ),
                currentLayout,
            ) { chosen ->
                draft.set("touchLayout", chosen)
            },
        )

        val currentMode = draft.getString("touchMode", GesturePrefs.touchMode(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_mode),
                listOf(
                    GesturePrefs.MODE_OBJECT to context.getString(R.string.nvda_touch_mode_object),
                    GesturePrefs.MODE_TEXT to context.getString(R.string.nvda_touch_mode_text),
                ),
                currentMode,
            ) { chosen ->
                draft.set("touchMode", chosen)
            },
        )

        val currentSwipeDir = draft.getString("swipeDirectionMode", GesturePrefs.swipeDirectionMode(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_swipe_direction_mode),
                listOf(
                    GesturePrefs.SWIPE_DIR_SYSTEM to context.getString(R.string.nvda_touch_swipe_dir_system),
                    GesturePrefs.SWIPE_DIR_LTR to context.getString(R.string.nvda_touch_swipe_dir_ltr),
                    GesturePrefs.SWIPE_DIR_RTL to context.getString(R.string.nvda_touch_swipe_dir_rtl),
                ),
                currentSwipeDir,
            ) { chosen ->
                draft.set("swipeDirectionMode", chosen)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_read_status_bar),
                draft.getBoolean("readStatusBar", GesturePrefs.readStatusBar(context)),
            ) { checked ->
                draft.set("readStatusBar", checked)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_speak_control_types),
                draft.getBoolean("speakControlTypes", GesturePrefs.speakControlTypes(context)),
            ) { checked ->
                draft.set("speakControlTypes", checked)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_speak_positions),
                draft.getBoolean("speakPositions", GesturePrefs.speakPositions(context)),
            ) { checked ->
                draft.set("speakPositions", checked)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_two_finger_drag_scroll),
                draft.getBoolean("twoFingerDragScroll", GesturePrefs.twoFingerDragScroll(context)),
            ) { checked ->
                draft.set("twoFingerDragScroll", checked)
            },
        )

        val currentStepMode = draft.getString("scrollStepMode", GesturePrefs.scrollStepMode(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_scroll_step_mode),
                listOf(
                    GesturePrefs.SCROLL_STEP_STAGE to context.getString(R.string.nvda_touch_scroll_step_stage),
                    GesturePrefs.SCROLL_STEP_PAGE to context.getString(R.string.nvda_touch_scroll_step_page),
                ),
                currentStepMode,
            ) { chosen ->
                draft.set("scrollStepMode", chosen)
            },
        )

        val currentAnnounceMode = draft.getString("scrollAnnounceMode", GesturePrefs.scrollAnnounceMode(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_scroll_announce_mode),
                listOf(
                    GesturePrefs.SCROLL_ANNOUNCE_FOCUSED to context.getString(R.string.nvda_touch_scroll_announce_focused),
                    GesturePrefs.SCROLL_ANNOUNCE_RANGE to context.getString(R.string.nvda_touch_scroll_announce_range),
                    GesturePrefs.SCROLL_ANNOUNCE_BOTH to context.getString(R.string.nvda_touch_scroll_announce_both),
                    GesturePrefs.SCROLL_ANNOUNCE_NONE to context.getString(R.string.nvda_touch_scroll_announce_none),
                ),
                currentAnnounceMode,
            ) { chosen ->
                draft.set("scrollAnnounceMode", chosen)
                draft.set("speakScrollProgress", chosen != GesturePrefs.SCROLL_ANNOUNCE_NONE)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_announce_dynamic_changes),
                draft.getBoolean("announceDynamicChanges", GesturePrefs.announceDynamicChanges(context)),
            ) { checked ->
                draft.set("announceDynamicChanges", checked)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_touch_single_tap_nav_bar),
                draft.getBoolean("singleTapNavBar", GesturePrefs.singleTapNavBar(context)),
            ) { checked ->
                draft.set("singleTapNavBar", checked)
            },
        )

        val currentKeyboardTypingMode = draft.getString(
            "keyboardTypingMode",
            GesturePrefs.keyboardTypingMode(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_keyboard_typing_mode),
                listOf(
                    GesturePrefs.KEYBOARD_TYPING_LIFT_IME to context.getString(R.string.nvda_touch_keyboard_typing_lift_ime),
                    GesturePrefs.KEYBOARD_TYPING_LIFT_IME_ALL to context.getString(R.string.nvda_touch_keyboard_typing_lift_ime_all),
                    GesturePrefs.KEYBOARD_TYPING_DOUBLE_TAP to context.getString(R.string.nvda_touch_keyboard_typing_double_tap),
                ),
                currentKeyboardTypingMode,
            ) { chosen ->
                draft.set("keyboardTypingMode", chosen)
            },
        )

        val currentPasswordEcho = draft.getString(
            "passwordEchoStyle",
            GesturePrefs.passwordEchoStyle(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_password_echo_style),
                listOf(
                    GesturePrefs.PASSWORD_ECHO_STAR to context.getString(R.string.nvda_touch_password_echo_star),
                    GesturePrefs.PASSWORD_ECHO_BULLET to context.getString(R.string.nvda_touch_password_echo_bullet),
                    GesturePrefs.PASSWORD_ECHO_OFF to context.getString(R.string.nvda_touch_password_echo_off),
                ),
                currentPasswordEcho,
            ) { chosen ->
                draft.set("passwordEchoStyle", chosen)
            },
        )

        add(
            SettingsControls.actionButton(
                context,
                context.getString(R.string.nvda_touch_open_gestures),
            ) {
                context.startActivity(
                    Intent(context, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_GESTURES),
                )
            },
        )

        return column
    }
}
