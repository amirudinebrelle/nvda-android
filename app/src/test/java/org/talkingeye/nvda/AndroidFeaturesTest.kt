package org.talkingeye.nvda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidFeaturesTest {

    @Test
    fun notificationSpeechModeGatesLockedAndUnlockedCorrectly() {
        assertFalse(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_OFF, isDeviceLocked = false))
        assertFalse(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_OFF, isDeviceLocked = true))

        assertTrue(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_UNLOCKED_ONLY, isDeviceLocked = false))
        assertFalse(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_UNLOCKED_ONLY, isDeviceLocked = true))

        assertTrue(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_ALWAYS, isDeviceLocked = false))
        assertTrue(NotificationHelper.shouldSpeakNotification(GesturePrefs.NOTIFY_MODE_ALWAYS, isDeviceLocked = true))
    }

    @Test
    fun notificationSourceToggleStripsOrIncludesAppName() {
        val withoutSource = NotificationHelper.formatNotificationText(
            appLabel = "WhatsApp",
            parcelTitle = "Satya Nadella",
            parcelText = "Message from Satya Nadella",
            eventTexts = listOf("WhatsApp: Message from Satya Nadella"),
            speakSource = false,
        )
        assertEquals("Satya Nadella: Message from Satya Nadella", withoutSource)

        val oemPrefixedWithoutSource = NotificationHelper.formatNotificationText(
            appLabel = "WhatsApp",
            parcelTitle = null,
            parcelText = null,
            eventTexts = listOf("WhatsApp: Message from Satya Nadella"),
            speakSource = false,
        )
        assertEquals("Message from Satya Nadella", oemPrefixedWithoutSource)

        val withSource = NotificationHelper.formatNotificationText(
            appLabel = "WhatsApp",
            parcelTitle = null,
            parcelText = null,
            eventTexts = listOf("WhatsApp: Message from Satya Nadella"),
            speakSource = true,
        )
        assertEquals("WhatsApp: Message from Satya Nadella", withSource)
    }

    @Test
    fun screenWakeAnnouncementRespectsTimeAndChargingSettings() {
        val lockedCharging = ScreenWakeHelper.buildWakeAnnouncement(
            timeText = "Time and date: 09:52",
            batteryPercent = 78,
            isCharging = true,
            isDeviceLocked = true,
            timeMode = GesturePrefs.WAKE_TIME_LOCKED_ONLY,
            batteryMode = GesturePrefs.WAKE_BATTERY_CHARGING_ONLY,
            batteryLabel = "Battery",
            chargingLabel = "charging",
        )
        assertEquals("Time and date: 09:52, Battery: 78%, charging", lockedCharging)

        val lockedNotCharging = ScreenWakeHelper.buildWakeAnnouncement(
            timeText = "Time and date: 09:52",
            batteryPercent = 78,
            isCharging = false,
            isDeviceLocked = true,
            timeMode = GesturePrefs.WAKE_TIME_LOCKED_ONLY,
            batteryMode = GesturePrefs.WAKE_BATTERY_CHARGING_ONLY,
            batteryLabel = "Battery",
            chargingLabel = "charging",
        )
        assertEquals("Time and date: 09:52", lockedNotCharging)

        val unlockedBothOff = ScreenWakeHelper.buildWakeAnnouncement(
            timeText = "Time and date: 09:52",
            batteryPercent = 78,
            isCharging = false,
            isDeviceLocked = false,
            timeMode = GesturePrefs.WAKE_TIME_LOCKED_ONLY,
            batteryMode = GesturePrefs.WAKE_BATTERY_CHARGING_ONLY,
            batteryLabel = "Battery",
            chargingLabel = "charging",
        )
        assertNull(unlockedBothOff)
    }

    @Test
    fun uiTreeInspectorRedactsPasswordsAndFormatsPreview() {
        val redacted = UiTreeInspector.buildTextPreview(
            isPassword = true,
            text = "secret123",
            desc = "Password field",
            state = null,
            hint = "Enter password",
        )
        assertEquals("txt=<redacted-password>", redacted)

        val normal = UiTreeInspector.buildTextPreview(
            isPassword = false,
            text = "Wi-Fi",
            desc = "Network settings",
            state = "On",
            hint = null,
        )
        assertTrue(normal.contains("txt=\"Wi-Fi\""))
        assertTrue(normal.contains("desc=\"Network settings\""))
        assertTrue(normal.contains("state=\"On\""))
    }
}
