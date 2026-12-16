package org.talkingeye.nvda

/**
 * Pure screen-wake announcement builder (clock + optional charging battery percentage).
 */
internal object ScreenWakeHelper {

    fun buildWakeAnnouncement(
        timeText: String,
        batteryPercent: Int,
        isCharging: Boolean,
        isDeviceLocked: Boolean,
        timeMode: String,
        batteryMode: String,
        batteryLabel: String,
        chargingLabel: String,
    ): String? {
        val parts = ArrayList<String>(2)

        val speakTime = when (timeMode) {
            GesturePrefs.WAKE_TIME_ALWAYS -> true
            GesturePrefs.WAKE_TIME_LOCKED_ONLY -> isDeviceLocked
            else -> false
        }
        if (speakTime && timeText.isNotBlank()) {
            parts.add(timeText.trim())
        }

        val speakBattery = when (batteryMode) {
            GesturePrefs.WAKE_BATTERY_ALWAYS -> true
            GesturePrefs.WAKE_BATTERY_CHARGING_ONLY -> isCharging
            else -> false
        }
        if (speakBattery && batteryPercent in 0..100) {
            val base = "$batteryLabel: $batteryPercent%"
            parts.add(if (isCharging) "$base, $chargingLabel" else base)
        }

        return if (parts.isEmpty()) null else parts.joinToString(", ")
    }
}
