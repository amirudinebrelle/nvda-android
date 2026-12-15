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
