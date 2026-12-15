package org.talkingeye.nvda

import android.content.Context

/**
 * TalkBack's gesture catalogue, with English defaults and original Arabic wording.
 *
 * Source: github.com/google/talkback, commit 229212fdf5842191d0a93fc95d9ca1423b346866.
 * Gesture names, group names and default assignments match TalkBack's res/xml/gesture_preferences.xml
 * while the actions are NVDA commands defined in nvda_commands.py.
 */
internal data class GestureInfo(
    val id: String,
    val titleEn: String,
    val titleAr: String,
    val group: Int,
    val defaultAction: String,
) {
    val title: String get() = titleEn

    fun title(context: Context): String = if (LocaleHelper.isArabic(context)) titleAr else titleEn
}

internal object GestureCatalog {

    private val groupsEn: List<String> = listOf(
        "1 finger",
        "1-finger back-and-forth",
        "1-finger angle",
        "2 fingers",
        "3 fingers",
        "4 fingers",
        "Fingerprint gestures",
    )

    private val groupsAr: List<String> = listOf(
        "إصبع واحد",
        "إيماءات يتم تنفيذها بالاتجاهين بإصبع واحد",
        "إيماءات على شكل زاوية وبإصبع واحد",
        "بإصبعين",
        "باستخدام 3 أصابع",
        "باستخدام 4 أصابع",
        "إيماءات بصمات الإصبع",
    )

    fun groups(context: Context): List<String> =
        if (LocaleHelper.isArabic(context)) groupsAr else groupsEn

