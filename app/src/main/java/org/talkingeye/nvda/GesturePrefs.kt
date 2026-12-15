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

    const val LAYOUT_TALKBACK = "talkback"
    const val LAYOUT_NVDA = "nvda"
    const val MODE_OBJECT = "object"
    const val MODE_TEXT = "text"

    @Volatile
    private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context): SharedPreferences {
        if (appContext == null) appContext = context.applicationContext
        return context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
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

    fun readStatusBar(context: Context): Boolean =
        prefs(context).getBoolean(KEY_READ_STATUS_BAR, true)

    fun setReadStatusBar(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_READ_STATUS_BAR, enabled).apply()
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
        "SCROLL_LEFT", "SCROLL_RIGHT", "HOME", "BACK", "OVERVIEW", "NOTIFICATIONS", "QUICK_SETTINGS",
        "ANNOUNCE_CURRENT_TIME_AND_DATE", "ANNOUNCE_BATTERY_STATE", "REPORT_FOCUS", "READ_CLIPBOARD",
        "EXPORT_LOG", "COPY_LAST_SPOKEN", "READ_CURRENT_LINE", "READ_SELECTION", "ANNOUNCE_CURRENT_TITLE",
        "INCREASE_VOLUME", "DECREASE_VOLUME", "COPY", "CUT", "PASTE", "SAVE_CONFIGURATION", "OPEN_NVDA_MENU",
        "REVIEW_PREV_CHAR", "REVIEW_NEXT_CHAR", "REVIEW_PREV_WORD", "REVIEW_NEXT_WORD",
        "REVIEW_PREV_LINE", "REVIEW_NEXT_LINE", "REVIEW_CURRENT_LINE", "REVIEW_CURRENT_WORD",
        "REVIEW_PREV_MODE", "REVIEW_NEXT_MODE", "ENABLE_PASS_THROUGH",
    )
}
