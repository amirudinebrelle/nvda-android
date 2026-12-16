package org.talkingeye.nvda.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import org.talkingeye.nvda.GesturePrefs
import org.talkingeye.nvda.R

/**
 * Android-specific features panel (Notifications & Lock Screen wake behavior) that do not
 * exist in desktop NVDA.
 */
object AndroidPanel {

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

        val currentNotifyMode = draft.getString(
            "notificationSpeechMode",
            GesturePrefs.notificationSpeechMode(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_android_notification_mode),
                listOf(
                    GesturePrefs.NOTIFY_MODE_UNLOCKED_ONLY to context.getString(R.string.nvda_android_notify_unlocked),
                    GesturePrefs.NOTIFY_MODE_ALWAYS to context.getString(R.string.nvda_android_notify_always),
                    GesturePrefs.NOTIFY_MODE_OFF to context.getString(R.string.nvda_android_notify_off),
                ),
                currentNotifyMode,
            ) { chosen ->
                draft.set("notificationSpeechMode", chosen)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_android_notification_source),
                draft.getBoolean("speakNotificationSource", GesturePrefs.speakNotificationSource(context)),
            ) { checked ->
                draft.set("speakNotificationSource", checked)
            },
        )

        val currentWakeTime = draft.getString(
            "announceTimeOnScreenWake",
            GesturePrefs.announceTimeOnScreenWake(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_android_wake_time),
                listOf(
                    GesturePrefs.WAKE_TIME_LOCKED_ONLY to context.getString(R.string.nvda_android_wake_time_locked),
                    GesturePrefs.WAKE_TIME_ALWAYS to context.getString(R.string.nvda_android_wake_time_always),
                    GesturePrefs.WAKE_TIME_OFF to context.getString(R.string.nvda_android_wake_off),
                ),
                currentWakeTime,
            ) { chosen ->
                draft.set("announceTimeOnScreenWake", chosen)
            },
        )

        val currentWakeBattery = draft.getString(
            "announceBatteryOnScreenWake",
            GesturePrefs.announceBatteryOnScreenWake(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_android_wake_battery),
                listOf(
                    GesturePrefs.WAKE_BATTERY_CHARGING_ONLY to context.getString(R.string.nvda_android_wake_battery_charging),
                    GesturePrefs.WAKE_BATTERY_ALWAYS to context.getString(R.string.nvda_android_wake_battery_always),
                    GesturePrefs.WAKE_BATTERY_OFF to context.getString(R.string.nvda_android_wake_off),
                ),
                currentWakeBattery,
            ) { chosen ->
                draft.set("announceBatteryOnScreenWake", chosen)
            },
        )

        return column
    }
}
