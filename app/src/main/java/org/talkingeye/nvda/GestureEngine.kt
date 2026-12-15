package org.talkingeye.nvda

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.MotionEvent

/**
 * Turns a gesture into the action the user assigned to it.
 *
 * Two sources feed it, and that is a platform limit rather than a choice:
 *  - AccessibilityService.onGesture, available on every Android version, reports a fixed set of
 *    gestures: one, two, three and four finger swipes, single and double taps, double tap and
 *    hold, and the multi-finger tap families. It never reports a back-and-forth swipe.
 *  - AccessibilityService.onMotionEvent, available from Android 14 (API 34), gives the raw touch
 *    stream, so the two-direction swipes TalkBack offers can be recognised here.
 *
 * TalkBack itself recognises everything from raw events, but the code that feeds it raw events is
 * not in its open source repository, so this file is our own equivalent, with TalkBack's gesture
 * names and defaults.
 */
internal class GestureEngine(
    private val service: AccessibilityService,
    private val perform: (commandId: String) -> Boolean,
) {

    /** Raw touch tracking: the two-direction swipes and the three-finger tap. */
    private val path = ArrayList<FloatArray>()
    private var tracking = false
    private var maxPointers = 0
    private var downAt = 0L
    private var travel = 0f
    private val lastFired = HashMap<String, Long>()

    fun onSystemGesture(gestureId: Int): Boolean {
        val name = gestureNameForSystemId(gestureId) ?: return false
        return fire(name)
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                path.clear()
                tracking = true
                maxPointers = 1
                downAt = event.eventTime
                travel = 0f
                path.add(floatArrayOf(event.x, event.y))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = maxOf(maxPointers, event.pointerCount)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                path.add(floatArrayOf(event.x, event.y))
                if (path.size > 1) {
                    val previous = path[path.size - 2]
                    travel += Math.hypot(
                        (event.x - previous[0]).toDouble(),
                        (event.y - previous[1]).toDouble(),
                    ).toFloat()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return false
                tracking = false
                path.add(floatArrayOf(event.x, event.y))
                val duration = event.eventTime - downAt
                // A three-finger tap: the platform usually reports this itself, but an OEM build
                // that does not would leave the gesture dead, so we recognise it from the raw path
                // too. The debounce keeps the two paths from firing it twice.
                if (maxPointers == 3 && duration <= TAP_MS && travel <= TAP_SLOP_PX) {
                    DiagnosticLog.detailed("raw touch 3finger tap dur=$duration travel=${travel.toInt()}")
                    return fire("3finger_1tap")
                }
                if (maxPointers != 1) {
                    DiagnosticLog.detailed("raw touch ignored maxPointers=$maxPointers dur=$duration")
                    return false
                }
                val name = twoDirectionGesture(duration) ?: run {
                    DiagnosticLog.detailed("raw touch no 2dir match dur=$duration travel=${travel.toInt()}")
                    return false
                }
                DiagnosticLog.detailed("raw touch matched $name dur=$duration")
                return fire(name)
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                maxPointers = 0
            }
        }
        return false
    }

    private fun fire(gestureId: String): Boolean {
        val commandId = GesturePrefs.commandFor(service, gestureId)
        if (commandId == GestureCatalog.UNASSIGNED) {
            // Unassigned multi-finger gestures and native double-tap/hold belong to the system/
            // TouchExplorer, not to us. Skip debounce tracking so repeated OS passthroughs never
            // get swallowed on subsequent taps. Single-finger stray swipes are still consumed so
            // they do not trigger the system back gesture.
            val passToSystem = gestureId.startsWith("2finger") ||
                gestureId.startsWith("3finger") ||
                gestureId.startsWith("4finger") ||
                gestureId == "double_tap" ||
                gestureId == "double_tap_hold"
            DiagnosticLog.add(
                "gesture " + GestureCatalog.gestureTitle(gestureId, service) + ": unassigned, passed to system=" + passToSystem,
            )
            return !passToSystem
        }
        // One gesture, one action: the platform id and our own recogniser must not both fire.
        val now = System.currentTimeMillis()
        val previous = lastFired[gestureId] ?: 0L
        if (now - previous < DEBOUNCE_MS) return true
        lastFired[gestureId] = now
        val done = perform(commandId)
        DiagnosticLog.add(
            "gesture " + GestureCatalog.gestureTitle(gestureId, service) + " -> " + commandId + " done=" + done,
        )
        return done
    }

    /**
     * A single stroke that goes one way and then the other, which is the gesture family TalkBack
     * calls back-and-forth. Directions are physical; TalkBack's ids are mirrored for right-to-left
     * languages, so "swipe right then left" is the id left_and_right, exactly as its own screen
     * shows it.
     */
    private fun twoDirectionGesture(durationMs: Long): String? {
        if (durationMs > MAX_TWO_DIR_MS || path.size < 4) return null
        val runs = ArrayList<String>()
        var runPixels = 0f
        var last = ""
        for (index in 1 until path.size) {
            val dx = path[index][0] - path[index - 1][0]
            val dy = path[index][1] - path[index - 1][1]
            if (Math.abs(dx) < STEP_PIXELS && Math.abs(dy) < STEP_PIXELS) continue
            val direction = if (Math.abs(dx) > Math.abs(dy)) {
                if (dx > 0) "left" else "right"
            } else {
                if (dy > 0) "down" else "up"
            }
            if (direction == last) {
                runPixels += Math.abs(if (direction == "up" || direction == "down") dy else dx)
            } else {
                if (last.isNotEmpty() && runPixels >= RUN_PIXELS) runs.add(last)
                last = direction
                runPixels = Math.abs(if (direction == "up" || direction == "down") dy else dx)
            }
        }
        if (last.isNotEmpty() && runPixels >= RUN_PIXELS) runs.add(last)
        if (runs.size != 2 || runs[0] == runs[1]) return null
        val candidate = runs[0] + "_and_" + runs[1]
        return if (GestureCatalog.gestureById.containsKey(candidate)) candidate else null
    }

    companion object {
        private const val STEP_PIXELS = 6f
        private const val RUN_PIXELS = 60f
        private const val TAP_MS = 300L
        private const val TAP_SLOP_PX = 40f
        private const val MAX_TWO_DIR_MS = 1200L
        private const val DEBOUNCE_MS = 400L

        /**
         * Android's own gesture ids mapped to TalkBack's gesture names. Physical left/right match
         * GestureCatalog's mirrored RTL labels ("left" = swipe physically right, etc.).
         */
        fun gestureNameForSystemId(systemId: Int): String? = when (systemId) {
            AccessibilityService.GESTURE_SWIPE_UP -> "up"
            AccessibilityService.GESTURE_SWIPE_DOWN -> "down"
            AccessibilityService.GESTURE_SWIPE_RIGHT -> "left"
            AccessibilityService.GESTURE_SWIPE_LEFT -> "right"
            AccessibilityService.GESTURE_SWIPE_UP_AND_DOWN -> "up_and_down"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_UP -> "down_and_up"
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_LEFT -> "left_and_right"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_RIGHT -> "right_and_left"
            AccessibilityService.GESTURE_SWIPE_UP_AND_RIGHT -> "up_and_left"
            AccessibilityService.GESTURE_SWIPE_UP_AND_LEFT -> "up_and_right"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_RIGHT -> "down_and_left"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_LEFT -> "down_and_right"
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_UP -> "left_and_up"
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_DOWN -> "left_and_down"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_UP -> "right_and_up"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_DOWN -> "right_and_down"
            AccessibilityService.GESTURE_DOUBLE_TAP -> "double_tap"
            AccessibilityService.GESTURE_DOUBLE_TAP_AND_HOLD -> "double_tap_hold"
            AccessibilityService.GESTURE_2_FINGER_SINGLE_TAP -> "2finger_1tap"
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP -> "2finger_2tap"
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP_AND_HOLD -> "2finger_2tap_hold"
            AccessibilityService.GESTURE_2_FINGER_TRIPLE_TAP -> "2finger_3tap"
            AccessibilityService.GESTURE_2_FINGER_TRIPLE_TAP_AND_HOLD -> "2finger_3tap_hold"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_UP -> "2finger_swipe_up"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_DOWN -> "2finger_swipe_down"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_RIGHT -> "2finger_swipe_left"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_LEFT -> "2finger_swipe_right"
            AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP -> "3finger_1tap"
            AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP_AND_HOLD -> "3finger_1tap_hold"
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP -> "3finger_2tap"
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP_AND_HOLD -> "3finger_2tap_hold"
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP -> "3finger_3tap"
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP_AND_HOLD -> "3finger_3tap_hold"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_UP -> "3finger_swipe_up"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_DOWN -> "3finger_swipe_down"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_RIGHT -> "3finger_swipe_left"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_LEFT -> "3finger_swipe_right"
            AccessibilityService.GESTURE_4_FINGER_SINGLE_TAP -> "4finger_1tap"
            AccessibilityService.GESTURE_4_FINGER_DOUBLE_TAP -> "4finger_2tap"
            AccessibilityService.GESTURE_4_FINGER_DOUBLE_TAP_AND_HOLD -> "4finger_2tap_hold"
            AccessibilityService.GESTURE_4_FINGER_TRIPLE_TAP -> "4finger_3tap"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_UP -> "4finger_swipe_up"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_DOWN -> "4finger_swipe_down"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_RIGHT -> "4finger_swipe_left"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_LEFT -> "4finger_swipe_right"
            else -> null
        }
    }
}
