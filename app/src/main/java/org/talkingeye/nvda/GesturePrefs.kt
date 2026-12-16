package org.talkingeye.nvda

import android.content.Context
import android.content.SharedPreferences

/**
 * Stores touch gesture layout (`talkback` vs `nvda`), NVDA touch mode (`object` vs `text`),
 * status bar reading toggle, and per-layout gesture bindings in SharedPreferences.
 */
internal object GesturePrefs {

    private const val FILE = "gestures"
    private const val KEY_TOUCH_LAYOUT = "__pref_touch_layout"
    private const val KEY_TOUCH_MODE = "__pref_touch_mode"
    private const val KEY_READ_STATUS_BAR = "__pref_read_status_bar"
    private const val KEY_SPEAK_POSITIONS = "__pref_speak_positions"
    private const val KEY_SPEAK_SCROLL_PROGRESS = "__pref_speak_scroll_progress"
    private const val KEY_SCROLL_ANNOUNCE_MODE = "__pref_scroll_announce_mode"
    private const val KEY_TWO_FINGER_DRAG_SCROLL = "__pref_two_finger_drag_scroll"
    private const val KEY_SCROLL_STEP_MODE = "__pref_scroll_step_mode"
    private const val KEY_ANNOUNCE_DYNAMIC_CHANGES = "__pref_announce_dynamic_changes"
    private const val KEY_SINGLE_TAP_NAV_BAR = "__pref_single_tap_nav_bar"
    private const val KEY_SCREEN_CURTAIN = "__pref_screen_curtain"
    private const val KEY_KEYBOARD_TYPING_MODE = "__pref_keyboard_typing_mode"
    private const val KEY_PASSWORD_ECHO_STYLE = "__pref_password_echo_style"
    private const val KEY_SPEAK_CONTROL_TYPES = "__pref_speak_control_types"
    private const val KEY_SWIPE_DIRECTION_MODE = "__pref_swipe_direction_mode"
    private const val KEY_OCR_LANGUAGE = "__pref_ocr_language"
    private const val KEY_NOTIFY_MODE = "__pref_notification_speech_mode"
    private const val KEY_SPEAK_NOTIFY_SOURCE = "__pref_speak_notification_source"
    private const val KEY_WAKE_TIME_MODE = "__pref_wake_time_mode"
    private const val KEY_WAKE_BATTERY_MODE = "__pref_wake_battery_mode"

    const val LAYOUT_TALKBACK = "talkback"
    const val LAYOUT_NVDA = "nvda"
    const val MODE_OBJECT = "object"
    const val MODE_TEXT = "text"
    const val SCROLL_STEP_STAGE = "stage"
    const val SCROLL_STEP_PAGE = "page"
    const val SCROLL_ANNOUNCE_FOCUSED = "focused"
    const val SCROLL_ANNOUNCE_RANGE = "range"
    const val SCROLL_ANNOUNCE_BOTH = "both"
    const val SCROLL_ANNOUNCE_NONE = "none"
    const val KEYBOARD_TYPING_LIFT_IME = "lift_ime"
    const val KEYBOARD_TYPING_LIFT_IME_ALL = "lift_ime_all"
    const val KEYBOARD_TYPING_DOUBLE_TAP = "double_tap"
    const val PASSWORD_ECHO_STAR = "star"
    const val PASSWORD_ECHO_BULLET = "bullet"
    const val PASSWORD_ECHO_OFF = "none"
    const val SWIPE_DIR_SYSTEM = "system"
    const val SWIPE_DIR_LTR = "ltr"
    const val SWIPE_DIR_RTL = "rtl"
    const val NOTIFY_MODE_OFF = "off"
    const val NOTIFY_MODE_UNLOCKED_ONLY = "unlocked_only"
    const val NOTIFY_MODE_ALWAYS = "always"
    const val WAKE_TIME_OFF = "off"
    const val WAKE_TIME_LOCKED_ONLY = "locked_only"
    const val WAKE_TIME_ALWAYS = "always"
    const val WAKE_BATTERY_OFF = "off"
    const val WAKE_BATTERY_CHARGING_ONLY = "charging_only"
    const val WAKE_BATTERY_ALWAYS = "always"

