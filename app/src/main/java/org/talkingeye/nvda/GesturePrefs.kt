package org.talkingeye.nvda

import android.content.Context

/**
 * Which action each gesture performs.
 *
 * TalkBack keeps this in SharedPreferences under one key per gesture, and so do we, so the
 * defaults are TalkBack's defaults and the user's own choices survive a restart.
 */
internal object GesturePrefs {

    private const val FILE = "gestures"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun commandFor(context: Context, gestureId: String): String {
        val stored = prefs(context).getString(gestureId, null)
        if (stored != null) return stored
        return defaultCommand(gestureId)
    }

    /** The default assignment, translated to the command of the same name here. */
    fun defaultCommand(gestureId: String): String {
        val wanted = GestureCatalog.gestureById[gestureId]?.defaultAction ?: GestureCatalog.UNASSIGNED
        val translated = ALIASES[wanted] ?: wanted
        return if (COMMANDS.contains(translated)) translated else GestureCatalog.UNASSIGNED
    }

    /**
     * Defaults that name the same thing under a different name. Two of the recorded defaults are
     * the other screen reader's own menu and its pause feedback; here they are our menu command and
     * NVDA's pause, which is what a user means by them.
     */
    private val ALIASES = mapOf(
        "TALKBACK_BREAKOUT" to "OPEN_NVDA_MENU",
        "PAUSE_FEEDBACK" to "PAUSE_OR_RESUME_FEEDBACK",
    )

    fun assign(context: Context, gestureId: String, commandId: String) {
        prefs(context).edit().putString(gestureId, commandId).apply()
    }

    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /** Every gesture currently running this command. */
    fun gesturesFor(context: Context, commandId: String): List<String> =
        GestureCatalog.gestures.filter { commandFor(context, it.id) == commandId }.map { it.id }

    /** The commands this port implements, so a stale default never survives. */
    private val COMMANDS = setOf(
        "PREVIOUS", "NEXT", "FIRST_IN_SCREEN", "LAST_IN_SCREEN", "PREV_CONTAINER", "NEXT_CONTAINER",
        "PREVIOUS_WINDOW", "NEXT_WINDOW", "PERFORM_CLICK", "PERFORM_DOUBLE_CLICK", "PERFORM_LONG_CLICK",
        "READ_FROM_TOP", "SAY_ALL_FROM_CURRENT", "READ_FROM_CURRENT", "REPEAT_LAST_PHRASE", "SPELL_LAST_PHRASE",
        "PAUSE_OR_RESUME_FEEDBACK", "TOGGLE_VOICE_FEEDBACK", "CYCLE_SPEECH_MODE", "SELECT_NEXT_SETTING",
        "SELECT_PREVIOUS_SETTING", "SELECTED_SETTING_NEXT_ACTION", "SELECTED_SETTING_PREVIOUS_ACTION",
        "SCROLL_FORWARD", "SCROLL_BACK", "SCROLL_UP", "SCROLL_DOWN", "SCROLL_LEFT", "SCROLL_RIGHT",
        "HOME", "BACK", "OVERVIEW", "NOTIFICATIONS", "QUICK_SETTINGS", "ANNOUNCE_CURRENT_TIME_AND_DATE",
        "ANNOUNCE_BATTERY_STATE", "REPORT_FOCUS", "READ_CLIPBOARD", "EXPORT_LOG", "COPY_LAST_SPOKEN",
        "READ_CURRENT_LINE", "READ_SELECTION", "ANNOUNCE_CURRENT_TITLE", "INCREASE_VOLUME",
        "DECREASE_VOLUME", "COPY", "CUT", "PASTE", "SAVE_CONFIGURATION", "OPEN_NVDA_MENU",
        "REVIEW_PREV_CHAR", "REVIEW_NEXT_CHAR", "REVIEW_PREV_WORD", "REVIEW_NEXT_WORD",
        "REVIEW_PREV_LINE", "REVIEW_NEXT_LINE", "REVIEW_CURRENT_LINE", "REVIEW_PREV_MODE",
        "REVIEW_NEXT_MODE", "ENABLE_PASS_THROUGH",
    )
}
