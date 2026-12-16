package org.talkingeye.nvda.settings

import org.talkingeye.nvda.R

/** What the port can do with one NVDA settings category today. */
enum class CategoryStatus {
    /** The panel exists in this app. */
    PORTED,

    /** NVDA has the category, this port does not carry it yet. */
    NOT_PORTED,

    /** The category cannot mean anything on Android. */
    NOT_APPLICABLE,
}

/** Which panel the shell opens for a category. */
enum class PanelKind {
    NONE,
    GENERAL,
    SPEECH,
    PRIVACY,
    VISION,
    KEYBOARD,
    TOUCH,
    OCR,
    ANDROID,
}

/**
 * One entry of NVDA's settings category list.
 *
 * [msgid] is NVDA's own English source string, kept so the generated label can be traced
 * back to the translation package. [titleRes] is the label the user hears, generated from
 * NVDA's Arabic translation with the Windows mnemonic marker removed. [reasonRes] is the
 * sentence the spec gives for a category that is not ported or does not apply; it is the
 * only thing such a category shows.
 */
data class SettingsCategory(
    val id: String,
    val titleRes: Int,
    val msgid: String,
    val status: CategoryStatus,
    val reasonRes: Int?,
    val panel: PanelKind,
)

/**
 * The 21 categories of NVDA's settings window, in NVDA's own order.
 *
 * Only Speech and Keyboard are ported. Everything else keeps its place in the list and
 * explains itself with the reason the spec records; no panel is invented for it. The
 * add-on store window is a separate NVDA window, not a settings category, so its category
 * keeps the spec's "not ported" status (update channel and update notifications).
 */
object SettingsCatalog {

    const val CATEGORY_COUNT = 22

    val categories: List<SettingsCategory> = listOf(
        SettingsCategory(
            "general",
            R.string.nvda_category_general,
            "General",
            CategoryStatus.PORTED,
            null,
            PanelKind.GENERAL,
        ),
        SettingsCategory(
            "speech",
            R.string.settings_speech_title,
            "Speech",
            CategoryStatus.PORTED,
            null,
            PanelKind.SPEECH,
        ),
        SettingsCategory(
            "braille",
            R.string.nvda_category_braille,
            "Braille",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_braille,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "audio",
            R.string.nvda_category_audio,
            "Audio",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_audio,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "privacy_security",
            R.string.nvda_category_privacy_security,
            "Privacy and Security",
            CategoryStatus.PORTED,
            null,
            PanelKind.PRIVACY,
        ),
        SettingsCategory(
            "vision",
            R.string.nvda_category_vision,
            "Vision",
            CategoryStatus.PORTED,
            null,
            PanelKind.VISION,
        ),
        SettingsCategory(
            "magnifier",
            R.string.nvda_category_magnifier,
            "Magnifier",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_magnifier,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "keyboard",
            R.string.settings_keyboard_title,
            "Keyboard",
            CategoryStatus.PORTED,
            null,
            PanelKind.KEYBOARD,
        ),
        SettingsCategory(
            "mouse",
            R.string.nvda_category_mouse,
            "Mouse",
            CategoryStatus.NOT_APPLICABLE,
            R.string.nvda_reason_mouse,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "touch_interaction",
            R.string.nvda_category_touch_interaction,
            "Touch Interaction",
            CategoryStatus.PORTED,
            null,
            PanelKind.TOUCH,
        ),
        SettingsCategory(
            "review_cursor",
            R.string.nvda_category_review_cursor,
            "Review Cursor",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_review_cursor,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "object_presentation",
            R.string.nvda_category_object_presentation,
            "Object Presentation",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_object_presentation,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "input_composition",
            R.string.nvda_category_input_composition,
            "Input Composition",
            CategoryStatus.NOT_APPLICABLE,
            R.string.nvda_reason_input_composition,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "browse_mode",
            R.string.nvda_category_browse_mode,
            "Browse mode",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_browse_mode,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "document_formatting",
            R.string.nvda_category_document_formatting,
            "Document formatting",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_document_formatting,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "document_navigation",
            R.string.nvda_category_document_navigation,
            "Document Navigation",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_document_navigation,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "math",
            R.string.nvda_category_math,
            "math",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_math,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "addon_store",
            R.string.nvda_category_addon_store,
            "&Add-on store...",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_addon_store,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "remote_access",
            R.string.nvda_category_remote_access,
            "Remote Access",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_remote_access,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "windows_ocr",
            R.string.nvda_category_ocr,
            "OCR",
            CategoryStatus.PORTED,
            null,
            PanelKind.OCR,
        ),
        SettingsCategory(
            "advanced",
            R.string.nvda_category_advanced,
            "Advanced",
            CategoryStatus.NOT_PORTED,
            R.string.nvda_reason_advanced,
            PanelKind.NONE,
        ),
        SettingsCategory(
            "android",
            R.string.nvda_category_android,
            "Android & Notifications",
            CategoryStatus.PORTED,
            null,
            PanelKind.ANDROID,
        ),
    )

    fun byId(id: String): SettingsCategory? = categories.firstOrNull { it.id == id }

    /**
     * One item of a panel, as the shell's fixed API for Items 1 and 2.
     *
     * [key] is the name the reader's `set_setting` knows, or null for an action that has
     * no single stored value. The panels add their labels themselves; Item 0 only fixes
     * the order and the keys so the shell does not have to change.
     */
    data class SettingsItem(val id: String, val key: String?, val msgid: String)
}
