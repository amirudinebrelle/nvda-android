package org.talkingeye.nvda

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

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
    private var rawFiredGesture: String? = null
    private var systemFiredInStroke: String? = null

    fun onSystemGesture(gestureId: Int): Boolean {
        val rtl = isLayoutRtl()
        val name = gestureNameForSystemId(gestureId, rtl) ?: run {
            DiagnosticLog.info("system gesture unrecognized id=$gestureId rtl=$rtl")
            return false
        }
        if (rawFiredGesture == name) {
            rawFiredGesture = null
            DiagnosticLog.detailed("gesture duplicate suppressed (raw->system) $name")
            return true
        }
        rawFiredGesture = null
        if (tracking) {
            systemFiredInStroke = name
        }
        return fire(name)
    }

    private fun fireFromRawTouch(gestureId: String): Boolean {
        if (systemFiredInStroke == gestureId) {
            systemFiredInStroke = null
            DiagnosticLog.detailed("gesture duplicate suppressed (system->raw) $gestureId")
            return true
        }
        systemFiredInStroke = null
        val handled = fire(gestureId)
        if (GesturePrefs.commandFor(service, gestureId) != GestureCatalog.UNASSIGNED) {
            rawFiredGesture = gestureId
        }
        return handled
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
                rawFiredGesture = null
                systemFiredInStroke = null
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
                    return fireFromRawTouch("3finger_1tap")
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
                return fireFromRawTouch(name)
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
        val done = perform(commandId)
        DiagnosticLog.add(
            "gesture " + GestureCatalog.gestureTitle(gestureId, service) + " -> " + commandId + " done=" + done,
        )
        return done
    }

    private fun isLayoutRtl(): Boolean = when (GesturePrefs.swipeDirectionMode(service)) {
        GesturePrefs.SWIPE_DIR_LTR -> false
        GesturePrefs.SWIPE_DIR_RTL -> true
        else -> service.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    }

    /**
     * Recognise two-direction (back-and-forth and ~90 degree corner) swipes from the raw stroke.
     * Coordinates are evaluated in physical screen direction and only straight horizontal
     * back-and-forth gestures are mirrored when the device layout is RTL, matching TalkBack.
     */
    private fun twoDirectionGesture(durationMs: Long): String? {
        if (durationMs > MAX_TWO_DIR_MS || path.size < 4) return null
        val density = service.resources.displayMetrics.density.coerceAtLeast(1f)
        val stepPx = STEP_DP * density
        val minLegPx = MIN_LEG_DP * density

        val runs = ArrayList<String>(3)
        var runPixels = 0f
        var last = ""
        var anchorX = path[0][0]
        var anchorY = path[0][1]
        var legStartX = anchorX
        var legStartY = anchorY

        for (index in 1 until path.size) {
            val x = path[index][0]
            val y = path[index][1]
            val dx = x - anchorX
            val dy = y - anchorY
            val stepDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (stepDist < stepPx) continue
            anchorX = x
            anchorY = y

            val direction = if (abs(dx) > abs(dy)) {
                if (dx > 0f) "right" else "left"
            } else {
                if (dy > 0f) "down" else "up"
            }

            if (direction == last) {
                runPixels = hypot((x - legStartX).toDouble(), (y - legStartY).toDouble()).toFloat()
            } else {
                // Only commit the previous leg once it covers real physical distance; ignore short
                // diagonal jitter around a corner before switching direction cleanly.
                if (last.isNotEmpty() && runPixels >= minLegPx) {
                    if (runs.lastOrNull() != last) runs.add(last)
                    last = direction
                    legStartX = x
                    legStartY = y
                    runPixels = stepDist
                } else if (last.isEmpty()) {
                    last = direction
                    legStartX = x
                    legStartY = y
                    runPixels = stepDist
                } else if (stepDist >= minLegPx * CORNER_OVERRIDE_FACTOR) {
                    last = direction
                    legStartX = x
                    legStartY = y
                    runPixels = stepDist
                }
            }
        }
        if (last.isNotEmpty() && runPixels >= minLegPx && runs.lastOrNull() != last) {
            runs.add(last)
        }
        if (runs.size != 2 || runs[0] == runs[1]) {
            DiagnosticLog.detailed(
                "raw touch 2dir rejected runs=${runs.joinToString(",")} dur=$durationMs pts=${path.size} rtl=${isLayoutRtl()}",
            )
            return null
        }

        val candidate = normalizeTwoDir(runs[0], runs[1], isLayoutRtl())
        return if (GestureCatalog.gestureById.containsKey(candidate)) candidate else null
    }

    companion object {
        private const val STEP_DP = 4f
        private const val MIN_LEG_DP = 20f
        private const val CORNER_OVERRIDE_FACTOR = 0.6f
        private const val TAP_MS = 300L
        private const val TAP_SLOP_PX = 40f
        private const val MAX_TWO_DIR_MS = 2000L

        private fun horizontalDir(physicalRight: Boolean, mirrorForRtl: Boolean, isRtl: Boolean): String {
            val useRight = if (mirrorForRtl && isRtl) !physicalRight else physicalRight
            return if (useRight) "right" else "left"
        }

        private fun normalizeTwoDir(first: String, second: String, isRtl: Boolean): String {
            val straightHorizontal = (first == "left" && second == "right") ||
                (first == "right" && second == "left")
            if (!straightHorizontal || !isRtl) return first + "_and_" + second
            return second + "_and_" + first
        }

        /**
         * Map Android AccessibilityService gesture constants to catalog IDs in physical screen
         * orientation. Only horizontal 1-finger and straight back-and-forth swipes mirror under
         * RTL layouts, matching TalkBack's GestureShortcutMapping behaviour.
         */
        fun gestureNameForSystemId(systemId: Int, isRtl: Boolean = false): String? = when (systemId) {
            AccessibilityService.GESTURE_SWIPE_UP -> "up"
            AccessibilityService.GESTURE_SWIPE_DOWN -> "down"
            AccessibilityService.GESTURE_SWIPE_LEFT -> horizontalDir(false, mirrorForRtl = true, isRtl = isRtl)
            AccessibilityService.GESTURE_SWIPE_RIGHT -> horizontalDir(true, mirrorForRtl = true, isRtl = isRtl)
            AccessibilityService.GESTURE_SWIPE_UP_AND_DOWN -> "up_and_down"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_UP -> "down_and_up"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_RIGHT ->
                normalizeTwoDir("left", "right", isRtl)
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_LEFT ->
                normalizeTwoDir("right", "left", isRtl)
            AccessibilityService.GESTURE_SWIPE_UP_AND_LEFT -> "up_and_left"
            AccessibilityService.GESTURE_SWIPE_UP_AND_RIGHT -> "up_and_right"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_LEFT -> "down_and_left"
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_RIGHT -> "down_and_right"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_UP -> "left_and_up"
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_DOWN -> "left_and_down"
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_UP -> "right_and_up"
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_DOWN -> "right_and_down"
            AccessibilityService.GESTURE_DOUBLE_TAP -> "double_tap"
            AccessibilityService.GESTURE_DOUBLE_TAP_AND_HOLD -> "double_tap_hold"
            AccessibilityService.GESTURE_2_FINGER_SINGLE_TAP -> "2finger_1tap"
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP -> "2finger_2tap"
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP_AND_HOLD -> "2finger_2tap_hold"
            AccessibilityService.GESTURE_2_FINGER_TRIPLE_TAP -> "2finger_3tap"
            AccessibilityService.GESTURE_2_FINGER_TRIPLE_TAP_AND_HOLD -> "2finger_3tap_hold"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_UP -> "2finger_swipe_up"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_DOWN -> "2finger_swipe_down"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_LEFT -> "2finger_swipe_left"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_RIGHT -> "2finger_swipe_right"
            AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP -> "3finger_1tap"
            AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP_AND_HOLD -> "3finger_1tap_hold"
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP -> "3finger_2tap"
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP_AND_HOLD -> "3finger_2tap_hold"
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP -> "3finger_3tap"
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP_AND_HOLD -> "3finger_3tap_hold"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_UP -> "3finger_swipe_up"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_DOWN -> "3finger_swipe_down"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_LEFT -> "3finger_swipe_left"
            AccessibilityService.GESTURE_3_FINGER_SWIPE_RIGHT -> "3finger_swipe_right"
            AccessibilityService.GESTURE_4_FINGER_SINGLE_TAP -> "4finger_1tap"
            AccessibilityService.GESTURE_4_FINGER_DOUBLE_TAP -> "4finger_2tap"
            AccessibilityService.GESTURE_4_FINGER_DOUBLE_TAP_AND_HOLD -> "4finger_2tap_hold"
            AccessibilityService.GESTURE_4_FINGER_TRIPLE_TAP -> "4finger_3tap"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_UP -> "4finger_swipe_up"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_DOWN -> "4finger_swipe_down"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_LEFT -> "4finger_swipe_left"
            AccessibilityService.GESTURE_4_FINGER_SWIPE_RIGHT -> "4finger_swipe_right"
            else -> null
        }
    }
}