    @Volatile
    private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context): SharedPreferences {
        if (appContext == null) appContext = context.applicationContext
        return DeviceStorage.prefs(context, FILE)
    }

    private fun requireAppContext(): Context? = appContext

    fun touchLayout(context: Context): String {
        val raw = prefs(context).getString(KEY_TOUCH_LAYOUT, LAYOUT_TALKBACK).orEmpty()
        return if (raw == LAYOUT_NVDA) LAYOUT_NVDA else LAYOUT_TALKBACK
    }

    fun setTouchLayout(context: Context, layout: String) {
        val normalized = if (layout == LAYOUT_NVDA) LAYOUT_NVDA else LAYOUT_TALKBACK
        prefs(context).edit().putString(KEY_TOUCH_LAYOUT, normalized).apply()
    }

    fun touchMode(context: Context): String {
        val raw = prefs(context).getString(KEY_TOUCH_MODE, MODE_OBJECT).orEmpty()
        return if (raw == MODE_TEXT) MODE_TEXT else MODE_OBJECT
    }

    fun setTouchMode(context: Context, mode: String) {
        val normalized = if (mode == MODE_TEXT) MODE_TEXT else MODE_OBJECT
        prefs(context).edit().putString(KEY_TOUCH_MODE, normalized).apply()
    }

    private fun boolPref(context: Context, key: String, default: Boolean = true): Boolean =
        prefs(context).getBoolean(key, default)

    private fun setBoolPref(context: Context, key: String, enabled: Boolean) {
        prefs(context).edit().putBoolean(key, enabled).apply()
    }

    fun readStatusBar(context: Context): Boolean = boolPref(context, KEY_READ_STATUS_BAR)

    fun setReadStatusBar(context: Context, enabled: Boolean) = setBoolPref(context, KEY_READ_STATUS_BAR, enabled)

    fun speakPositions(context: Context): Boolean = boolPref(context, KEY_SPEAK_POSITIONS)

    fun setSpeakPositions(context: Context, enabled: Boolean) = setBoolPref(context, KEY_SPEAK_POSITIONS, enabled)

    fun speakScrollProgress(context: Context): Boolean =
        scrollAnnounceMode(context) != SCROLL_ANNOUNCE_NONE

    fun setSpeakScrollProgress(context: Context, enabled: Boolean) {
        setBoolPref(context, KEY_SPEAK_SCROLL_PROGRESS, enabled)
        if (!enabled) {
            setScrollAnnounceMode(context, SCROLL_ANNOUNCE_NONE)
        } else if (scrollAnnounceMode(context) == SCROLL_ANNOUNCE_NONE) {
            setScrollAnnounceMode(context, SCROLL_ANNOUNCE_FOCUSED)
        }
    }

    fun scrollAnnounceMode(context: Context): String {
        val raw = prefs(context).getString(KEY_SCROLL_ANNOUNCE_MODE, null)
        if (raw != null) {
            return when (raw) {
                SCROLL_ANNOUNCE_RANGE,
                SCROLL_ANNOUNCE_BOTH,
                SCROLL_ANNOUNCE_NONE,
                -> raw
                else -> SCROLL_ANNOUNCE_FOCUSED
            }
        }
        return if (boolPref(context, KEY_SPEAK_SCROLL_PROGRESS, default = true)) {
            SCROLL_ANNOUNCE_FOCUSED
        } else {
            SCROLL_ANNOUNCE_NONE
        }
    }

    fun setScrollAnnounceMode(context: Context, mode: String) {
        val normalized = when (mode) {
            SCROLL_ANNOUNCE_RANGE,
            SCROLL_ANNOUNCE_BOTH,
            SCROLL_ANNOUNCE_NONE,
            -> mode
            else -> SCROLL_ANNOUNCE_FOCUSED
        }
        prefs(context).edit()
            .putString(KEY_SCROLL_ANNOUNCE_MODE, normalized)
            .putBoolean(KEY_SPEAK_SCROLL_PROGRESS, normalized != SCROLL_ANNOUNCE_NONE)
            .apply()
    }

    fun twoFingerDragScroll(context: Context): Boolean =
        boolPref(context, KEY_TWO_FINGER_DRAG_SCROLL, default = true)

    fun setTwoFingerDragScroll(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_TWO_FINGER_DRAG_SCROLL, enabled)

    fun scrollStepMode(context: Context): String {
        val raw = prefs(context).getString(KEY_SCROLL_STEP_MODE, SCROLL_STEP_STAGE).orEmpty()
        return if (raw == SCROLL_STEP_PAGE) SCROLL_STEP_PAGE else SCROLL_STEP_STAGE
    }

    fun setScrollStepMode(context: Context, mode: String) {
        val normalized = if (mode == SCROLL_STEP_PAGE) SCROLL_STEP_PAGE else SCROLL_STEP_STAGE
        prefs(context).edit().putString(KEY_SCROLL_STEP_MODE, normalized).apply()
    }

    fun announceDynamicChanges(context: Context): Boolean = boolPref(context, KEY_ANNOUNCE_DYNAMIC_CHANGES)

    fun setAnnounceDynamicChanges(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_ANNOUNCE_DYNAMIC_CHANGES, enabled)

    fun singleTapNavBar(context: Context): Boolean = boolPref(context, KEY_SINGLE_TAP_NAV_BAR, default = false)

    fun setSingleTapNavBar(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_SINGLE_TAP_NAV_BAR, enabled)

    fun screenCurtain(context: Context): Boolean = boolPref(context, KEY_SCREEN_CURTAIN, default = false)

    fun setScreenCurtain(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_SCREEN_CURTAIN, enabled)

    fun keyboardTypingMode(context: Context): String {
        return when (prefs(context).getString(KEY_KEYBOARD_TYPING_MODE, KEYBOARD_TYPING_LIFT_IME)) {
            KEYBOARD_TYPING_LIFT_IME_ALL -> KEYBOARD_TYPING_LIFT_IME_ALL
            KEYBOARD_TYPING_DOUBLE_TAP -> KEYBOARD_TYPING_DOUBLE_TAP
            else -> KEYBOARD_TYPING_LIFT_IME
        }
    }

    fun setKeyboardTypingMode(context: Context, mode: String) {
        val normalized = when (mode) {
            KEYBOARD_TYPING_LIFT_IME_ALL -> KEYBOARD_TYPING_LIFT_IME_ALL
            KEYBOARD_TYPING_DOUBLE_TAP -> KEYBOARD_TYPING_DOUBLE_TAP
            else -> KEYBOARD_TYPING_LIFT_IME
        }
        prefs(context).edit().putString(KEY_KEYBOARD_TYPING_MODE, normalized).apply()
    }

    fun passwordEchoStyle(context: Context): String {
        return when (prefs(context).getString(KEY_PASSWORD_ECHO_STYLE, PASSWORD_ECHO_STAR)) {
            PASSWORD_ECHO_BULLET -> PASSWORD_ECHO_BULLET
            PASSWORD_ECHO_OFF -> PASSWORD_ECHO_OFF
            else -> PASSWORD_ECHO_STAR
        }
    }

    fun setPasswordEchoStyle(context: Context, style: String) {
        val normalized = when (style) {
            PASSWORD_ECHO_BULLET -> PASSWORD_ECHO_BULLET
            PASSWORD_ECHO_OFF -> PASSWORD_ECHO_OFF
            else -> PASSWORD_ECHO_STAR
        }
        prefs(context).edit().putString(KEY_PASSWORD_ECHO_STYLE, normalized).apply()
    }

    fun speakControlTypes(context: Context): Boolean =
        boolPref(context, KEY_SPEAK_CONTROL_TYPES, default = true)

    fun setSpeakControlTypes(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_SPEAK_CONTROL_TYPES, enabled)

    fun swipeDirectionMode(context: Context): String {
        return when (prefs(context).getString(KEY_SWIPE_DIRECTION_MODE, SWIPE_DIR_SYSTEM)) {
            SWIPE_DIR_LTR -> SWIPE_DIR_LTR
            SWIPE_DIR_RTL -> SWIPE_DIR_RTL
            else -> SWIPE_DIR_SYSTEM
        }
    }

    fun setSwipeDirectionMode(context: Context, mode: String) {
        val normalized = when (mode) {
            SWIPE_DIR_LTR -> SWIPE_DIR_LTR
            SWIPE_DIR_RTL -> SWIPE_DIR_RTL
            else -> SWIPE_DIR_SYSTEM
        }
        prefs(context).edit().putString(KEY_SWIPE_DIRECTION_MODE, normalized).apply()
    }

    fun ocrLanguage(context: Context): String =
        prefs(context).getString(KEY_OCR_LANGUAGE, "auto")?.trim()?.ifEmpty { "auto" } ?: "auto"

    fun setOcrLanguage(context: Context, lang: String) {
        val normalized = lang.trim().ifEmpty { "auto" }
        prefs(context).edit().putString(KEY_OCR_LANGUAGE, normalized).apply()
    }

    fun notificationSpeechMode(context: Context): String {
        return when (prefs(context).getString(KEY_NOTIFY_MODE, NOTIFY_MODE_UNLOCKED_ONLY)) {
            NOTIFY_MODE_OFF -> NOTIFY_MODE_OFF
            NOTIFY_MODE_ALWAYS -> NOTIFY_MODE_ALWAYS
            else -> NOTIFY_MODE_UNLOCKED_ONLY
        }
    }

    fun setNotificationSpeechMode(context: Context, mode: String) {
        val normalized = when (mode) {
            NOTIFY_MODE_OFF -> NOTIFY_MODE_OFF
            NOTIFY_MODE_ALWAYS -> NOTIFY_MODE_ALWAYS
            else -> NOTIFY_MODE_UNLOCKED_ONLY
        }
        prefs(context).edit().putString(KEY_NOTIFY_MODE, normalized).apply()
    }

    fun speakNotificationSource(context: Context): Boolean =
        boolPref(context, KEY_SPEAK_NOTIFY_SOURCE, default = true)

    fun setSpeakNotificationSource(context: Context, enabled: Boolean) =
        setBoolPref(context, KEY_SPEAK_NOTIFY_SOURCE, enabled)

    fun announceTimeOnScreenWake(context: Context): String {
        return when (prefs(context).getString(KEY_WAKE_TIME_MODE, WAKE_TIME_LOCKED_ONLY)) {
            WAKE_TIME_OFF -> WAKE_TIME_OFF
            WAKE_TIME_ALWAYS -> WAKE_TIME_ALWAYS
            else -> WAKE_TIME_LOCKED_ONLY
        }
    }

    fun setAnnounceTimeOnScreenWake(context: Context, mode: String) {
        val normalized = when (mode) {
            WAKE_TIME_OFF -> WAKE_TIME_OFF
            WAKE_TIME_ALWAYS -> WAKE_TIME_ALWAYS
            else -> WAKE_TIME_LOCKED_ONLY
        }
        prefs(context).edit().putString(KEY_WAKE_TIME_MODE, normalized).apply()
    }

    fun announceBatteryOnScreenWake(context: Context): String {
        return when (prefs(context).getString(KEY_WAKE_BATTERY_MODE, WAKE_BATTERY_CHARGING_ONLY)) {
            WAKE_BATTERY_OFF -> WAKE_BATTERY_OFF
            WAKE_BATTERY_ALWAYS -> WAKE_BATTERY_ALWAYS
            else -> WAKE_BATTERY_CHARGING_ONLY
        }
    }

    fun setAnnounceBatteryOnScreenWake(context: Context, mode: String) {
        val normalized = when (mode) {
            WAKE_BATTERY_OFF -> WAKE_BATTERY_OFF
            WAKE_BATTERY_ALWAYS -> WAKE_BATTERY_ALWAYS
            else -> WAKE_BATTERY_CHARGING_ONLY
        }
        prefs(context).edit().putString(KEY_WAKE_BATTERY_MODE, normalized).apply()
    }

    @JvmStatic
    fun getTouchLayout(): String = requireAppContext()?.let { touchLayout(it) } ?: LAYOUT_TALKBACK

    @JvmStatic
    fun setTouchLayout(layout: String) {
        requireAppContext()?.let { setTouchLayout(it, layout) }
    }

    @JvmStatic
    fun getTouchMode(): String = requireAppContext()?.let { touchMode(it) } ?: MODE_OBJECT

    @JvmStatic
    fun setTouchMode(mode: String) {
        requireAppContext()?.let { setTouchMode(it, mode) }
    }

    @JvmStatic
    fun getReadStatusBar(): Boolean = requireAppContext()?.let { readStatusBar(it) } ?: true

    @JvmStatic
    fun setReadStatusBar(enabled: Boolean) {
        requireAppContext()?.let { setReadStatusBar(it, enabled) }
    }

    @JvmStatic
    fun getSpeakPositions(): Boolean = requireAppContext()?.let { speakPositions(it) } ?: true

    @JvmStatic
    fun setSpeakPositions(enabled: Boolean) {
        requireAppContext()?.let { setSpeakPositions(it, enabled) }
    }

    @JvmStatic
    fun getSpeakScrollProgress(): Boolean = requireAppContext()?.let { speakScrollProgress(it) } ?: true

    @JvmStatic
    fun setSpeakScrollProgress(enabled: Boolean) {
        requireAppContext()?.let { setSpeakScrollProgress(it, enabled) }
    }

    @JvmStatic
    fun getScrollAnnounceMode(): String = requireAppContext()?.let { scrollAnnounceMode(it) } ?: SCROLL_ANNOUNCE_FOCUSED

    @JvmStatic
    fun setScrollAnnounceMode(mode: String) {
        requireAppContext()?.let { setScrollAnnounceMode(it, mode) }
    }

    @JvmStatic
    fun getTwoFingerDragScroll(): Boolean = requireAppContext()?.let { twoFingerDragScroll(it) } ?: true

    @JvmStatic
    fun setTwoFingerDragScroll(enabled: Boolean) {
        requireAppContext()?.let { setTwoFingerDragScroll(it, enabled) }
    }

    @JvmStatic
    fun getScrollStepMode(): String = requireAppContext()?.let { scrollStepMode(it) } ?: SCROLL_STEP_STAGE

    @JvmStatic
    fun setScrollStepMode(mode: String) {
        requireAppContext()?.let { setScrollStepMode(it, mode) }
    }

    @JvmStatic
    fun getAnnounceDynamicChanges(): Boolean = requireAppContext()?.let { announceDynamicChanges(it) } ?: true

    @JvmStatic
    fun setAnnounceDynamicChanges(enabled: Boolean) {
        requireAppContext()?.let { setAnnounceDynamicChanges(it, enabled) }
    }

    @JvmStatic
    fun getSingleTapNavBar(): Boolean = requireAppContext()?.let { singleTapNavBar(it) } ?: false

    @JvmStatic
    fun setSingleTapNavBar(enabled: Boolean) {
        requireAppContext()?.let { setSingleTapNavBar(it, enabled) }
    }

    @JvmStatic
    fun getScreenCurtain(): Boolean = requireAppContext()?.let { screenCurtain(it) } ?: false

    @JvmStatic
    fun setScreenCurtain(enabled: Boolean) {
        requireAppContext()?.let { setScreenCurtain(it, enabled) }
    }

    @JvmStatic
    fun getKeyboardTypingMode(): String =
        requireAppContext()?.let { keyboardTypingMode(it) } ?: KEYBOARD_TYPING_LIFT_IME

    @JvmStatic
    fun setKeyboardTypingMode(mode: String) {
        requireAppContext()?.let { setKeyboardTypingMode(it, mode) }
    }

    @JvmStatic
    fun getPasswordEchoStyle(): String =
        requireAppContext()?.let { passwordEchoStyle(it) } ?: PASSWORD_ECHO_STAR

    @JvmStatic
    fun setPasswordEchoStyle(style: String) {
        requireAppContext()?.let { setPasswordEchoStyle(it, style) }
    }

    @JvmStatic
    fun getSpeakControlTypes(): Boolean = requireAppContext()?.let { speakControlTypes(it) } ?: true

    @JvmStatic
    fun setSpeakControlTypes(enabled: Boolean) {
        requireAppContext()?.let { setSpeakControlTypes(it, enabled) }
    }

    @JvmStatic
    fun getSwipeDirectionMode(): String =
        requireAppContext()?.let { swipeDirectionMode(it) } ?: SWIPE_DIR_SYSTEM

    @JvmStatic
    fun setSwipeDirectionMode(mode: String) {
        requireAppContext()?.let { setSwipeDirectionMode(it, mode) }
    }

    @JvmStatic
    fun getOcrLanguage(): String =
        requireAppContext()?.let { ocrLanguage(it) } ?: "auto"

    @JvmStatic
    fun setOcrLanguage(lang: String) {
        requireAppContext()?.let { setOcrLanguage(it, lang) }
    }

    @JvmStatic
    fun getNotificationSpeechMode(): String =
        requireAppContext()?.let { notificationSpeechMode(it) } ?: NOTIFY_MODE_UNLOCKED_ONLY

    @JvmStatic
    fun setNotificationSpeechMode(mode: String) {
        requireAppContext()?.let { setNotificationSpeechMode(it, mode) }
    }

    @JvmStatic
    fun getSpeakNotificationSource(): Boolean =
        requireAppContext()?.let { speakNotificationSource(it) } ?: true

    @JvmStatic
    fun setSpeakNotificationSource(enabled: Boolean) {
        requireAppContext()?.let { setSpeakNotificationSource(it, enabled) }
    }

    @JvmStatic
    fun getAnnounceTimeOnScreenWake(): String =
        requireAppContext()?.let { announceTimeOnScreenWake(it) } ?: WAKE_TIME_LOCKED_ONLY

    @JvmStatic
    fun setAnnounceTimeOnScreenWake(mode: String) {
        requireAppContext()?.let { setAnnounceTimeOnScreenWake(it, mode) }
    }

    @JvmStatic
    fun getAnnounceBatteryOnScreenWake(): String =
        requireAppContext()?.let { announceBatteryOnScreenWake(it) } ?: WAKE_BATTERY_CHARGING_ONLY

    @JvmStatic
    fun setAnnounceBatteryOnScreenWake(mode: String) {
        requireAppContext()?.let { setAnnounceBatteryOnScreenWake(it, mode) }
    }

    private fun nvdaKey(mode: String, gestureId: String): String =
        if (isModeScopedGesture(gestureId)) "nvda:$mode:$gestureId" else "nvda:$gestureId"

    /** Single/two-finger directional flicks and 3-finger swipe down vary by NVDA touch mode. */
    fun isModeScopedGesture(gestureId: String): Boolean = gestureId in MODE_SCOPED_GESTURES

    fun commandFor(
        context: Context,
        gestureId: String,
        layout: String = touchLayout(context),
        mode: String = touchMode(context),
    ): String {
        val p = prefs(context)
        if (layout == LAYOUT_NVDA) {
            val modeOverride = p.getString("nvda:$mode:$gestureId", null)
            if (modeOverride != null) return modeOverride
            val globalOverride = p.getString("nvda:$gestureId", null)
            if (globalOverride != null) return globalOverride
            return defaultCommand(LAYOUT_NVDA, mode, gestureId)
        }
        val stored = p.getString(gestureId, null)
        if (stored != null) return stored
        return defaultCommand(LAYOUT_TALKBACK, mode, gestureId)
    }

    fun defaultCommand(gestureId: String): String =
        defaultCommand(LAYOUT_TALKBACK, MODE_OBJECT, gestureId)

    fun defaultCommand(layout: String, mode: String, gestureId: String): String {
        val candidate = if (layout == LAYOUT_NVDA) {
            nvdaDefaultCommand(mode, gestureId)
        } else {
            val wanted = GestureCatalog.gestureById[gestureId]?.defaultAction ?: GestureCatalog.UNASSIGNED
            ALIASES[wanted] ?: wanted
        }
        return if (COMMANDS.contains(candidate)) candidate else GestureCatalog.UNASSIGNED
    }

    private fun nvdaDefaultCommand(mode: String, gestureId: String): String {
        val scoped = when (mode) {
            MODE_TEXT -> NVDA_TEXT_DEFAULTS[gestureId]
            else -> NVDA_OBJECT_DEFAULTS[gestureId]
        }
        return scoped ?: NVDA_GLOBAL_DEFAULTS[gestureId] ?: GestureCatalog.UNASSIGNED
    }

    fun assign(
        context: Context,
        gestureId: String,
        commandId: String,
        layout: String = touchLayout(context),
        mode: String = touchMode(context),
    ) {
        val key = if (layout == LAYOUT_NVDA) nvdaKey(mode, gestureId) else gestureId
        prefs(context).edit().putString(key, commandId).apply()
    }

    fun reset(context: Context, layout: String = touchLayout(context)) {
        val p = prefs(context)
        val editor = p.edit()
        if (layout == LAYOUT_NVDA) {
            for (key in p.all.keys) {
                if (key.startsWith("nvda:")) editor.remove(key)
            }
        } else {
            for (key in p.all.keys) {
                if (!key.startsWith("__pref_") && !key.startsWith("nvda:")) editor.remove(key)
            }
        }
        editor.apply()
    }

    fun gesturesFor(context: Context, commandId: String): List<String> =
        GestureCatalog.gestures.filter { commandFor(context, it.id) == commandId }.map { it.id }

    private val ALIASES = mapOf(
        "TALKBACK_BREAKOUT" to "OPEN_NVDA_MENU",
        "PAUSE_FEEDBACK" to "PAUSE_OR_RESUME_FEEDBACK",
    )

    private val MODE_SCOPED_GESTURES = setOf(
        "left", "right", "up", "down",
        "2finger_swipe_left", "2finger_swipe_right", "2finger_swipe_up", "2finger_swipe_down",
        "3finger_swipe_down",
    )

    private val NVDA_OBJECT_DEFAULTS = mapOf(
        "left" to "PREVIOUS",
        "right" to "NEXT",
        "up" to "PREV_CONTAINER",
        "down" to "NEXT_CONTAINER",
        "2finger_swipe_up" to "REVIEW_NEXT_MODE",
        "2finger_swipe_down" to "REVIEW_PREV_MODE",
        "2finger_swipe_left" to "SCROLL_LEFT",
        "2finger_swipe_right" to "SCROLL_RIGHT",
        "3finger_swipe_down" to "SELECTED_SETTING_NEXT_ACTION",
    )

    private val NVDA_TEXT_DEFAULTS = mapOf(
        "left" to "REVIEW_PREV_CHAR",
        "right" to "REVIEW_NEXT_CHAR",
        "up" to "REVIEW_PREV_LINE",
        "down" to "REVIEW_NEXT_LINE",
        "2finger_swipe_left" to "REVIEW_PREV_WORD",
        "2finger_swipe_right" to "REVIEW_NEXT_WORD",
        "2finger_swipe_up" to "REVIEW_CURRENT_WORD",
        "2finger_swipe_down" to "REVIEW_PREV_MODE",
        "3finger_swipe_down" to "SAY_ALL_FROM_CURRENT",
    )

    private val NVDA_GLOBAL_DEFAULTS = mapOf(
        "double_tap" to GestureCatalog.UNASSIGNED,
        "double_tap_hold" to GestureCatalog.UNASSIGNED,
        "2finger_1tap" to "PAUSE_OR_RESUME_FEEDBACK",
        "2finger_2tap" to "OPEN_NVDA_MENU",
        "2finger_3tap" to "READ_FROM_CURRENT",
        "2finger_3tap_hold" to "TOGGLE_VOICE_FEEDBACK",
        "3finger_1tap" to "CYCLE_TOUCH_MODE",
        "3finger_2tap" to "COPY",
        "3finger_2tap_hold" to "CUT",
        "3finger_3tap" to "PASTE",
        "3finger_3tap_hold" to "CYCLE_TOUCH_LAYOUT",
        "3finger_swipe_up" to "SELECTED_SETTING_PREVIOUS_ACTION",
        "3finger_swipe_left" to "SELECT_PREVIOUS_SETTING",
        "3finger_swipe_right" to "SELECT_NEXT_SETTING",
        "4finger_2tap_hold" to "ENABLE_PASS_THROUGH",
        "4finger_swipe_up" to "PREVIOUS_WINDOW",
        "4finger_swipe_down" to "NEXT_WINDOW",
        "4finger_swipe_left" to "PREV_CONTAINER",
        "4finger_swipe_right" to "NEXT_CONTAINER",
        "up_and_down" to "SELECT_PREVIOUS_SETTING",
        "down_and_up" to "SELECT_NEXT_SETTING",
        "left_and_right" to "SCROLL_BACK",
        "right_and_left" to "SCROLL_FORWARD",
        "up_and_left" to "HOME",
        "up_and_right" to "OPEN_NVDA_MENU",
        "down_and_left" to "BACK",
        "down_and_right" to "OPEN_NVDA_MENU",
        "left_and_up" to "OVERVIEW",
        "right_and_down" to "NOTIFICATIONS",
    )

    private val COMMANDS = setOf(
        "PREVIOUS", "NEXT", "FIRST_IN_SCREEN", "LAST_IN_SCREEN", "PREV_CONTAINER", "NEXT_CONTAINER",
        "PREVIOUS_WINDOW", "NEXT_WINDOW", "PERFORM_CLICK", "PERFORM_DOUBLE_CLICK", "PERFORM_LONG_CLICK",
        "READ_FROM_TOP", "SAY_ALL_FROM_CURRENT", "READ_FROM_CURRENT", "REPEAT_LAST_PHRASE", "SPELL_LAST_PHRASE",
        "PAUSE_OR_RESUME_FEEDBACK", "TOGGLE_VOICE_FEEDBACK", "CYCLE_SPEECH_MODE", "CYCLE_TOUCH_MODE",
        "CYCLE_TOUCH_LAYOUT", "SELECT_NEXT_SETTING", "SELECT_PREVIOUS_SETTING", "SELECTED_SETTING_NEXT_ACTION",
        "SELECTED_SETTING_PREVIOUS_ACTION", "SCROLL_FORWARD", "SCROLL_BACK", "SCROLL_UP", "SCROLL_DOWN",
        "SCROLL_LEFT", "SCROLL_RIGHT", "TOGGLE_SLOW_SCROLL_FORWARD", "TOGGLE_SLOW_SCROLL_BACKWARD",
        "HOME", "BACK", "OVERVIEW", "NOTIFICATIONS", "QUICK_SETTINGS",
        "ANNOUNCE_CURRENT_TIME_AND_DATE", "ANNOUNCE_BATTERY_STATE", "REPORT_FOCUS", "READ_CLIPBOARD",
        "EXPORT_LOG", "COPY_LAST_SPOKEN", "READ_CURRENT_LINE", "READ_SELECTION", "ANNOUNCE_CURRENT_TITLE",
        "INCREASE_VOLUME", "DECREASE_VOLUME", "COPY", "CUT", "PASTE", "SAVE_CONFIGURATION", "OPEN_NVDA_MENU",
        "REVIEW_PREV_CHAR", "REVIEW_NEXT_CHAR", "REVIEW_PREV_WORD", "REVIEW_NEXT_WORD",
        "REVIEW_PREV_LINE", "REVIEW_NEXT_LINE", "REVIEW_CURRENT_LINE", "REVIEW_CURRENT_WORD",
        "REVIEW_PREV_MODE", "REVIEW_NEXT_MODE", "ENABLE_PASS_THROUGH", "TOGGLE_SCREEN_CURTAIN",
        "OCR_CURRENT_ITEM", "OCR_SCREEN", "INSPECT_UI_TREE",
    )
}
