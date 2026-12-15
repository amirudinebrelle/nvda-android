package org.talkingeye.nvda

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.Region
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chaquo.python.Python
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android half of the reader. Everything Android-specific here comes from Talking Eye:
 * the touch-exploration model, the event queue, typing echo and swipe navigation.
 * NVDA itself stays responsible for turning text into speech.
 */
class ReaderService : AccessibilityService() {

    private var speech: SpeechController? = null
    private var eventQueue: EventQueue? = null

    private val typingTracker = TypingTracker()

    private var navThread: HandlerThread? = null
    private var navHandler: Handler? = null

    private var gestures: GestureEngine? = null
    private var ring: SettingsRing? = null

    @Volatile
    private var voiceFeedback = true
    private var sayAllThread: Thread? = null
    private var lastSelectionText = ""
    private var lastTypedChar = '\u0000'
    private var lastTypedAt = 0L

    @Volatile
    private var lastSpoken: String = ""

    @Volatile
    private var lastText: String? = null

    @Volatile
    private var lastAt = 0L

    @Volatile
    private var lastHoveredNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastHoveredAt = 0L

    @Volatile
    private var lastGranularityStepAt = 0L

    @Volatile
    private var lastCursorFocusNode: AccessibilityNodeInfo? = null

    @Volatile
    private var passthroughArmed = false

    @Volatile
    private var passthroughStarted = false

    private val passthroughTimeoutRunnable = Runnable { clearPassthrough() }

    private val eventCounts = HashMap<String, Int>()

    override fun onServiceConnected() {
        super.onServiceConnected()

        // First thing: this run's log file, and the previous run kept beside it. Nothing is lost
        // when the app is closed without saving a report.
        DiagnosticLog.attach(this)
        GesturePrefs.attach(this)

        val controller = SpeechController(this)
        speech = controller
        SpeechBridge.attach(controller)
        // attach() is what creates the speech engine. The callback is empty on purpose: the reader
        // must not announce that it started, but it still has to start the engine.
        controller.attach { }

        eventQueue?.shutdown()
        eventQueue = EventQueue(consumer = ::handleEvent)

        startNavigationThread()
        requestInteractiveWindows()
        logEnabledServices()

        ring = SettingsRing(
            context = this,
            speak = { text -> say(text) },
            reading = object : ReadingCallbacks {
                override fun canAdjustFocus(): Boolean = this@ReaderService.canAdjustFocus()
                override fun adjustFocus(increase: Boolean) = this@ReaderService.adjustFocus(increase)
                override fun moveObject(forward: Boolean) = this@ReaderService.moveFocus(forward)
                override fun moveGranularity(unit: String, forward: Boolean) =
                    this@ReaderService.moveGranularity(unit, forward)
                override fun moveHeading(forward: Boolean) = this@ReaderService.moveHeading(forward)
                override fun moveControl(forward: Boolean) = this@ReaderService.moveControl(forward)
                override fun moveContainer(forward: Boolean) = this@ReaderService.moveContainer(forward)
                override fun cycleWindow(forward: Boolean) = this@ReaderService.cycleWindow(forward)
            },
        )
        ReaderBridge.attach(this)
        gestures = GestureEngine(this) { commandId -> runNvdaCommand(commandId) }

        // Boot NVDA and copy espeak-ng-data on the background navigation thread so
        // onServiceConnected returns immediately without risking an ANR on first run.
        navHandler?.post {
            try {
                Python.getInstance().getModule("reader").callAttr("start")
            } catch (t: Throwable) {
                Log.e(TAG, "python start failed", t)
            }
        }
    }

    private fun startNavigationThread() {
        val thread = HandlerThread(NAV_THREAD_NAME, Process.THREAD_PRIORITY_URGENT_DISPLAY)
        thread.start()
        navThread = thread
        navHandler = Handler(thread.looper)
    }

    private fun stopNavigationThread() {
        navHandler?.removeCallbacksAndMessages(null)
        navThread?.quitSafely()
        navThread = null
        navHandler = null
    }

    /** The windows the user can see, plus raw touch stream on Android 14+ for two-direction swipes. */
    private fun requestInteractiveWindows() {
        val info = serviceInfo ?: return
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_SEND_MOTION_EVENTS
            info.motionEventSources = InputDevice.SOURCE_TOUCHSCREEN
        }
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return

