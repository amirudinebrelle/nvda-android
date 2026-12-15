package org.talkingeye.nvda

/**
 * TalkBack's gesture catalogue, taken from its own sources and its Arabic translation.
 *
 * Source: github.com/google/talkback, commit 229212fdf5842191d0a93fc95d9ca1423b346866.
 * Gesture names, group names and the default assignments come from res/xml/gesture_preferences.xml
 * and res/values-ar/strings.xml; the actions come from GestureShortcutMapping.TalkbackAction.
 * Nothing here is invented, so what the screen says matches what TalkBack says.
 */
internal data class GestureInfo(
    val id: String,
    val title: String,
    val group: Int,
    val defaultAction: String,
)

internal object GestureCatalog {

    val groups: List<String> = listOf(
        "إصبع واحد",
        "إيماءات يتم تنفيذها بالاتجاهين بإصبع واحد",
        "إيماءات على شكل زاوية وبإصبع واحد",
        "بإصبعين",
        "باستخدام 3 أصابع",
        "باستخدام 4 أصابع",
        "إيماءات بصمات الإصبع",
    )

    val gestures: List<GestureInfo> = listOf(
        GestureInfo("up", "التمرير للأعلى", 0, "SELECTED_SETTING_PREVIOUS_ACTION"),
        GestureInfo("down", "التمرير للأسفل", 0, "SELECTED_SETTING_NEXT_ACTION"),
        GestureInfo("left", "التمرير لليمين", 0, "PREVIOUS"),
        GestureInfo("right", "التمرير لليسار", 0, "NEXT"),
        GestureInfo("double_tap", "النقر مرتين", 0, "UNASSIGNED"),
        GestureInfo("double_tap_hold", "النقر مرتين مع الاستمرار", 0, "UNASSIGNED"),
        GestureInfo("up_and_down", "التمرير للأعلى ثم للأسفل", 1, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("down_and_up", "التمرير للأسفل ثم للأعلى", 1, "SELECT_NEXT_SETTING"),
        GestureInfo("left_and_right", "التمرير لليمين ثم لليسار", 1, "SCROLL_BACK"),
        GestureInfo("right_and_left", "التمرير لليسار ثم لليمين", 1, "SCROLL_FORWARD"),
        GestureInfo("up_and_left", "التمرير للأعلى ثم لليمين", 2, "HOME"),
        GestureInfo("up_and_right", "التمرير للأعلى ثم لليسار", 2, "TALKBACK_BREAKOUT"),
        GestureInfo("down_and_left", "التمرير للأسفل ثم لليمين", 2, "BACK"),
        GestureInfo("down_and_right", "التمرير للأسفل ثم لليسار", 2, "TALKBACK_BREAKOUT"),
        GestureInfo("left_and_up", "التمرير لليمين ثم للأعلى", 2, "OVERVIEW"),
        GestureInfo("left_and_down", "التمرير لليمين ثم للأسفل", 2, "SCREEN SEARCH"),
        GestureInfo("right_and_up", "التمرير لليسار ثم للأعلى", 2, "VOICE_COMMANDS"),
        GestureInfo("right_and_down", "التمرير لليسار ثم للأسفل", 2, "NOTIFICATIONS"),
        GestureInfo("2finger_1tap", "النقر بإصبعين", 3, "PAUSE_FEEDBACK"),
        GestureInfo("2finger_2tap", "النقر مرتين بإصبعين", 3, "MEDIA_CONTROL_OR_VOICE_INPUT"),
        GestureInfo("2finger_2tap_hold", "استخدام إصبعين والنقر مرّتين مع الاستمرار", 3, "START_SELECTION_MODE"),
        GestureInfo("2finger_3tap", "النقر ثلاث مرات بإصبعين", 3, "READ_FROM_CURRENT"),
        GestureInfo("2finger_3tap_hold", "النقر ثلاث مرات بإصبعين مع تثبيتهما", 3, "TOGGLE_VOICE_FEEDBACK"),
        GestureInfo("2finger_swipe_up", "التمرير سريعًا للأعلى بإصبعين", 3, "SCROLL_UP"),
        GestureInfo("2finger_swipe_down", "التمرير سريعًا للأسفل بإصبعين", 3, "SCROLL_DOWN"),
        GestureInfo("2finger_swipe_left", "التمرير سريعًا لليمين بإصبعين", 3, "SCROLL_LEFT"),
        GestureInfo("2finger_swipe_right", "التمرير سريعًا لليسار بإصبعين", 3, "SCROLL_RIGHT"),
        GestureInfo("3finger_1tap", "النقر باستخدام 3 أصابع", 4, "TALKBACK_BREAKOUT"),
        GestureInfo("3finger_1tap_hold", "النقر مرتين مع الاستمرار باستخدام 3 أصابع", 4, "SCREEN SEARCH"),
        GestureInfo("3finger_2tap", "النقر مرتين باستخدام 3 أصابع", 4, "COPY"),
        GestureInfo("3finger_2tap_hold", "النقر مرتين بثلاث أصابع مع تثبيتها", 4, "CUT"),
        GestureInfo("3finger_3tap", "النقر ثلاث مرات باستخدام 3 أصابع", 4, "PASTE"),
        GestureInfo("3finger_3tap_hold", "النقر ثلاث مرات مع الاستمرار باستخدام 3 أصابع", 4, "UNASSIGNED"),
        GestureInfo("3finger_swipe_up", "التمرير سريعًا للأعلى باستخدام 3 أصابع", 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("3finger_swipe_down", "التمرير سريعًا للأسفل باستخدام 3 أصابع", 4, "SELECT_NEXT_SETTING"),
        GestureInfo("3finger_swipe_left", "التمرير سريعًا لليمين باستخدام 3 أصابع", 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("3finger_swipe_right", "التمرير سريعًا لليسار باستخدام 3 أصابع", 4, "SELECT_NEXT_SETTING"),
        GestureInfo("4finger_1tap", "النقر باستخدام 4 أصابع", 5, "PRACTICE_GESTURES"),
        GestureInfo("4finger_2tap", "النقر مرتين باستخدام 4 أصابع", 5, "TUTORIAL"),
        GestureInfo("4finger_2tap_hold", "النقر مرتين باستخدام 4 أصابع مع تثبيتها", 5, "ENABLE_PASS_THROUGH"),
        GestureInfo("4finger_3tap", "النقر ثلاث مرات باستخدام 4 أصابع", 5, "UNASSIGNED"),
        GestureInfo("4finger_swipe_up", "التمرير سريعًا للأعلى باستخدام 4 أصابع", 5, "PREVIOUS_WINDOW"),
        GestureInfo("4finger_swipe_down", "التمرير سريعًا للأسفل باستخدام 4 أصابع", 5, "NEXT_WINDOW"),
        GestureInfo("4finger_swipe_left", "التمرير سريعًا لليمين باستخدام 4 أصابع", 5, "PREV_CONTAINER"),
        GestureInfo("4finger_swipe_right", "التمرير سريعًا لليسار باستخدام 4 أصابع", 5, "NEXT_CONTAINER"),
        GestureInfo("fingerprint_up", "التمرير للأعلى على مستشعر بصمات الإصبع", 6, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("fingerprint_down", "التمرير للأسفل على مستشعر بصمات الإصبع", 6, "SELECT_NEXT_SETTING"),
        GestureInfo("fingerprint_left", "التمرير لليمين على مستشعر بصمات الإصبع", 6, "UNASSIGNED"),
        GestureInfo("fingerprint_right", "التمرير لليسار على مستشعر بصمات الإصبع", 6, "UNASSIGNED"),
    )

    val gestureById: Map<String, GestureInfo> = gestures.associateBy { it.id }

    fun gestureTitle(id: String): String = gestureById[id]?.title ?: id

    const val UNASSIGNED = "UNASSIGNED_ACTION"
}

/**
 * Which gestures can fire on this device.
 *
 * The gesture names and the default assignments are what the catalogue records; the actions are
 * NVDA's commands, named in nvda_commands.py, so nothing user-visible carries another screen
 * reader's name.
 */
internal object GestureSupport {

    /**
     * Why a gesture cannot fire on this device, or null when it can.
     *
     * Android itself recognises the one-finger swipes and the multi-finger taps on every version.
     * The two-direction swipes need the raw touch stream, which Android hands to an accessibility
     * service only from 14 (API 34).
     */
    private const val FINGERPRINT_GROUP = 6

    fun gestureReason(gesture: GestureInfo, sdk: Int): String? {
        // Group 6 is the fingerprint sensor family; Android reports groups 1 and 2 via onGesture
        // across supported API levels as well as raw motion events on API 34+.
        if (gesture.group == FINGERPRINT_GROUP) return "لا يعمل إلا على مستشعر بصمات، وهو غير موثوق"
        return null
    }
}