    val gestures: List<GestureInfo> = listOf(
        GestureInfo("up", "Swipe up", "التمرير للأعلى", 0, "SELECTED_SETTING_PREVIOUS_ACTION"),
        GestureInfo("down", "Swipe down", "التمرير للأسفل", 0, "SELECTED_SETTING_NEXT_ACTION"),
        GestureInfo("left", "Swipe left", "التمرير لليمين", 0, "PREVIOUS"),
        GestureInfo("right", "Swipe right", "التمرير لليسار", 0, "NEXT"),
        GestureInfo("double_tap", "Double tap", "النقر مرتين", 0, "UNASSIGNED"),
        GestureInfo("double_tap_hold", "Double tap and hold", "النقر مرتين مع الاستمرار", 0, "UNASSIGNED"),
        GestureInfo("up_and_down", "Swipe up then down", "التمرير للأعلى ثم للأسفل", 1, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("down_and_up", "Swipe down then up", "التمرير للأسفل ثم للأعلى", 1, "SELECT_NEXT_SETTING"),
        GestureInfo("left_and_right", "Swipe left then right", "التمرير لليمين ثم لليسار", 1, "SCROLL_BACK"),
        GestureInfo("right_and_left", "Swipe right then left", "التمرير لليسار ثم لليمين", 1, "SCROLL_FORWARD"),
        GestureInfo("up_and_left", "Swipe up then left", "التمرير للأعلى ثم لليمين", 2, "HOME"),
        GestureInfo("up_and_right", "Swipe up then right", "التمرير للأعلى ثم لليسار", 2, "TALKBACK_BREAKOUT"),
        GestureInfo("down_and_left", "Swipe down then left", "التمرير للأسفل ثم لليمين", 2, "BACK"),
        GestureInfo("down_and_right", "Swipe down then right", "التمرير للأسفل ثم لليسار", 2, "TALKBACK_BREAKOUT"),
        GestureInfo("left_and_up", "Swipe left then up", "التمرير لليمين ثم للأعلى", 2, "OVERVIEW"),
        GestureInfo("left_and_down", "Swipe left then down", "التمرير لليمين ثم للأسفل", 2, "SCREEN SEARCH"),
        GestureInfo("right_and_up", "Swipe right then up", "التمرير لليسار ثم للأعلى", 2, "VOICE_COMMANDS"),
        GestureInfo("right_and_down", "Swipe right then down", "التمرير لليسار ثم للأسفل", 2, "NOTIFICATIONS"),
        GestureInfo("2finger_1tap", "2-finger single tap", "النقر بإصبعين", 3, "PAUSE_FEEDBACK"),
        GestureInfo("2finger_2tap", "2-finger double tap", "النقر مرتين بإصبعين", 3, "MEDIA_CONTROL_OR_VOICE_INPUT"),
        GestureInfo("2finger_2tap_hold", "2-finger double tap and hold", "استخدام إصبعين والنقر مرّتين مع الاستمرار", 3, "START_SELECTION_MODE"),
        GestureInfo("2finger_3tap", "2-finger triple tap", "النقر ثلاث مرات بإصبعين", 3, "READ_FROM_CURRENT"),
        GestureInfo("2finger_3tap_hold", "2-finger triple tap and hold", "النقر ثلاث مرات بإصبعين مع تثبيتهما", 3, "TOGGLE_VOICE_FEEDBACK"),
        GestureInfo("2finger_swipe_up", "2-finger swipe up", "التمرير سريعًا للأعلى بإصبعين", 3, "SCROLL_UP"),
        GestureInfo("2finger_swipe_down", "2-finger swipe down", "التمرير سريعًا للأسفل بإصبعين", 3, "SCROLL_DOWN"),
        GestureInfo("2finger_swipe_left", "2-finger swipe left", "التمرير سريعًا لليمين بإصبعين", 3, "SCROLL_LEFT"),
        GestureInfo("2finger_swipe_right", "2-finger swipe right", "التمرير سريعًا لليسار بإصبعين", 3, "SCROLL_RIGHT"),
        GestureInfo("3finger_1tap", "3-finger single tap", "النقر باستخدام 3 أصابع", 4, "TALKBACK_BREAKOUT"),
        GestureInfo("3finger_1tap_hold", "3-finger single tap and hold", "النقر مرتين مع الاستمرار باستخدام 3 أصابع", 4, "SCREEN SEARCH"),
        GestureInfo("3finger_2tap", "3-finger double tap", "النقر مرتين باستخدام 3 أصابع", 4, "COPY"),
        GestureInfo("3finger_2tap_hold", "3-finger double tap and hold", "النقر مرتين بثلاث أصابع مع تثبيتها", 4, "CUT"),
        GestureInfo("3finger_3tap", "3-finger triple tap", "النقر ثلاث مرات باستخدام 3 أصابع", 4, "PASTE"),
        GestureInfo("3finger_3tap_hold", "3-finger triple tap and hold", "النقر ثلاث مرات مع الاستمرار باستخدام 3 أصابع", 4, "UNASSIGNED"),
        GestureInfo("3finger_swipe_up", "3-finger swipe up", "التمرير سريعًا للأعلى باستخدام 3 أصابع", 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("3finger_swipe_down", "3-finger swipe down", "التمرير سريعًا للأسفل باستخدام 3 أصابع", 4, "SELECT_NEXT_SETTING"),
        GestureInfo("3finger_swipe_left", "3-finger swipe left", "التمرير سريعًا لليمين باستخدام 3 أصابع", 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("3finger_swipe_right", "3-finger swipe right", "التمرير سريعًا لليسار باستخدام 3 أصابع", 4, "SELECT_NEXT_SETTING"),
        GestureInfo("4finger_1tap", "4-finger single tap", "النقر باستخدام 4 أصابع", 5, "PRACTICE_GESTURES"),
        GestureInfo("4finger_2tap", "4-finger double tap", "النقر مرتين باستخدام 4 أصابع", 5, "TUTORIAL"),
        GestureInfo("4finger_2tap_hold", "4-finger double tap and hold", "النقر مرتين باستخدام 4 أصابع مع تثبيتها", 5, "ENABLE_PASS_THROUGH"),
        GestureInfo("4finger_3tap", "4-finger triple tap", "النقر ثلاث مرات باستخدام 4 أصابع", 5, "UNASSIGNED"),
        GestureInfo("4finger_swipe_up", "4-finger swipe up", "التمرير سريعًا للأعلى باستخدام 4 أصابع", 5, "PREVIOUS_WINDOW"),
        GestureInfo("4finger_swipe_down", "4-finger swipe down", "التمرير سريعًا للأسفل باستخدام 4 أصابع", 5, "NEXT_WINDOW"),
        GestureInfo("4finger_swipe_left", "4-finger swipe left", "التمرير سريعًا لليمين باستخدام 4 أصابع", 5, "PREV_CONTAINER"),
        GestureInfo("4finger_swipe_right", "4-finger swipe right", "التمرير سريعًا لليسار باستخدام 4 أصابع", 5, "NEXT_CONTAINER"),
        GestureInfo("fingerprint_up", "Swipe up on fingerprint sensor", "التمرير للأعلى على مستشعر بصمات الإصبع", 6, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("fingerprint_down", "Swipe down on fingerprint sensor", "التمرير للأسفل على مستشعر بصمات الإصبع", 6, "SELECT_NEXT_SETTING"),
        GestureInfo("fingerprint_left", "Swipe left on fingerprint sensor", "التمرير لليمين على مستشعر بصمات الإصبع", 6, "UNASSIGNED"),
        GestureInfo("fingerprint_right", "Swipe right on fingerprint sensor", "التمرير لليسار على مستشعر بصمات الإصبع", 6, "UNASSIGNED"),
    )

    val gestureById: Map<String, GestureInfo> = gestures.associateBy { it.id }

    fun gestureTitle(id: String, context: Context? = null): String {
        val info = gestureById[id] ?: return id
        return if (context != null) info.title(context) else info.titleEn
    }

    const val UNASSIGNED = "UNASSIGNED_ACTION"
}

/**
 * Which gestures can fire on this device.
 */
internal object GestureSupport {

    private const val FINGERPRINT_GROUP = 6

    fun gestureReason(gesture: GestureInfo, sdk: Int, context: Context? = null): String? {
        if (gesture.group == FINGERPRINT_GROUP) {
            return if (context != null) {
                LocaleHelper.localizedContext(context).getString(R.string.gesture_fingerprint_unavailable)
            } else {
                "Works only on a fingerprint sensor, which is unreliable"
            }
        }
        return null
    }
}