        val type = e.eventType
        val name = eventName(type)
        val count = (eventCounts[name] ?: 0) + 1
        eventCounts[name] = count
        val ageMs = (SystemClock.uptimeMillis() - e.eventTime).coerceAtLeast(0L)

        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            DiagnosticLog.detailed(
                "a11yEvent type=$name pkg=${e.packageName ?: "?"} win=${e.windowId} age=${ageMs}ms",
            )
            announceTyping(e)
            return
        }

        if (DiagnosticLog.isDetailedEnabled()) {
            DiagnosticLog.detailed(
                "a11yEvent type=$name pkg=${e.packageName ?: "?"} win=${e.windowId} cls=${e.className ?: "?"} age=${ageMs}ms",
            )
        }

        if (type !in HANDLED_TYPES) {
            // Every event type is counted, so a report shows what the service really receives.
            if (count <= 3) {
                Log.i(TAG, "other event $name pkg=${e.packageName ?: "?"}")
            }
            return
        }

        eventQueue?.offer(e)
    }

    private fun handleEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> onHover(event)
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> onViewFocused(event)
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> onFocusLanded(event)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindow(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> onSelectionChanged(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY -> onTextTraversed(event)
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                if (passthroughArmed) passthroughStarted = true
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> {
                if (passthroughArmed && passthroughStarted) clearPassthrough()
            }
        }
    }

    /**
     * A finger landed on something. Find the element that can actually be focused, put focus on
     * it and stay quiet: the focus event speaks. If the element is focused already, suppress
     * rapid chatter while sliding within the same node, or speak when re-touched deliberately.
     */
    private fun onHover(event: AccessibilityEvent) {
        val source = sourceOf(event) ?: return

        if (!GesturePrefs.readStatusBar(this) && isStatusBarItem(source)) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> status bar, silent")
            return
        }

        val target = findFocusTarget(source)

        if (target == null) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> none")
            DiagnosticLog.detailed("hoverEnter dropped: " + nodeDiag(source))
            return
        }

        val label = describeNode(target)
        val now = SystemClock.uptimeMillis()

        if (target.isAccessibilityFocused) {
            val sameNode = target == lastHoveredNode
            if (sameNode && now - lastHoveredAt < HOVER_REANNOUNCE_MS) {
                return
            }
            lastHoveredNode = target
            lastHoveredAt = now
            Log.i(TAG, "event hoverEnter [" + classNameOf(target) + "] -> " + label + " (already focused)")
            DiagnosticLog.detailed("hoverEnter refocus target=" + nodeDiag(target))
            speak(label)
            return
        }

        lastHoveredNode = target
        lastHoveredAt = now

        val focused = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            Log.w(TAG, "accessibility focus failed", t)
            false
        }

        Log.i(TAG, "event hoverEnter [" + classNameOf(target) + "] -> " + label + " focus=" + focused)
        DiagnosticLog.detailed("hoverEnter target=" + nodeDiag(target) + " focus=" + focused)

        if (!focused) {
            speak(label)
        }
    }

    /** Input/keyboard focus changed (Tab, D-pad, directional navigation). */
    private fun onViewFocused(event: AccessibilityEvent) {
        val source = sourceOf(event) ?: return
        if (isStatusBarItem(source)) return
        val target = findFocusTarget(source) ?: return
        if (target.isAccessibilityFocused) return
        val label = describeNode(target)
        if (label.isBlank()) return
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        Log.i(TAG, "event focused [" + classNameOf(target) + "] -> " + label + " focus=" + moved)
        if (!moved) {
            speak(label)
        }
    }

    private fun onTextTraversed(event: AccessibilityEvent) {
        val text = event.text.firstOrNull()?.toString()
            ?: sourceOf(event)?.let { nodeText(it) }
            ?: return
        val from = event.fromIndex.coerceIn(0, text.length)
        val to = event.toIndex.coerceIn(0, text.length)
        val start = minOf(from, to)
        val end = maxOf(from, to)
        val segment = if (end > start) text.substring(start, end) else text
        if (segment.isNotBlank()) {
            lastGranularityStepAt = System.currentTimeMillis()
            Log.i(TAG, "granularity native [" + event.movementGranularity + "] -> " + limit(segment))
            say(limit(segment))
        }
    }

    private fun onFocusLanded(event: AccessibilityEvent) {
        val node = sourceOf(event) ?: return

        if (isStatusBarItem(node)) {
            Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> status bar, silent")
            return
        }

        val label = describeNode(node)
        Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> " + label)
        DiagnosticLog.detailed("a11yFocus " + nodeDiag(node))
        speak(label)
    }

    private fun isDeviceLocked(): Boolean = try {
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
    } catch (_: Throwable) {
        false
    }

    private fun onWindow(event: AccessibilityEvent) {
        val node = sourceOf(event)
        val pkg = event.packageName?.toString()
        if (isDeviceLocked() && (pkg == "com.android.systemui" || pkg == null)) {
            val lockText = str(R.string.reader_screen_locked)
            DiagnosticLog.info("window lock-screen masked pkg=${pkg ?: "?"} win=${event.windowId}")
            speak(lockText)
            return
        }
        val title = firstNonBlank(
            node?.paneTitle?.toString(),
            node?.contentDescription?.toString(),
            event.text.joinToString(" ").trim()
        )

        val dialog = node != null && looksLikeDialog(node, 0)
        val body = if (dialog) dialogBody(node, title) else null

        val text = firstNonBlank(body, title) ?: run {
            DiagnosticLog.detailed(
                "windowStateChanged empty pkg=${pkg ?: "?"} win=${event.windowId} hasRoot=${node != null}",
            )
            return
        }
        Log.i(TAG, "event windowStateChanged [" + (node?.let { classNameOf(it) } ?: "none") + "] -> " + text)
        DiagnosticLog.info(
            "window pkg=${pkg ?: "?"} win=${event.windowId} dialog=$dialog cls=${node?.let { classNameOf(it) } ?: "none"}",
        )
        speak(text)
    }

    /**
     * Every gesture goes through the assignment the user made, the way TalkBack does it.
     * The defaults are TalkBack's own defaults, so out of the box a swipe right is previous and a
     * swipe left is next, as before.
     */
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onGesture(gestureId: Int): Boolean {
        DiagnosticLog.detailed("system gesture id=$gestureId")
        if (gestureId < 0) return false
        Log.i(TAG, "gesture id=" + gestureId)
        val handled = gestures?.onSystemGesture(gestureId) ?: false
        if (!handled) {
            Log.i(TAG, "gesture id=" + gestureId + " passed to system")
            DiagnosticLog.info("system gesture id=" + gestureId + " passed to system")
        }
        return handled
    }

    /**
     * Raw touches, used for the two-direction swipes. Android only delivers these from 14 (API 34);
     * on older versions the gestures Android itself recognises still arrive through onGesture.
     */
    override fun onMotionEvent(event: MotionEvent) {
        if (DiagnosticLog.isDetailedEnabled()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> DiagnosticLog.detailed(
                    "motion action=${MotionEvent.actionToString(event.actionMasked)} ptrs=${event.pointerCount} age=${(SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0L)}ms",
                )
            }
        }
        if (passthroughArmed) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> passthroughStarted = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (passthroughStarted) {
                    navHandler?.postDelayed({ clearPassthrough() }, PASSTHROUGH_RELEASE_DELAY_MS)
                }
            }
            return
        }
        gestures?.onTouchEvent(event)
    }

    /**
     * Hand a gesture's command to NVDA. Python owns which command a gesture means and how it is
     * named; the Android work comes back through ReaderBridge.run.
     */
    private fun runNvdaCommand(commandId: String): Boolean {
        val started = SystemClock.elapsedRealtime()
        return try {
            val result = Python.getInstance().getModule("reader")
                .callAttr("run_command", commandId)
                .toString()
            DiagnosticLog.detailed("py run_command($commandId) -> $result in ${SystemClock.elapsedRealtime() - started}ms")
            result == "ok"
        } catch (t: Throwable) {
            Log.e(TAG, "run_command failed: " + commandId, t)
            false
        }
    }

    /** Called by ReaderBridge from Python, on the gesture thread. */
    fun runCommand(actionId: String): Boolean = performGestureAction(actionId)

    /**
     * Run the action a gesture is assigned to. Everything happens on the navigation thread, because
     * a gesture callback must return quickly or Android drops the next touch.
     */
    /** True when something under the focus or in the active window can scroll for [actionId]. */
    private fun canScrollNow(actionId: String): Boolean {
        val started = SystemClock.elapsedRealtime()
        val candidates = scrollCandidatesFor(actionId)
        val windows = safeWindows()
        val anchor = currentFocused(windows)
        val found = findScrollContainerFor(anchor, candidates, windows)
        DiagnosticLog.detailed("canScrollNow($actionId) -> ${found != null} in ${SystemClock.elapsedRealtime() - started}ms")
        return found != null
    }

    private fun performGestureAction(actionId: String): Boolean {
        val handler = navHandler ?: return false
        // A scroll command with nothing to scroll must not eat the gesture: the system's own
        // two-finger swipe is how the notification shade opens, and swallowing it made that
        // gesture dead. The check is synchronous because a gesture callback has to answer now.
        if (actionId in SCROLL_COMMANDS && !canScrollNow(actionId)) {
            DiagnosticLog.add("gesture passed to the system: nothing to scroll for " + actionId)
            return false
        }
        val postedAt = SystemClock.elapsedRealtime()
        handler.post {
            val startedAt = SystemClock.elapsedRealtime()
            val queueWaitMs = startedAt - postedAt
            try {
                runGestureAction(actionId)
            } catch (t: Throwable) {
                Log.e(TAG, "gesture action failed: " + actionId, t)
                DiagnosticLog.add("gesture action failed: $actionId ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                val workMs = SystemClock.elapsedRealtime() - startedAt
                DiagnosticLog.detailed("navAction $actionId wait=${queueWaitMs}ms work=${workMs}ms")
            }
        }
        return true
    }

    private fun runGestureAction(actionId: String) {
        when (actionId) {
            "PREVIOUS" -> moveFocus(false)
            "NEXT" -> moveFocus(true)
            "PERFORM_CLICK" -> performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
            "PERFORM_LONG_CLICK" -> performOnFocus(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            "PERFORM_DOUBLE_CLICK" -> {
                performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
                Thread.sleep(120)
                performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
            }
            "FIRST_IN_SCREEN" -> focusItem(0)
            "LAST_IN_SCREEN" -> focusItem(-1)
            "PREV_CONTAINER" -> moveContainer(false)
            "NEXT_CONTAINER" -> moveContainer(true)
            "PREVIOUS_WINDOW" -> cycleWindow(false)
            "NEXT_WINDOW" -> cycleWindow(true)
            "SCROLL_FORWARD", "SCROLL_BACK", "SCROLL_UP", "SCROLL_DOWN", "SCROLL_LEFT", "SCROLL_RIGHT" ->
                scroll(actionId)
            "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "OVERVIEW" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "NOTIFICATIONS" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "QUICK_SETTINGS" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "READ_FROM_TOP" -> startSayAll(fromStart = true)
            "SAY_ALL_FROM_CURRENT" -> startSayAll(fromStart = false)
            "READ_FROM_CURRENT" -> {
                val focused = currentFocused()
                if (focused == null) say(NO_ELEMENT) else say(describeNode(focused))
            }
            "REPEAT_LAST_PHRASE" -> if (lastSpoken.isNotEmpty()) say(lastSpoken)
            "SPELL_LAST_PHRASE" -> spellLastPhrase()
            "PAUSE_OR_RESUME_FEEDBACK" -> togglePause()
            "TOGGLE_VOICE_FEEDBACK" -> {
                voiceFeedback = !voiceFeedback
                say(if (voiceFeedback) VOICE_ON else VOICE_OFF)
            }
            "CYCLE_TOUCH_MODE" -> {
                val nextMode = if (GesturePrefs.touchMode(this) == GesturePrefs.MODE_OBJECT) {
                    GesturePrefs.MODE_TEXT
                } else {
                    GesturePrefs.MODE_OBJECT
                }
                GesturePrefs.setTouchMode(this, nextMode)
                say(
                    str(
                        if (nextMode == GesturePrefs.MODE_TEXT) R.string.nvda_touch_mode_text
                        else R.string.nvda_touch_mode_object,
                    ),
                )
            }
            "CYCLE_TOUCH_LAYOUT" -> {
                val nextLayout = if (GesturePrefs.touchLayout(this) == GesturePrefs.LAYOUT_TALKBACK) {
                    GesturePrefs.LAYOUT_NVDA
                } else {
                    GesturePrefs.LAYOUT_TALKBACK
                }
                GesturePrefs.setTouchLayout(this, nextLayout)
                say(
                    str(
                        if (nextLayout == GesturePrefs.LAYOUT_NVDA) R.string.nvda_touch_layout_nvda
                        else R.string.nvda_touch_layout_talkback,
                    ),
                )
            }
            "OPEN_NVDA_MENU" -> openNvdaMenu()
            "ENABLE_PASS_THROUGH" -> enablePassthrough()
            "SELECT_NEXT_SETTING" -> ring?.next()
            "SELECT_PREVIOUS_SETTING" -> ring?.previous()
            "SELECTED_SETTING_NEXT_ACTION" -> ring?.change(true)
            "SELECTED_SETTING_PREVIOUS_ACTION" -> ring?.change(false)
            "ANNOUNCE_CURRENT_TIME_AND_DATE" -> say(clockText())
            "ANNOUNCE_BATTERY_STATE" -> say(batteryText())
            "REPORT_FOCUS" -> {
                val focused = currentFocused()
                if (focused == null) say(NO_ELEMENT) else say(describeNode(focused))
            }
            "READ_CLIPBOARD" -> say(clipboardText() ?: str(R.string.reader_clipboard_empty))
            // The log leaves the app only when the user asks for it, and says where it went.
            "EXPORT_LOG" -> say(DiagnosticLog.exportToDownloads(this))
            "COPY_LAST_SPOKEN" -> copyLastSpoken()
            "READ_CURRENT_LINE" -> {
                val focused = currentFocused()
                val text = focused?.let { nodeText(it) }
                if (text.isNullOrBlank()) say(NO_ELEMENT) else say(limit(text))
            }
            "READ_SELECTION" -> say(selectionText() ?: str(R.string.reader_no_selection))
            "ANNOUNCE_CURRENT_TITLE" -> {
                val active = safeWindows().firstOrNull { it.isActive }?.root
                if (active == null) say(NO_ELEMENT) else say(describeNode(active))
            }
            "INCREASE_VOLUME" -> adjustVolume(true)
            "DECREASE_VOLUME" -> adjustVolume(false)
            "COPY" -> performOnFocus(AccessibilityNodeInfo.ACTION_COPY)
            "CUT" -> performOnFocus(AccessibilityNodeInfo.ACTION_CUT)
            "PASTE" -> performOnFocus(AccessibilityNodeInfo.ACTION_PASTE)
            else -> {
                DiagnosticLog.add("gesture action not available here: " + actionId)
                say(UNAVAILABLE)
            }
        }
    }

    /** NVDA's menu, opened from a gesture the same way its own command opens it. */
    private fun openNvdaMenu() {
        try {
            val intent = Intent(this, SettingsActivity::class.java)
            intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_MENU)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "open menu failed", t)
        }
    }

    private fun performOnFocus(action: Int) {
        val node = currentFocused() ?: run {
            say(NO_ELEMENT)
            return
        }
        val done = try {
            node.performAction(action)
        } catch (t: Throwable) {
            Log.w(TAG, "action " + action + " failed", t)
            false
        }
        if (!done) say(NO_ELEMENT)
    }

    private fun focusItem(index: Int) {
        val items = collectItems()
        if (items.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        val target = if (index < 0) items.last() else items[index.coerceIn(0, items.lastIndex)]
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        if (!moved) speak(describeNode(target))
    }

    /**
     * Say all, the way NVDA does it: start at the current position, read each piece, move along,
     * and stop the moment the user interrupts.
     *
     * The content is the screen's text in reading order, from the same flattened item list the
     * object navigation uses. Reading runs on its own thread so a stopping gesture can arrive
     * while it is going, and Python owns the loop (reader.say_all), so the pacing follows the
     * audio sink rather than a guess.
     */
    private fun startSayAll(fromStart: Boolean) {
        val items = collectItems()
        if (items.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        val current = currentFocused()
        val focusIndex = if (current == null) -1 else items.indexOfFirst { it == current }
        val start = when {
            fromStart -> 0
            focusIndex >= 0 -> focusIndex
            else -> 0
        }
        val pieces = ArrayList<String>()
        for (index in start until items.size) {
            val text = describeNode(items[index])
            if (text.isNotBlank()) pieces.add(text)
        }
        if (pieces.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        val running = sayAllThread
        if (running != null && running.isAlive) return
        val payload = org.json.JSONArray(pieces).toString()
        sayAllThread = Thread({
            try {
                val result = Python.getInstance().getModule("reader")
                    .callAttr("say_all", payload).toString()
                DiagnosticLog.add("say all: " + result)
            } catch (t: Throwable) {
                DiagnosticLog.add("say all failed: " + t)
            }
        }, SAY_ALL_THREAD_NAME).also { it.start() }
    }

    /** The text on screen in reading order, for the review cursor and say all. */
    fun reviewContentJson(): String {
        val items = collectItems()
        val texts = ArrayList<String>(items.size)
        for (item in items) {
            val text = describeNode(item)
            if (text.isNotBlank()) texts.add(text)
        }
        return org.json.JSONArray(texts).toString()
    }

    private fun moveContainer(forward: Boolean) {
        val current = currentFocused() ?: run {
            say(NO_ELEMENT)
            return
        }
        val next = if (forward) {
            var child = if (current.childCount > 0) current.getChild(0) else null
            var depth = 0
            while (child != null && !isActionable(child) && depth < MAX_CLIMB) {
                child = if (child.childCount > 0) child.getChild(0) else null
                depth++
            }
            child
        } else {
            var parent = current.parent
            var depth = 0
            while (parent != null && !isActionable(parent) && depth < MAX_CLIMB) {
                parent = parent.parent
                depth++
            }
            parent
        }
        if (next == null) {
            say(NO_ELEMENT)
            return
        }
        if (!next.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
            speak(describeNode(next))
        }
    }

    private fun cycleWindow(forward: Boolean) {
        val windows = safeWindows()
        if (windows.size < 2) {
            say(NO_ELEMENT)
            return
        }
        val activeIndex = windows.indexOfFirst { it.isActive }
        val nextIndex = if (activeIndex < 0) 0 else
            (activeIndex + (if (forward) 1 else -1) + windows.size) % windows.size
        val root = windows[nextIndex].root ?: return
        val items = collectItems()
        val first = items.firstOrNull { item ->
            var parent = item.parent
            var found = false
            var depth = 0
            while (parent != null && depth < MAX_CLIMB) {
                if (parent == root) {
                    found = true
                    break
                }
                parent = parent.parent
                depth++
            }
            found
        }
        if (first == null) {
            speak(describeNode(root))
            return
        }
        if (!first.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
            speak(describeNode(first))
        }
    }

    private fun scrollCandidatesFor(actionId: String): List<Int> = when (actionId) {
        "SCROLL_UP" -> buildList {
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id)
            }
        }
        "SCROLL_DOWN" -> buildList {
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id)
            }
        }
        "SCROLL_LEFT" -> buildList {
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id)
            }
        }
        "SCROLL_RIGHT" -> buildList {
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id)
            }
        }
        "SCROLL_BACK" -> listOf(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
        )
        else -> listOf(
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
        )
    }

    private fun scroll(actionId: String) {
        val candidates = scrollCandidatesFor(actionId)
        val anchor = currentFocused() ?: collectItems().firstOrNull()
        val container = findScrollContainerFor(anchor, candidates)
        if (container == null) {
            say(NO_SCROLL)
            return
        }
        var done = false
        for (action in candidates) {
            done = try {
                container.performAction(action)
            } catch (t: Throwable) {
                false
            }
            if (done) break
        }
        Log.i(TAG, "scroll " + actionId + " [" + classNameOf(container) + "] done=" + done)
        DiagnosticLog.add("scroll " + actionId + " done=" + done)
        if (!done) say(NO_SCROLL)
    }

    /**
     * Pass the user's next single touch gesture straight through TouchExplorer to the underlying app
     * (API 30+), then automatically restore touch exploration once that interaction ends.
     */
    private fun enablePassthrough() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            say(UNAVAILABLE)
            return
        }
        val metrics = resources.displayMetrics
        val fullDisplay = Region(0, 0, metrics.widthPixels, metrics.heightPixels)
        try {
            setTouchExplorationPassthroughRegion(Display.DEFAULT_DISPLAY, fullDisplay)
            setGestureDetectionPassthroughRegion(Display.DEFAULT_DISPLAY, fullDisplay)
            passthroughArmed = true
            passthroughStarted = false
            navHandler?.removeCallbacks(passthroughTimeoutRunnable)
            navHandler?.postDelayed(passthroughTimeoutRunnable, PASSTHROUGH_TIMEOUT_MS)
            Log.i(TAG, "passthrough enabled for next gesture")
            DiagnosticLog.add("passthrough enabled for next gesture")
            say(str(R.string.reader_passthrough_ready))
        } catch (t: Throwable) {
            Log.w(TAG, "enablePassthrough failed", t)
            say(UNAVAILABLE)
        }
    }

    private fun clearPassthrough() {
        if (!passthroughArmed && !passthroughStarted) return
        passthroughArmed = false
        passthroughStarted = false
        navHandler?.removeCallbacks(passthroughTimeoutRunnable)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val empty = Region()
                setTouchExplorationPassthroughRegion(Display.DEFAULT_DISPLAY, empty)
                setGestureDetectionPassthroughRegion(Display.DEFAULT_DISPLAY, empty)
            } catch (t: Throwable) {
                Log.w(TAG, "clearPassthrough failed", t)
            }
        }
        DiagnosticLog.add("passthrough cleared")
    }

    private fun findAdjustable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.rangeInfo != null) return node
        for (i in 0 until minOf(node.childCount, 4)) {
            val child = try { node.getChild(i) } catch (_: Throwable) { null } ?: continue
            if (child.rangeInfo != null) return child
        }
        var ancestor = node.parent
        var climbed = 0
        while (ancestor != null && climbed < 3) {
            if (ancestor.rangeInfo != null) return ancestor
            ancestor = ancestor.parent
            climbed++
        }
        return null
    }

    private fun canAdjustFocus(): Boolean = findAdjustable(currentFocused()) != null

    private fun adjustFocus(increase: Boolean) {
        val node = findAdjustable(currentFocused()) ?: run {
            say(NO_ELEMENT)
            return
        }
        val scrollAction = if (increase) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        var done = try {
            node.performAction(scrollAction)
        } catch (_: Throwable) {
            false
        }
        if (!done) {
            val range = node.rangeInfo
            if (range != null) {
                val span = range.max - range.min
                val step = if (span > 0f) maxOf(span * 0.05f, 1f) else 1f
                val targetValue = (range.current + if (increase) step else -step).coerceIn(range.min, range.max)
                val args = Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, targetValue)
                }
                done = try {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
                } catch (_: Throwable) {
                    false
                }
            }
        }
        if (done) {
            try {
                node.refresh()
            } catch (_: Throwable) {
            }
            val desc = describeNode(node)
            Log.i(TAG, "adjust increase=" + increase + " [" + classNameOf(node) + "] -> " + desc)
            say(desc)
        } else {
            say(UNAVAILABLE)
        }
    }

    private fun moveHeading(forward: Boolean) {
        moveMatchingItem(
            predicate = { item -> isHeadingNode(item) },
            emptyMessage = str(R.string.reader_no_heading),
            forward = forward,
        )
    }

    private fun moveControl(forward: Boolean) {
        moveMatchingItem(
            predicate = { item -> isActionable(item) },
            emptyMessage = str(R.string.reader_no_control),
            forward = forward,
        )
    }

    private fun isHeadingNode(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading) return true
        val parent = node.parent
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && parent != null && parent.isHeading
    }

    private fun moveMatchingItem(
        predicate: (AccessibilityNodeInfo) -> Boolean,
        emptyMessage: String,
        forward: Boolean,
    ) {
        val items = collectItems()
        val matchingIndices = ArrayList<Int>()
        for (i in items.indices) {
            if (predicate(items[i])) matchingIndices.add(i)
        }
        if (matchingIndices.isEmpty()) {
            Log.i(TAG, "jump empty -> " + emptyMessage)
            say(emptyMessage)
            return
        }
        val current = currentFocused()
        val currentPos = if (current == null) -1 else items.indexOfFirst { it == current }
        val targetListIndex = if (currentPos < 0) {
            if (forward) matchingIndices.first() else matchingIndices.last()
        } else if (forward) {
            matchingIndices.firstOrNull { it > currentPos } ?: matchingIndices.first()
        } else {
            matchingIndices.lastOrNull { it < currentPos } ?: matchingIndices.last()
        }
        val target = items[targetListIndex]
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (_: Throwable) {
            false
        }
        Log.i(TAG, "jump target [" + classNameOf(target) + "] -> " + describeNode(target) + " focus=" + moved)
        if (!moved) speak(describeNode(target))
    }

    private fun moveGranularity(unit: String, forward: Boolean) {
        val nativeMask = when (unit) {
            "characters" -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER
            "words" -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD
            "lines" -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE
            "paragraphs" -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_PARAGRAPH
            else -> 0
        }
        val focused = currentFocused()
        if (focused != null && nativeMask != 0 && (focused.movementGranularities and nativeMask) != 0) {
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY
            } else {
                AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
            }
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, nativeMask)
                putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, false)
            }
            val stepped = try {
                focused.performAction(action, args)
            } catch (_: Throwable) {
                false
            }
            if (stepped) return
        }

        val pyUnit = when (unit) {
            "characters" -> "character"
            "words" -> "word"
            "lines" -> "line"
            "sentences" -> "sentence"
            "paragraphs" -> "paragraph"
            else -> "line"
        }
        val items = collectItems()
        if (items.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        val visibleNodes = ArrayList<AccessibilityNodeInfo>(items.size)
        val labels = ArrayList<String>(items.size)
        for (item in items) {
            val text = describeNode(item)
            if (text.isNotBlank()) {
                visibleNodes.add(item)
                labels.add(text)
            }
        }
        if (labels.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        try {
            val cursor = Python.getInstance().getModule("review_cursor")
            cursor.callAttr("set_content", org.json.JSONArray(labels).toString())
            if (focused != null && focused != lastCursorFocusNode) {
                val focusIdx = visibleNodes.indexOfFirst { it == focused }
                if (focusIdx >= 0) {
                    cursor.callAttr("set_piece", focusIdx)
                }
                lastCursorFocusNode = focused
            }
            val result = cursor.callAttr("move", pyUnit, forward).toString()
            Log.i(TAG, "granularity cursor [" + pyUnit + " forward=" + forward + "] -> " + limit(result))
            say(result)
        } catch (t: Throwable) {
            Log.e(TAG, "moveGranularity failed: " + unit, t)
            say(UNAVAILABLE)
        }
    }

    private fun spellLastPhrase() {
        if (lastSpoken.isEmpty()) {
            say(NO_ELEMENT)
            return
        }
        say(lastSpoken.map { it.toString() }.joinToString(" "))
    }

    private fun togglePause() {
        try {
            val result = Python.getInstance().getModule("reader").callAttr("toggle_pause").toString()
            say(if (result == "paused") PAUSED else RESUMED)
        } catch (t: Throwable) {
            Log.e(TAG, "toggle_pause failed", t)
        }
    }

    private fun adjustVolume(up: Boolean) {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            0,
        )
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val now = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        say(VOLUME + ": " + (now * 100 / max))
    }

    private fun clockText(): String {
        val locale = LocaleHelper.localizedContext(this).resources.configuration.locales.get(0)
            ?: Locale.getDefault()
        val format = SimpleDateFormat("EEEE d MMMM yyyy HH:mm", locale)
        return TIME + ": " + format.format(Date())
    }

    private fun batteryText(): String {
        val status = try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            null
        }
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return BATTERY + ": ?"
        return BATTERY + ": " + (level * 100 / scale)
    }

    /** Speak a message the user asked for, even if it repeats the last one. */
    private fun say(text: String) {
        utter(text, bypassRepeat = true)
    }

    private fun requestMove(forward: Boolean) {
        navHandler?.post {
            try {
                moveFocus(forward)
            } catch (t: Throwable) {
                Log.e(TAG, "moveFocus failed", t)
            }
        }
    }

    private fun moveFocus(forward: Boolean) {
        val started = SystemClock.elapsedRealtime()
        var windows = safeWindows()
        var items = collectItems(windows)
        if (items.isEmpty()) return

        val current = currentFocused(windows)
        var index = if (current == null) -1 else items.indexOfFirst { it == current }
        var targetIndex = when {
            index < 0 -> if (forward) 0 else items.lastIndex
            forward -> index + 1
            else -> index - 1
        }

        if (targetIndex !in items.indices) {
            val anchor = items.getOrNull(index.coerceIn(0, items.lastIndex)) ?: return
            val scroller = findScrollContainer(anchor) ?: return
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (!scroller.performAction(action)) return

            Thread.sleep(SCROLL_SETTLE_MS)

            windows = safeWindows()
            items = collectItems(windows)
            if (items.isEmpty()) return
            val after = currentFocused(windows)
            index = if (after == null) -1 else items.indexOfFirst { it == after }
            targetIndex = when {
                index < 0 -> if (forward) 0 else items.lastIndex
                forward -> index + 1
                else -> index - 1
            }
            if (targetIndex !in items.indices) return
        }

        val target = items[targetIndex]
        val label = describeNode(target)
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        val elapsed = SystemClock.elapsedRealtime() - started
        Log.i(TAG, "move forward=" + forward + " [" + classNameOf(target) + "] -> " + label + " focus=" + moved)
        DiagnosticLog.detailed("moveFocus forward=$forward ${targetIndex + 1}/${items.size} focus=$moved total=${elapsed}ms ${nodeDiag(target)}")
        if (!moved) {
            speak(label)
        }
    }

    private fun currentFocused(windows: List<AccessibilityWindowInfo> = safeWindows()): AccessibilityNodeInfo? {
        for (window in windows) {
            val root = window.root ?: continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (focused != null) return focused
        }
        return null
    }

    private fun collectItems(windows: List<AccessibilityWindowInfo> = safeWindows()): List<AccessibilityNodeInfo> {
        val started = SystemClock.elapsedRealtime()
        val items = ArrayList<AccessibilityNodeInfo>()
        val budget = intArrayOf(0)
        for (window in windows) {
            val root = window.root ?: continue
            collect(root, items, false, 0, budget)
        }
        DiagnosticLog.detailed(
            "collectItems windows=${windows.size} visited=${budget[0]} items=${items.size} ms=${SystemClock.elapsedRealtime() - started}",
        )
        return items
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        insideActionable: Boolean,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH) return
        if (!node.isVisibleToUser) return
        if (!GesturePrefs.readStatusBar(this) && isStatusBarItem(node)) return

        val actionable = isActionable(node)
        if (actionable) {
            out.add(node)
        } else if (!insideActionable && ownLabel(node) != null) {
            out.add(node)
        }

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++
            collect(child, out, insideActionable || actionable, depth + 1, budget)
        }
    }

    private fun findScrollContainer(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var ancestor: AccessibilityNodeInfo? = node
        var climbed = 0
        while (ancestor != null && climbed < MAX_SCROLL_CLIMB) {
            if (ancestor.isScrollable) return ancestor
            ancestor = ancestor.parent
            climbed++
        }
        return null
    }

    private fun isScrollableFor(node: AccessibilityNodeInfo, candidates: List<Int>): Boolean {
        if (!node.isVisibleToUser) return false
        if (node.isScrollable) return true
        val actions = try {
            node.actionList
        } catch (_: Throwable) {
            emptyList()
        }
        return actions.any { it.id in candidates }
    }

    private fun findScrollContainerFor(
        anchor: AccessibilityNodeInfo?,
        candidates: List<Int>,
        windows: List<AccessibilityWindowInfo> = safeWindows(),
    ): AccessibilityNodeInfo? {
        if (anchor != null) {
            var ancestor: AccessibilityNodeInfo? = anchor
            var climbed = 0
            while (ancestor != null && climbed < MAX_SCROLL_CLIMB) {
                if (isScrollableFor(ancestor, candidates)) return ancestor
                ancestor = ancestor.parent
                climbed++
            }
        }
        val orderedRoots = buildList {
            windows.firstOrNull { it.isActive }?.root?.let { add(it) }
            for (window in windows) {
                window.root?.let { root -> if (root !in this) add(root) }
            }
        }
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (root in orderedRoots) {
            queue.addLast(root to 0)
        }
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (current, depth) = queue.removeFirst()
            visited++
            if (isScrollableFor(current, candidates)) return current
            if (depth >= MAX_SEARCH_DEPTH) continue
            for (i in 0 until current.childCount) {
                val child = try { current.getChild(i) } catch (_: Throwable) { null } ?: continue
                if (child.isVisibleToUser) queue.addLast(child to depth + 1)
            }
        }
        return null
    }

    /**
     * The status bar shows the clock, the battery and the signal. Those belong to the notification
     * shade, not to touch exploration, so they stay silent until the shade is actually open.
     */
    private fun isStatusBarItem(node: AccessibilityNodeInfo): Boolean {
        val window = try {
            node.window
        } catch (t: Throwable) {
            null
        } ?: return false

        if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false

        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        val limit = resources.displayMetrics.heightPixels / STATUS_BAR_DIVISOR
        // Only the strip along the top is the status bar. The navigation bar sits at the bottom
        // and must stay reachable: back, home and recents are how the user gets out of anything.
        return bounds.height() < limit && bounds.top < limit
    }

    private fun safeWindows(): List<AccessibilityWindowInfo> = try {
        windows ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }

    /**
     * Typing echo. Android gives us the field's text, so we work out what was typed and hand the
     * characters to NVDA, which owns the echo rules: characters, whole words, and in which fields.
     */
    private fun announceTyping(event: AccessibilityEvent) {
        if (event.isPassword) {
            typingTracker.reset()
            return
        }

        val newText = event.text.firstOrNull()?.toString().orEmpty()
        val viewId = event.source?.viewIdResourceName.orEmpty()
        val key = event.windowId.toString() + ":" + event.className + ":" + viewId
        val change = typingTracker.update(key, event.beforeText?.toString(), newText)

        if (change.isEmpty) return

        val typed = if (change.inserted.isNotEmpty()) {
            change.inserted
        } else {
            // A backspace tells NVDA to drop the last character from its typed-word buffer.
            BACKSPACE.repeat(minOf(change.deleted.length, MAX_TYPING_ECHO))
        }

        if (typed.isNotEmpty() && typed != BACKSPACE) {
            lastTypedChar = typed.last()
            lastTypedAt = System.currentTimeMillis()
        }
        Log.i(TAG, "typing echo length=" + typed.length)
        try {
            Python.getInstance().getModule("reader").callAttr("on_typed", typed)
        } catch (t: Throwable) {
            Log.e(TAG, "on_typed failed", t)
        }
    }

    /**
     * The caret moved, or text was selected or unselected.
     *
     * NVDA announces both: the character or word the caret passes over, and the text a selection
     * covers. Typing is already announced by the typing echo, so a caret step that is simply the
     * echo of the character just typed is skipped rather than said twice.
     */
    private fun onSelectionChanged(event: AccessibilityEvent) {
        val node = event.source ?: return
        if (isStatusBarItem(node)) return
        if (node.isPassword) return
        val content = nodeText(node) ?: return

        var start = event.fromIndex
        var end = event.toIndex
        if (start < 0 || end < 0) {
            start = node.textSelectionStart
            end = node.textSelectionEnd
        }
        if (start < 0 || end < 0) return

        if (start != end) {
            val from = minOf(start, end).coerceIn(0, content.length)
            val to = maxOf(start, end).coerceIn(0, content.length)
            if (to <= from) return
            val chosen = content.substring(from, to)
            if (chosen == lastSelectionText) return
            lastSelectionText = chosen
            say(limit(chosen))
            return
        }

        lastSelectionText = ""
        if (System.currentTimeMillis() - lastGranularityStepAt < GRANULARITY_SILENCE_MS) return
        if (!echoCharacters()) return
        // The character the caret just passed, the way a reader announces a caret step.
        val index = start - 1
        if (index !in content.indices) return
        val character = content[index]
        if (character.isWhitespace()) return
        val typedRecently = character == lastTypedChar &&
            System.currentTimeMillis() - lastTypedAt < TYPING_DEDUPE_MS
        if (typedRecently) return
        say(character.toString())
    }

    /** The editable text of a node, or its label when the node carries no text of its own. */
    private fun nodeText(node: AccessibilityNodeInfo): String? {
        node.text?.toString()?.let { if (it.isNotEmpty()) return it }
        node.contentDescription?.toString()?.let { if (it.isNotEmpty()) return it }
        return ownLabel(node)
    }

    /** NVDA's "Speak typed characters" setting, read from NVDA's config rather than kept here. */
    private fun echoCharacters(): Boolean = try {
        Python.getInstance().getModule("reader").callAttr("echo_characters").toBoolean()
    } catch (t: Throwable) {
        true
    }

    /** The clipboard's text, if it holds any. */
    private fun clipboardText(): String? = try {
        val manager = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        val clip = manager?.primaryClip
        if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(this)?.toString()
    } catch (t: Throwable) {
        DiagnosticLog.add("clipboard read failed: " + t)
        null
    }

    /** NVDA's "copy last spoken information": put it back on the clipboard, no speech. */
    private fun copyLastSpoken() {
        if (lastSpoken.isEmpty()) {
            say(str(R.string.reader_clipboard_empty))
            return
        }
        try {
            val manager = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            manager?.setPrimaryClip(android.content.ClipData.newPlainText(CLIP_LABEL, lastSpoken))
            DiagnosticLog.add("copied last spoken, " + lastSpoken.length + " chars")
        } catch (t: Throwable) {
            DiagnosticLog.add("copy last spoken failed: " + t)
        }
    }

    /** The text currently selected in the focused field, if there is a selection. */
    private fun selectionText(): String? {
        val focused = currentFocused() ?: return null
        val text = nodeText(focused) ?: return null
        val start = focused.textSelectionStart
        val end = focused.textSelectionEnd
        if (start < 0 || end < 0 || start == end) return null
        val from = minOf(start, end).coerceIn(0, text.length)
        val to = maxOf(start, end).coerceIn(0, text.length)
        if (to <= from) return null
        return limit(text.substring(from, to))
    }

    private fun speak(text: String?) {
        if (text.isNullOrBlank()) return
        utter(text, bypassRepeat = false)
    }

    private fun utter(text: String, bypassRepeat: Boolean) {
        lastSpoken = text
        if (!voiceFeedback) return
        if (!bypassRepeat && isRepeat(text)) {
            DiagnosticLog.detailed("speech skipped repeat len=${text.length}")
            return
        }

        val t0 = SystemClock.elapsedRealtime()
        // A new element interrupts whatever is still being spoken: the finger must win.
        try {
            speech?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }
        val tStop = SystemClock.elapsedRealtime()

        try {
            Python.getInstance().getModule("reader").callAttr("on_focus", text, true)
        } catch (t: Throwable) {
            Log.e(TAG, "on_focus failed", t)
        }
        val tEnd = SystemClock.elapsedRealtime()
        DiagnosticLog.detailed(
            "utter bypass=$bypassRepeat len=${text.length} ttsStop=${tStop - t0}ms pyFocus=${tEnd - tStop}ms",
        )
    }

    /**
     * The element under the finger is often a container with no actions of its own. Climb to the
     * nearest ancestor that can be focused, and stop at a scrolling container so a list does not
     * turn into one announcement for the whole screen.
     */
    private fun findFocusTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (isActionable(node)) return node

        var ancestor = node.parent
        var climbed = 0
        while (ancestor != null && climbed < MAX_CLIMB) {
            if (ancestor.isScrollable) break
            if (isActionable(ancestor)) return ancestor
            ancestor = ancestor.parent
            climbed++
        }

        return if (ownLabel(node) != null) node else null
    }

    /** Label, then role, then state: "حفظ، زر" reads better than a bare word. */
    private fun describeNode(node: AccessibilityNodeInfo): String {
        val label = if (node.isPassword) {
            str(R.string.reader_password)
        } else {
            ownLabel(node) ?: descendantText(node)
        }

        val parts = ArrayList<String>(3)
        if (!label.isNullOrBlank()) parts.add(label)

        // Some apps already say the role in the label. Saying it again is what made it read
        // "button, button": the element keeps its own words, and we only add what is missing.
        val role = roleOf(node)
        if (role != null && !mentions(label, role)) {
            parts.add(role)
        } else if (parts.isEmpty() && node.isClickable) {
            parts.add(str(R.string.reader_role_button))
        }

        if (node.isCheckable) {
            val checked = str(R.string.reader_state_checked)
            val unchecked = str(R.string.reader_state_unchecked)
            if (!mentions(label, checked) && !mentions(label, unchecked)) {
                parts.add(if (node.isChecked) checked else unchecked)
            }
        }
        val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.stateDescription?.toString()
        } else {
            null
        }
        val range = node.rangeInfo
        if (range != null) {
            val span = range.max - range.min
            val rangeLabel = if (span > 0f && range.type != AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT) {
                val pct = ((range.current - range.min) * 100f / span).toInt().coerceIn(0, 100)
                "$pct%"
            } else {
                range.current.toInt().toString()
            }
            val redundantWithState = !stateDesc.isNullOrBlank() && mentions(stateDesc, rangeLabel)
            if (!redundantWithState && !mentions(label, rangeLabel)) parts.add(rangeLabel)
        }
        if (!stateDesc.isNullOrBlank() &&
            !mentions(label, stateDesc) &&
            parts.none { mentions(it, stateDesc) }
        ) {
            parts.add(stateDesc)
        }
        if (node.isSelected && !node.isCheckable && !mentions(label, str(R.string.reader_state_selected))) {
            parts.add(str(R.string.reader_state_selected))
        }
        if (!node.isEnabled && !mentions(label, str(R.string.reader_state_disabled))) {
            parts.add(str(R.string.reader_state_disabled))
        }

        return limit(parts.joinToString(SEPARATOR))
    }

    /** Text of the children, used only when the node has no label of its own. */
    private fun descendantText(node: AccessibilityNodeInfo): String? {
        val parts = ArrayList<String>()
        gather(node, parts, 0, intArrayOf(0))
        return if (parts.isEmpty()) null else parts.joinToString(SEPARATOR)
    }

    private fun gather(
        node: AccessibilityNodeInfo,
        parts: MutableList<String>,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH) return

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++

            if (!child.isVisibleToUser) continue
            if (isActionable(child)) continue

            val label = ownLabel(child)
            if (label != null) parts.add(label)
            gather(child, parts, depth + 1, budget)
        }
    }

    /** A dialog is read whole: its text and its buttons, in order, so nothing is left out. */
    private fun looksLikeDialog(node: AccessibilityNodeInfo, depth: Int): Boolean {
        if (depth > MAX_DIALOG_DEPTH) return false
        if (isDeviceLocked() && node.packageName?.toString() == "com.android.systemui") return false

        val name = node.className?.toString() ?: ""
        if (name.contains("Dialog") || name.contains("PopupWindow")) return true

        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            if (looksLikeDialog(child, depth + 1)) return true
        }
        return false
    }

    private fun dialogBody(node: AccessibilityNodeInfo, title: String?): String? {
        val parts = ArrayList<String>()
        collectDialog(node, parts, title, 0, intArrayOf(0))
        return if (parts.isEmpty()) null else limit(parts.joinToString(SEPARATOR), MAX_DIALOG_CHARS)
    }

    private fun collectDialog(
        node: AccessibilityNodeInfo,
        parts: MutableList<String>,
        title: String?,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH + 2) return

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++

            if (!child.isVisibleToUser) continue

            val label = if (child.isPassword) str(R.string.reader_password) else ownLabel(child)
            if (label != null && label != title && !parts.contains(label)) {
                parts.add(label)
            }
            collectDialog(child, parts, title, depth + 1, budget)
        }
    }

    private fun mentions(label: String?, word: String): Boolean =
        label != null && word.isNotEmpty() && label.contains(word)

    private fun ownLabel(node: AccessibilityNodeInfo): String? = firstNonBlank(
        node.contentDescription?.toString(),
        node.text?.toString(),
        node.hintText?.toString()
    )

    private fun isActionable(node: AccessibilityNodeInfo): Boolean =
        node.isClickable ||
            node.isLongClickable ||
            node.isCheckable ||
            node.isEditable ||
            node.rangeInfo != null ||
            (node.isFocusable && !node.isScrollable && node.childCount == 0 && ownLabel(node) != null)

    private fun roleOf(node: AccessibilityNodeInfo): String? {
        if (node.rangeInfo != null) return str(R.string.reader_role_slider)
        val name = node.className?.toString()
        if (name != null) {
            when {
                name.contains("CheckBox") -> return str(R.string.reader_role_checkbox)
                name.contains("RadioButton") -> return str(R.string.reader_role_radio)
                name.contains("Switch") || name.contains("ToggleButton") ->
                    return str(R.string.reader_role_switch)
                name.contains("SeekBar") -> return str(R.string.reader_role_slider)
                name.contains("Spinner") -> return str(R.string.reader_role_dropdown)
                name.contains("EditText") -> return str(R.string.reader_role_edit)
                name.contains("Tab") -> return str(R.string.reader_role_tab)
                name.endsWith("Button") -> return str(R.string.reader_role_button)
                name.contains("ImageView") -> return str(R.string.reader_role_image)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading) {
            return str(R.string.reader_role_heading)
        }
        return if (node.isEditable) str(R.string.reader_role_edit) else null
    }

    private fun classNameOf(node: AccessibilityNodeInfo): String =
        node.className?.toString()?.substringAfterLast('.') ?: "none"

    /** Compact, privacy-safe node metadata for verbose diagnostic logs (no screen/password text). */
    private fun nodeDiag(node: AccessibilityNodeInfo): String {
        val pkg = node.packageName?.toString() ?: "?"
        val cls = classNameOf(node)
        val id = node.viewIdResourceName?.substringAfterLast('/') ?: ""
        val flags = buildString {
            if (node.isClickable) append('C')
            if (node.isLongClickable) append('L')
            if (node.isFocusable) append('F')
            if (node.isScrollable) append('S')
            if (node.isCheckable) append('K')
            if (node.isEditable) append('E')
            if (node.isPassword) append('P')
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading) append('H')
            if (node.rangeInfo != null) append('R')
        }
        return "pkg=$pkg cls=$cls" +
            (if (id.isNotEmpty()) " id=$id" else "") +
            " flags=[$flags] gran=${node.movementGranularities} children=${node.childCount}"
    }

    private fun sourceOf(event: AccessibilityEvent): AccessibilityNodeInfo? = try {
        event.source
    } catch (t: Throwable) {
        null
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            if (!value.isNullOrBlank()) {
                return value.trim()
            }
        }
        return null
    }

    /** One announcement should be one thing: anything longer is cut at a word boundary. */
    private fun limit(text: String, max: Int = MAX_ANNOUNCEMENT): String {
        if (text.length <= max) {
            return text
        }
        val cut = text.substring(0, max)
        val space = cut.lastIndexOf(' ')
        return if (space > 0) cut.substring(0, space) else cut
    }

    private fun isRepeat(text: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val repeat = text == lastText && now - lastAt < REPEAT_WINDOW_MS
        lastText = text
        lastAt = now
        return repeat
    }

    /** What Android says is enabled right now, so a report can show who else is running. */
    private fun logEnabledServices() {
        val manager = getSystemService(AccessibilityManager::class.java) ?: return
        val list = try {
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .joinToString("; ") { info ->
                    val service = info.resolveInfo?.serviceInfo
                    (service?.packageName ?: "?") + " feedback=" + info.feedbackType
                }
        } catch (t: Throwable) {
            "failed: " + t
        }
        Log.i(TAG, "enabled services: " + list)
    }

    private fun eventName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "clicked"
        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> "longClicked"
        AccessibilityEvent.TYPE_VIEW_SELECTED -> "selected"
        AccessibilityEvent.TYPE_VIEW_FOCUSED -> "focused"
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> "textChanged"
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "windowStateChanged"
        AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> "notificationStateChanged"
        AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> "hoverEnter"
        AccessibilityEvent.TYPE_VIEW_HOVER_EXIT -> "hoverExit"
        AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START -> "touchExploreStart"
        AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END -> "touchExploreEnd"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "windowContentChanged"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "scrolled"
        AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> "selectionChanged"
        AccessibilityEvent.TYPE_ANNOUNCEMENT -> "announcement"
        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> "accessibilityFocused"
        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED -> "accessibilityFocusCleared"
        AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY -> "textTraversed"
        AccessibilityEvent.TYPE_GESTURE_DETECTION_START -> "gestureStart"
        AccessibilityEvent.TYPE_GESTURE_DETECTION_END -> "gestureEnd"
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> "touchStart"
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> "touchEnd"
        AccessibilityEvent.TYPE_WINDOWS_CHANGED -> "windowsChanged"
        AccessibilityEvent.TYPE_VIEW_CONTEXT_CLICKED -> "contextClicked"
        else -> type.toString()
    }

    /**
     * Android interrupts us when something else takes the audio, an incoming call for instance.
     * Speech must stop through NVDA's own cancel path, so its queue and the sink agree afterwards,
     * and the Android engine must stop too because both can be talking.
     */
    override fun onInterrupt() {
        DiagnosticLog.add("reader interrupted, cancelling speech")
        try {
            speech?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }
        navHandler?.post {
            try {
                Python.getInstance().getModule("reader").callAttr("cancel_speech")
            } catch (t: Throwable) {
                Log.e(TAG, "cancel_speech failed", t)
            }
        }
    }

    private fun str(resId: Int): String = LocaleHelper.localizedContext(this).getString(resId)

    private val SEPARATOR: String get() = str(R.string.reader_separator)
    private val NO_ELEMENT: String get() = str(R.string.reader_no_element)
    private val NO_SCROLL: String get() = str(R.string.reader_no_scroll)
    private val UNAVAILABLE: String get() = str(R.string.reader_unavailable)
    private val VOICE_ON: String get() = str(R.string.reader_voice_on)
    private val VOICE_OFF: String get() = str(R.string.reader_voice_off)
    private val PAUSED: String get() = str(R.string.reader_paused)
    private val RESUMED: String get() = str(R.string.reader_resumed)
    private val VOLUME: String get() = str(R.string.reader_volume)
    private val TIME: String get() = str(R.string.reader_time)
    private val BATTERY: String get() = str(R.string.reader_battery)

    override fun onDestroy() {
        try {
            Python.getInstance().getModule("reader").callAttr("play_exit_sound")
        } catch (_: Throwable) {
        }
        eventQueue?.shutdown()
        eventQueue = null
        stopNavigationThread()
        // ReaderBridge holds this service: leaving it set would run commands against a dead one.
        ReaderBridge.detach(this)
        SpeechBridge.detach()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }

    private companion object {
        // Same tag as SpeechController so both kinds of line reach the same log report.
        const val TAG = "TalkingEye"

        const val NAV_THREAD_NAME = "talkingeye-nav"
        const val SAY_ALL_THREAD_NAME = "nvda-say-all"
        const val TYPING_DEDUPE_MS = 700L
        const val CLIP_LABEL = "Talking Eye"
        val SCROLL_COMMANDS = setOf(
            "SCROLL_FORWARD",
            "SCROLL_BACK",
            "SCROLL_UP",
            "SCROLL_DOWN",
            "SCROLL_LEFT",
            "SCROLL_RIGHT",
        )

        const val MAX_ANNOUNCEMENT = 200
        const val MAX_DIALOG_CHARS = 400
        const val MAX_TYPING_ECHO = 200
        const val BACKSPACE = "\b"
        const val MAX_SEARCH_DEPTH = 40
        const val MAX_DIALOG_DEPTH = 3
        const val MAX_NODES = 800
        const val MAX_CLIMB = 6
        const val MAX_SCROLL_CLIMB = 24
        const val HOVER_REANNOUNCE_MS = 1200L
        const val GRANULARITY_SILENCE_MS = 250L
        const val PASSTHROUGH_TIMEOUT_MS = 8000L
        const val PASSTHROUGH_RELEASE_DELAY_MS = 120L
        const val REPEAT_WINDOW_MS = 300L
        const val SCROLL_SETTLE_MS = 150L
        const val STATUS_BAR_DIVISOR = 8

        val HANDLED_TYPES = intArrayOf(
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
        )
    }
}
