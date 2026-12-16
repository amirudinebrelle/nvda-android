package org.talkingeye.nvda

/**
 * Pure notification policy and message formatting helpers.
 *
 * Separates notification speech gating (`off` / `unlocked_only` / `always`) and
 * source-app prefix handling (`speakNotificationSource`) from Android service plumbing
 * so both can be verified directly in JVM unit tests.
 */
internal object NotificationHelper {

    fun shouldSpeakNotification(mode: String, isDeviceLocked: Boolean): Boolean = when (mode) {
        GesturePrefs.NOTIFY_MODE_OFF -> false
        GesturePrefs.NOTIFY_MODE_UNLOCKED_ONLY -> !isDeviceLocked
        else -> true
    }

    fun formatNotificationText(
        appLabel: String?,
        parcelTitle: String?,
        parcelText: String?,
        eventTexts: List<String>,
        speakSource: Boolean,
    ): String {
        val rawTitle = parcelTitle?.trim().orEmpty()
        val rawBody = parcelText?.trim().orEmpty()
        val structured = when {
            rawTitle.isNotEmpty() && rawBody.isNotEmpty() && !rawBody.equals(rawTitle, ignoreCase = true) ->
                "$rawTitle: $rawBody"
            rawBody.isNotEmpty() -> rawBody
            rawTitle.isNotEmpty() -> rawTitle
            else -> ""
        }

        val cleanSource = appLabel?.trim().orEmpty()
        val baseText = if (structured.isNotEmpty()) {
            structured
        } else {
            eventTexts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        }
        if (baseText.isBlank()) return ""

        val contentWithoutSource = stripLeadingSource(baseText, cleanSource)
        if (!speakSource || cleanSource.isEmpty()) {
            return contentWithoutSource.ifBlank { baseText }
        }
        if (contentWithoutSource.isBlank()) return cleanSource
        return "$cleanSource: $contentWithoutSource"
    }

    private fun stripLeadingSource(text: String, source: String): String {
        if (source.isEmpty()) return text.trim()
        val trimmed = text.trim()
        val lowerText = trimmed.lowercase()
        val lowerSource = source.lowercase()
        for (sep in arrayOf(":", " -", " —", "،", ",")) {
            val prefix = "$lowerSource$sep"
            if (lowerText.startsWith(prefix)) {
                return trimmed.substring(prefix.length).trim()
            }
        }
        return trimmed
    }
}
