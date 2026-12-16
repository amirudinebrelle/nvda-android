package org.talkingeye.nvda

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chaquo.python.Python
import org.talkingeye.nvda.ocr.OcrController
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
    private var screenCurtain: ScreenCurtain? = null
    private var ocrController: OcrController? = null
    private val logicalGranularity = LogicalGranularityStepper()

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

    private val recentPreSpoken = ArrayDeque<Pair<AccessibilityNodeInfo, Long>>(16)

    @Volatile
    private var pendingEmptyAppWindowId = -1

    @Volatile
    private var pendingEmptyAppWindowAt = 0L

    @Volatile
    private var lastDynamicNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastDynamicText = ""

    @Volatile
    private var lastDynamicAt = 0L

    @Volatile
    private var lastLiveText = ""

    @Volatile
    private var lastLiveAt = 0L

    @Volatile
    private var lastScrolledEventAt = 0L

    @Volatile
    private var lastScrolledEventWindowId = -1

    @Volatile
    private var lastScrolledSig = ""

    @Volatile
    private var lastScrolledAnnouncedAt = 0L

    @Volatile
    private var lastScrollTrackWindowId = -1

    @Volatile
    private var lastScrollTrackFrom = -1

    @Volatile
    private var lastScrollTrackTo = -1

    @Volatile
    private var lastScrollVisibleSigs: List<String> = emptyList()

    @Volatile
    private var lastScrollSpokenSig = ""

    @Volatile
    private var lastGestureScrollForward: Boolean? = null

    @Volatile
    private var lastGestureScrollAt = 0L

    @Volatile
    private var suppressScrollAnnouncementUntil = 0L

    @Volatile
    private var autoScrollToken = 0L

    @Volatile
    private var lastAutoScrollWindowId = -1

    @Volatile
    private var lastAutoScrollFinishedAt = 0L

    @Volatile
    private var lastScrollAnnouncementAttemptAt = 0L

    private var pendingAutoScroll: PendingAutoScroll? = null

    @Volatile
    private var slowScrollActive = false

    @Volatile
    private var slowScrollForward = true

    @Volatile
    private var slowScrollWindowId = -1

    private var slowScrollRunnable: Runnable? = null

    private val windowTreeVersions = ConcurrentHashMap<Int, Long>()

    @Volatile
    private var globalTreeVersion = 0L

    private var band1CacheKey: String = ""
    private var band1CacheItems: List<AccessibilityNodeInfo> = emptyList()

    private val passwordLengths = HashMap<String, Int>()

    @Volatile
    private var lastPasswordEventKey = ""

    @Volatile
    private var lastPasswordEventLen = -1

    @Volatile
    private var lastPasswordEventAt = 0L

    @Volatile
    private var touchClickedInInteraction = false

    @Volatile
    private var lastTouchEndAt = 0L

    @Volatile
    private var touchInteractionSeq = 0L

    @Volatile
    private var touchImeKeyCandidate: AccessibilityNodeInfo? = null

    @Volatile
    private var pythonBootTriggered = false

    private var pendingScrollAnnouncement: Runnable? = null

    @Volatile
    private var screenUnlocked = true

    @Volatile
    private var lastUnlockedAt = 0L

    @Volatile
    private var lastLockedNoticeAt = 0L

    @Volatile
    private var screenReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            DiagnosticLog.info("screenReceiver action=$action")
            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenUnlocked = false
                    lastLockedNoticeAt = 0L
                    stopSlowScroll(announce = false)
                    screenCurtain?.onLockStateChanged(true)
                }
                Intent.ACTION_SCREEN_ON -> {
                    mainHandler.postDelayed({ announceScreenWakeStatus() }, 150L)
                }
                Intent.ACTION_USER_PRESENT -> {
                    screenUnlocked = true
                    lastUnlockedAt = SystemClock.elapsedRealtime()
                    screenCurtain?.onLockStateChanged(isDeviceLocked())
                }
                Intent.ACTION_USER_UNLOCKED -> {
                    onUserUnlocked()
                    screenCurtain?.onLockStateChanged(isDeviceLocked())
                }
            }
        }
    }

    @Volatile
    private var passthroughArmed = false

    @Volatile
    private var passthroughStarted = false

    @Volatile
    private var swipePassthroughActive = false

    @Volatile
    private var ignoreSystemGesturesUntil = 0L

    @Volatile
    private var touchInteractionActive = false

    @Volatile
    private var touchExploringActive = false

    @Volatile
    private var activeWindowId = -1

    @Volatile
    private var activeWindowPkg: String? = null

    private var pendingRestoreFocusRunnable: Runnable? = null

    private val rememberedFocusByWindowKey = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 32
    }

    @Volatile
    private var touchNavBarMayActivate = false

    @Volatile
    private var touchNavBarCandidate: AccessibilityNodeInfo? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val passthroughTimeoutRunnable = Runnable { clearPassthrough() }

    private val swipePassthroughCleanupRunnable = Runnable { clearSwipePassthrough() }

    private val eventCounts = HashMap<String, Int>()
    private var eventCountsLogged = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        eventCountsLogged = false

        // First thing: this run's log file, and the previous run kept beside it. Nothing is lost
        // when the app is closed without saving a report.
        DiagnosticLog.attach(this)
        GesturePrefs.attach(this)
        activeServiceRef = WeakReference(this)
        DiagnosticLog.info(
            "serviceConnected unlocked=${DeviceStorage.isUserUnlocked(this)} sdk=${Build.VERSION.SDK_INT} rtl=${resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL}",
        )

        val controller = SpeechController(this)
        speech = controller
        SpeechBridge.attach(controller)
        // attach() is what creates the speech engine. The callback is empty on purpose: the reader
        // must not announce that it started, but it still has to start the engine.
        controller.attach { }

        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (_: Throwable) {
            }
            screenReceiverRegistered = false
        }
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
        gestures = GestureEngine(this) { commandId ->
            touchNavBarMayActivate = false
            touchNavBarCandidate = null
            dispatchGestureCommand(commandId)
        }
        registerScreenStateReceiver()
        screenCurtain?.destroy()
        screenCurtain = ScreenCurtain(this).also { curtain ->
            curtain.onLockStateChanged(isDeviceLocked())
            curtain.setEnabled(GesturePrefs.screenCurtain(this))
        }
        ocrController?.close()
        ocrController = OcrController(this).also { ctrl ->
            if (DeviceStorage.isUserUnlocked(this)) ctrl.warmCatalogAsync()
        }

        // Boot NVDA and eSpeak when storage is unlocked; in Direct Boot mode (Before First Unlock),
        // stay active with system TTS until ACTION_USER_UNLOCKED arrives.
        if (DeviceStorage.isUserUnlocked(this)) {
            startPythonIfReady()
        } else {
            DiagnosticLog.info("directBoot: user storage locked, deferring Python boot until USER_UNLOCKED")
        }
    }

    private fun startPythonIfReady() {
        if (pythonBootTriggered) return
        if (!DeviceStorage.ensurePythonStarted(this)) return
        pythonBootTriggered = true
        navHandler?.post {
            try {
                Python.getInstance().getModule("reader").callAttr("start")
                DiagnosticLog.info("python reader.start() completed")
            } catch (t: Throwable) {
                pythonBootTriggered = false
                Log.e(TAG, "python start failed", t)
                DiagnosticLog.add("python start failed: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    fun onUserUnlocked() {
        DiagnosticLog.onUserUnlocked(this)
        DiagnosticLog.info("onUserUnlocked: initializing Python & reloading TTS engines")
        speech?.onUserUnlocked()
        ocrController?.warmCatalogAsync()
        startPythonIfReady()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        screenCurtain?.updateSize()
        val rtl = newConfig.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        val loc = newConfig.locales.get(0)?.toLanguageTag() ?: "?"
        DiagnosticLog.info("configChanged rtl=$rtl locale=$loc")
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

    /**
     * Configure interactive windows, raw touch stream (API 34+), and TalkBack-style 2-finger
     * continuous drag passthrough (API 31+) whenever service settings or touch layout change.
     */
    private fun requestInteractiveWindows() {
        val info = serviceInfo ?: return
        var flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            flags = flags or AccessibilityServiceInfo.FLAG_SEND_MOTION_EVENTS
            info.motionEventSources = InputDevice.SOURCE_TOUCHSCREEN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val enableTwoFingerDrag = GesturePrefs.twoFingerDragScroll(this) &&
                GesturePrefs.touchLayout(this) == GesturePrefs.LAYOUT_TALKBACK
            flags = if (enableTwoFingerDrag) {
                flags or AccessibilityServiceInfo.FLAG_REQUEST_2_FINGER_PASSTHROUGH
            } else {
                flags and AccessibilityServiceInfo.FLAG_REQUEST_2_FINGER_PASSTHROUGH.inv()
            }
        }
        info.flags = flags
        serviceInfo = info
        DiagnosticLog.detailed(
            "serviceFlags twoFingerPassthrough=${(flags and AccessibilityServiceInfo.FLAG_REQUEST_2_FINGER_PASSTHROUGH) != 0}",
        )
    }

    private fun registerScreenStateReceiver() {
        if (screenReceiverRegistered) return
        try {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            screenUnlocked = km?.isKeyguardLocked != true
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_USER_UNLOCKED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(screenStateReceiver, filter)
            }
            screenReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return

        val type = e.eventType
        val name = eventName(type)
        val count = (eventCounts[name] ?: 0) + 1
        eventCounts[name] = count

        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            lastScrolledEventAt = SystemClock.elapsedRealtime()
            lastScrolledEventWindowId = e.windowId
        }
        if (
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            if (e.windowId >= 0) {
                windowTreeVersions[e.windowId] = (windowTreeVersions[e.windowId] ?: 0L) + 1L
            } else {
                globalTreeVersion++
            }
        }
        if (
            type == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        ) {
            if (touchInteractionActive || SystemClock.elapsedRealtime() - lastTouchEndAt < 180L) {
                touchClickedInInteraction = true
            }
        }
        if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START && slowScrollActive) {
            stopSlowScroll(announce = true)
        }
        when (type) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> touchExploringActive = false
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START -> touchExploringActive = true
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> touchExploringActive = false
        }

        if (DiagnosticLog.isDetailedEnabled()) {
            val ageMs = (SystemClock.uptimeMillis() - e.eventTime).coerceAtLeast(0L)
            val extra = when (type) {
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> " change=0x${Integer.toHexString(e.contentChangeTypes)}"
                AccessibilityEvent.TYPE_WINDOWS_CHANGED ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) " winChg=0x${Integer.toHexString(e.windowChanges)}" else ""
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> " from=${e.fromIndex} to=${e.toIndex} count=${e.itemCount}"
                else -> ""
            }
            DiagnosticLog.detailed(
                "a11yEvent type=$name pkg=${e.packageName ?: "?"} win=${e.windowId} cls=${e.className ?: "?"}$extra age=${ageMs}ms",
            )
        }

        if (type !in HANDLED_TYPES) {
            if (count <= 3) {
                Log.i(TAG, "other event $name pkg=${e.packageName ?: "?"}")
            }
            return
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && !shouldProcessContentChanged(e)) {
            return
        }
        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED && !shouldProcessScrolledEvent(e)) {
            return
        }

        eventQueue?.offer(e)
    }

    private fun recordPreSpoken(node: AccessibilityNodeInfo, nowMs: Long = SystemClock.elapsedRealtime()) {
        synchronized(recentPreSpoken) {
            while (recentPreSpoken.isNotEmpty() && nowMs - recentPreSpoken.first().second >= PRE_SPOKEN_WINDOW_MS) {
                recentPreSpoken.removeFirst()
            }
            recentPreSpoken.addLast(node to nowMs)
            while (recentPreSpoken.size > MAX_PRE_SPOKEN_HISTORY) {
                recentPreSpoken.removeFirst()
            }
        }
    }

    private fun isInPreSpoken(node: AccessibilityNodeInfo, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        synchronized(recentPreSpoken) {
            return recentPreSpoken.any { (n, ts) -> n == node && nowMs - ts < PRE_SPOKEN_WINDOW_MS }
        }
    }

    private fun consumePreSpoken(node: AccessibilityNodeInfo, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        synchronized(recentPreSpoken) {
            val iter = recentPreSpoken.iterator()
            while (iter.hasNext()) {
                val (n, ts) = iter.next()
                if (nowMs - ts >= PRE_SPOKEN_WINDOW_MS) {
                    iter.remove()
                    continue
                }
                if (n == node) {
                    iter.remove()
                    return true
                }
            }
            return false
        }
    }

    private fun shouldProcessContentChanged(event: AccessibilityEvent): Boolean {
        val pendingWin = pendingEmptyAppWindowId
        if (pendingWin >= 0 && SystemClock.elapsedRealtime() - pendingEmptyAppWindowAt < EMPTY_WINDOW_RECOVERY_MS) {
            if (event.windowId >= pendingWin) return true
        } else if (pendingWin >= 0) {
            pendingEmptyAppWindowId = -1
        }
        if (!GesturePrefs.announceDynamicChanges(this)) return false
        val src = sourceOf(event) ?: return false
        if (src.liveRegion != View.ACCESSIBILITY_LIVE_REGION_NONE) return true
        val changes = event.contentChangeTypes
        val monitored = AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_CHECKED or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_EXPANDED or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        if (changes != AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED && (changes and monitored) == 0) {
            return false
        }
        return isSelfOrAncestorAccessibilityFocusedFast(src)
    }

    private fun isSelfOrAncestorAccessibilityFocusedFast(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isAccessibilityFocused || cur == lastHoveredNode || isInPreSpoken(cur)) return true
            cur = try { cur.parent } catch (_: Throwable) { null }
            depth++
        }
        return false
    }

    private fun shouldProcessScrolledEvent(event: AccessibilityEvent): Boolean {
        if (pendingAutoScroll != null) return true
        if (!GesturePrefs.speakScrollProgress(this)) return false
        val hasIndexedRange = event.itemCount > 0 && event.fromIndex >= 0 && event.toIndex >= event.fromIndex
        val hasScrollDelta = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (
            (event.scrollDeltaX != Int.MIN_VALUE && event.scrollDeltaX != 0) ||
                (event.scrollDeltaY != Int.MIN_VALUE && event.scrollDeltaY != 0)
            )
        return hasIndexedRange || hasScrollDelta
    }

    private fun handleEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> onHover(event)
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> onViewFocused(event)
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> onFocusLanded(event)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindow(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> announceTyping(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> onSelectionChanged(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY -> onTextTraversed(event)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> onWindowContentChanged(event)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> onViewScrolled(event)
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DiagnosticLog.detailed("windowsChanged win=${event.windowId} changes=0x${Integer.toHexString(event.windowChanges)}")
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (touchInteractionActive || SystemClock.elapsedRealtime() - lastTouchEndAt < 180L) {
                    touchClickedInInteraction = true
                }
                DiagnosticLog.detailed("viewClicked win=${event.windowId} cls=${event.className ?: "?"}")
            }
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                DiagnosticLog.detailed("viewLongClicked win=${event.windowId} cls=${event.className ?: "?"}")
            }
            AccessibilityEvent.TYPE_VIEW_SELECTED -> {
                DiagnosticLog.detailed("viewSelected win=${event.windowId} cls=${event.className ?: "?"}")
            }
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED -> {
                DiagnosticLog.detailed("focusCleared win=${event.windowId} cls=${event.className ?: "?"}")
            }
            AccessibilityEvent.TYPE_ANNOUNCEMENT,
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                onAnnouncementOrNotification(event)
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                touchInteractionActive = true
                touchInteractionSeq++
                touchClickedInInteraction = false
                touchImeKeyCandidate = null
                touchNavBarMayActivate = GesturePrefs.singleTapNavBar(this)
                touchNavBarCandidate = null
                if (passthroughArmed) passthroughStarted = true
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> {
                touchInteractionActive = false
                lastTouchEndAt = SystemClock.elapsedRealtime()
                val interactionSeq = touchInteractionSeq
                if (passthroughArmed && passthroughStarted) clearPassthrough()
                val navTarget = if (touchNavBarMayActivate) touchNavBarCandidate else null
                val imeTarget = if (navTarget == null && !touchClickedInInteraction) touchImeKeyCandidate else null
                touchNavBarMayActivate = false
                touchNavBarCandidate = null
                touchImeKeyCandidate = null
                if (navTarget != null) {
                    navHandler?.post { activateNavBarSingleTap(navTarget) }
                } else if (imeTarget != null) {
                    navHandler?.postDelayed(
                        { activateImeKeyLiftToType(imeTarget, interactionSeq) },
                        IME_LIFT_DOUBLE_CLICK_GUARD_MS,
                    )
                }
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

        if (shouldSilenceStatusBarItem(source)) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> status bar, silent")
            return
        }

        val target = findFocusTarget(source)

        if (target == null) {
            lastHoveredNode = null
            touchImeKeyCandidate = null
            if (touchNavBarMayActivate && !isNavigationBarItem(source)) {
                touchNavBarMayActivate = false
                touchNavBarCandidate = null
            }
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> none")
            DiagnosticLog.detailed("hoverEnter dropped: " + nodeDiag(source))
            return
        }

        if (!touchInteractionActive && isStatusBarItem(target) && !isActionable(target) && ownLabel(target) == null) {
            DiagnosticLog.detailed("hoverEnter dropped late system bar container: " + nodeDiag(target))
            return
        }

        if (touchNavBarMayActivate) {
            if (isNavigationBarItem(target)) {
                touchNavBarCandidate = findClickableNavNode(target)
            } else {
                touchNavBarMayActivate = false
                touchNavBarCandidate = null
            }
        }
        touchImeKeyCandidate = findClickableImeKeyNode(target)

        val label = describeNode(target)
        val now = SystemClock.uptimeMillis()

        if (target.isAccessibilityFocused) {
            val sameNode = target == lastHoveredNode
            if (sameNode && now - lastHoveredAt < HOVER_REANNOUNCE_MS) {
                DiagnosticLog.detailed("hoverEnter skipped cooldown cls=${classNameOf(target)}")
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
        rememberWindowFocus(target)
        if (label.isNotBlank()) {
            recordPreSpoken(target)
        }

        val focused = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            Log.w(TAG, "accessibility focus failed", t)
            false
        }

        Log.i(TAG, "event hoverEnter [" + classNameOf(target) + "] -> " + label + " focus=" + focused)
        DiagnosticLog.detailed("hoverEnter target=" + nodeDiag(target) + " focus=" + focused)
        speakTargetImmediately(target, label, focused)
    }

    /** Input/keyboard focus changed (Tab, D-pad, directional navigation). */
    private fun onViewFocused(event: AccessibilityEvent) {
        val source = sourceOf(event) ?: return
        if (shouldSilenceStatusBarItem(source)) {
            DiagnosticLog.detailed("viewFocused skipped status bar")
            return
        }
        val target = findFocusTarget(source) ?: run {
            DiagnosticLog.detailed("viewFocused dropped: " + nodeDiag(source))
            return
        }
        if (target.isAccessibilityFocused) {
            DiagnosticLog.detailed("viewFocused already a11yFocused: " + nodeDiag(target))
            return
        }
        val label = describeNode(target)
        if (label.isBlank()) {
            DiagnosticLog.detailed("viewFocused blank label: " + nodeDiag(target))
            return
        }
        recordPreSpoken(target)
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        Log.i(TAG, "event focused [" + classNameOf(target) + "] -> " + label + " focus=" + moved)
        DiagnosticLog.detailed("viewFocused focus=$moved ${nodeDiag(target)}")
        speakTargetImmediately(target, label, moved)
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
        val isChar = event.movementGranularity == AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER
        if (segment.isNotBlank() || (isChar && segment.isNotEmpty())) {
            lastGranularityStepAt = System.currentTimeMillis()
            Log.i(TAG, "granularity native [" + event.movementGranularity + "] -> " + limit(segment))
            DiagnosticLog.detailed("granularity native gran=${event.movementGranularity} len=${segment.length}")
            if (isChar) {
                speakCharacter(segment)
            } else {
                say(limit(segment))
            }
        }
    }

    private fun onWindowContentChanged(event: AccessibilityEvent) {
        val pendingWin = pendingEmptyAppWindowId
        if (pendingWin >= 0) {
            val elapsed = SystemClock.elapsedRealtime() - pendingEmptyAppWindowAt
            if (elapsed >= EMPTY_WINDOW_RECOVERY_MS) {
                pendingEmptyAppWindowId = -1
            } else if (event.windowId >= pendingWin && !touchExploringActive && !touchInteractionActive) {
                val srcPkg = event.packageName?.toString()
                if (srcPkg != null && srcPkg != packageName && currentFocused() == null) {
                    val items = collectBandItems(orderedWindows(), 1)
                    if (items.isNotEmpty()) {
                        pendingEmptyAppWindowId = -1
                        scheduleRestoreWindowFocus(event.windowId, srcPkg)
                    }
                } else if (currentFocused() != null) {
                    pendingEmptyAppWindowId = -1
                }
            }
        }
        if (!GesturePrefs.announceDynamicChanges(this)) return
        val node = sourceOf(event) ?: return
        if (shouldSilenceStatusBarItem(node)) return

        val liveMode = node.liveRegion
        if (liveMode != View.ACCESSIBILITY_LIVE_REGION_NONE) {
            val liveText = firstNonBlank(ownLabel(node), descendantText(node), event.text.joinToString(" ").trim())
                ?.let { limit(it) } ?: return
            val now = SystemClock.elapsedRealtime()
            if (liveText == lastLiveText && now - lastLiveAt < LIVE_REGION_DEDUPE_MS) return
            lastLiveText = liveText
            lastLiveAt = now
            DiagnosticLog.detailed("liveRegion mode=$liveMode len=${liveText.length} ${nodeDiag(node)}")
            if (liveMode == View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE) {
                utter(liveText, bypassRepeat = true)
            } else {
                utterQueued(liveText)
            }
            return
        }

        if (!isSelfOrAncestorAccessibilityFocusedFast(node)) return
        val focusTarget = currentFocused() ?: node
        if (focusTarget.isEditable) return
        val newText = describeNode(focusTarget)
        if (newText.isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (focusTarget != lastDynamicNode) {
            lastDynamicNode = focusTarget
            lastDynamicText = newText
            lastDynamicAt = now
            return
        }
        if (newText == lastDynamicText) return
        if (now - lastDynamicAt < DYNAMIC_CHANGE_MIN_MS) return
        lastDynamicNode = focusTarget
        lastDynamicText = newText
        lastDynamicAt = now
        DiagnosticLog.detailed("dynamicFocusChange len=${newText.length} changes=0x${Integer.toHexString(event.contentChangeTypes)} ${nodeDiag(focusTarget)}")
        utterQueued(newText)
    }

    private class PendingAutoScroll(
        val token: Long,
        val scroller: AccessibilityNodeInfo,
        val scrollerWindowId: Int,
        val anchor: AccessibilityNodeInfo,
        val anchorSig: String,
        val beforeSigs: List<String>,
        val forward: Boolean,
        val startedMs: Long,
        val runnable: Runnable,
        @Volatile var completed: Boolean = false,
    )

    private fun onViewScrolled(event: AccessibilityEvent) {
        val now = SystemClock.elapsedRealtime()
        val pending = pendingAutoScroll
        if (pending != null && !pending.completed && (pending.scrollerWindowId < 0 || event.windowId == pending.scrollerWindowId)) {
            navHandler?.let { handler ->
                handler.removeCallbacks(pending.runnable)
                handler.postDelayed(pending.runnable, AUTO_SCROLL_SETTLE_AFTER_EVENT_MS)
            }
            return
        }
        if (now < suppressScrollAnnouncementUntil) return
        if (
            event.windowId == lastAutoScrollWindowId &&
            now - lastAutoScrollFinishedAt < AUTO_SCROLL_POST_SUPPRESS_MS
        ) {
            return
        }

        val mode = GesturePrefs.scrollAnnounceMode(this)
        if (mode == GesturePrefs.SCROLL_ANNOUNCE_NONE || !GesturePrefs.speakScrollProgress(this)) return

        val from = event.fromIndex
        val to = event.toIndex
        val count = event.itemCount
        val hasIndexedRange = count > 0 && from >= 0 && to >= from
        val scrolledForward = inferScrollDirection(event, from, to)

        val sig = "${event.windowId}:${event.className}:$from:$to:$count:$scrolledForward"
        if (!hasIndexedRange && scrolledForward == null) return
        if (sig == lastScrolledSig && now - lastScrolledAnnouncedAt < SCROLL_DEDUPE_MS) return
        lastScrolledSig = sig

        val handler = navHandler ?: return
        val rangeText = if (hasIndexedRange) {
            if (from == to || to + 1 > count) {
                localizedFormat(R.string.reader_scroll_showing_single, from + 1, count)
            } else {
                localizedFormat(R.string.reader_scroll_showing_range, from + 1, to + 1, count)
            }
        } else {
            null
        }
        val sourceSnapshot = sourceOf(event)
        val windowId = event.windowId

        // Leading-edge live throttle while fingers are dragging: speak immediately on interval
        // without continually cancelling the announcement until finger lift.
        val sinceAttempt = now - lastScrollAnnouncementAttemptAt
        if (mode != GesturePrefs.SCROLL_ANNOUNCE_RANGE && sinceAttempt >= SCROLL_LIVE_MIN_INTERVAL_MS) {
            pendingScrollAnnouncement?.let { handler.removeCallbacks(it) }
            pendingScrollAnnouncement = null
            lastScrollAnnouncementAttemptAt = now
            handler.post {
                announceScrolledState(mode, windowId, sourceSnapshot, scrolledForward, rangeText)
            }
            return
        }

        pendingScrollAnnouncement?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingScrollAnnouncement = null
            lastScrollAnnouncementAttemptAt = SystemClock.elapsedRealtime()
            announceScrolledState(mode, windowId, sourceSnapshot, scrolledForward, rangeText)
        }
        pendingScrollAnnouncement = runnable
        val delay = if (mode == GesturePrefs.SCROLL_ANNOUNCE_RANGE) {
            SCROLL_ANNOUNCE_DELAY_MS
        } else if (touchInteractionActive) {
            (SCROLL_LIVE_MIN_INTERVAL_MS - sinceAttempt).coerceIn(20L, SCROLL_ANNOUNCE_TRAILING_MS)
        } else {
            SCROLL_ANNOUNCE_TRAILING_MS
        }
        handler.postDelayed(runnable, delay)
    }

    private fun inferScrollDirection(event: AccessibilityEvent, from: Int, to: Int): Boolean? {
        var forward: Boolean? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dy = event.scrollDeltaY
            val dx = event.scrollDeltaX
            if (dy != Int.MIN_VALUE && dy != 0) {
                forward = dy > 0
            } else if (dx != Int.MIN_VALUE && dx != 0) {
                forward = dx > 0
            }
        }
        val sameWindow = event.windowId == lastScrollTrackWindowId
        if (forward == null && sameWindow && from >= 0 && lastScrollTrackFrom >= 0) {
            forward = when {
                from != lastScrollTrackFrom -> from > lastScrollTrackFrom
                to >= 0 && lastScrollTrackTo >= 0 && to != lastScrollTrackTo -> to > lastScrollTrackTo
                else -> null
            }
        }
        if (forward == null && SystemClock.elapsedRealtime() - lastGestureScrollAt < 900L) {
            forward = lastGestureScrollForward
        }
        if (from >= 0 && to >= from) {
            lastScrollTrackWindowId = event.windowId
            lastScrollTrackFrom = from
            lastScrollTrackTo = to
        } else if (!sameWindow) {
            lastScrollTrackWindowId = event.windowId
            lastScrollTrackFrom = -1
            lastScrollTrackTo = -1
            lastScrollVisibleSigs = emptyList()
        }
        return forward
    }

    private fun announceScrolledState(
        mode: String,
        windowId: Int,
        sourceNode: AccessibilityNodeInfo?,
        scrolledForward: Boolean?,
        rangeText: String?,
    ) {
        val now = SystemClock.elapsedRealtime()
        lastScrolledAnnouncedAt = now
        if (now < suppressScrollAnnouncementUntil || pendingAutoScroll != null) return
        if (touchExploringActive || (now - lastTouchEndAt < 160L && lastHoveredNode != null)) {
            DiagnosticLog.detailed("scrollFocusItem skipped (touch explore active)")
            return
        }
        val activeFocus = currentFocused()
        if (activeFocus != null && (activeFocus.isEditable || safeWindowOf(activeFocus)?.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD)) {
            DiagnosticLog.detailed("scrollFocusItem skipped (editable/IME focus active)")
            return
        }

        val wantFocused = mode == GesturePrefs.SCROLL_ANNOUNCE_FOCUSED || mode == GesturePrefs.SCROLL_ANNOUNCE_BOTH
        if (wantFocused) {
            val container = resolveScrolledContainer(sourceNode, windowId)
            val chosen = container?.let { pickLeadingScrolledItem(it, windowId, scrolledForward) }
            if (chosen != null) {
                val chosenSig = nodeSignature(chosen)
                val label = describeNode(chosen)
                if (label.isNotBlank() && (chosenSig != lastScrollSpokenSig || now - lastScrolledAnnouncedAt > SCROLL_DEDUPE_MS * 2)) {
                    lastScrollSpokenSig = chosenSig
                    recordPreSpoken(chosen)
                    val moved = try {
                        chosen.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                    } catch (_: Throwable) {
                        false
                    }
                    lastDynamicNode = chosen
                    lastDynamicText = label
                    lastDynamicAt = SystemClock.elapsedRealtime()
                    val spoken = if (mode == GesturePrefs.SCROLL_ANNOUNCE_BOTH && !rangeText.isNullOrBlank()) {
                        "$label, $rangeText"
                    } else {
                        label
                    }
                    DiagnosticLog.detailed("scrollFocusItem forward=$scrolledForward focus=$moved win=$windowId ${nodeDiag(chosen)}")
                    say(spoken)
                    return
                }
            }
        }

        if ((mode == GesturePrefs.SCROLL_ANNOUNCE_RANGE || mode == GesturePrefs.SCROLL_ANNOUNCE_BOTH) && !rangeText.isNullOrBlank()) {
            DiagnosticLog.detailed("scrollProgress win=$windowId $rangeText")
            utterQueued(rangeText)
        }
    }

    private fun resolveScrolledContainer(
        sourceNode: AccessibilityNodeInfo?,
        windowId: Int,
    ): AccessibilityNodeInfo? {
        if (sourceNode != null) {
            try {
                sourceNode.refresh()
                if (sourceNode.isVisibleToUser && sourceNode.childCount > 0) return sourceNode
            } catch (_: Throwable) {
            }
        }
        val winRoot = safeWindows().firstOrNull { it.id == windowId }?.root ?: return null
        val anchor = currentFocused()
        return findScrollContainerFor(anchor, "SCROLL_UP", scrollCandidatesFor("SCROLL_UP"), listOfNotNull(safeWindowOf(winRoot)))
            ?: winRoot
    }

    private fun pickLeadingScrolledItem(
        container: AccessibilityNodeInfo,
        windowId: Int,
        scrolledForward: Boolean?,
    ): AccessibilityNodeInfo? {
        val visibleItems = collectSubtreeItems(container)
        if (visibleItems.isEmpty()) return null
        val visibleSigs = visibleItems.map { nodeSignature(it) }
        val prior = if (lastScrollTrackWindowId == windowId) lastScrollVisibleSigs.toHashSet() else emptySet()
        lastScrollTrackWindowId = windowId
        lastScrollVisibleSigs = visibleSigs

        val chosen = when {
            prior.isNotEmpty() && scrolledForward == true ->
                visibleItems.firstOrNull { nodeSignature(it) !in prior }
                    ?: visibleItems.lastOrNull()
            prior.isNotEmpty() && scrolledForward == false ->
                visibleItems.lastOrNull { nodeSignature(it) !in prior }
                    ?: visibleItems.firstOrNull()
            scrolledForward == true ->
                visibleItems.lastOrNull()
            scrolledForward == false ->
                visibleItems.firstOrNull()
            else ->
                visibleItems.firstOrNull { it.isAccessibilityFocused } ?: visibleItems.firstOrNull()
        }
        return chosen
    }

    private fun localizedFormat(resId: Int, vararg args: Any): String =
        LocaleHelper.localizedContext(this).getString(resId, *args)

    private fun onAnnouncementOrNotification(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val mode = GesturePrefs.notificationSpeechMode(this)
            val locked = isDeviceLocked()
            if (!NotificationHelper.shouldSpeakNotification(mode, locked)) {
                DiagnosticLog.detailed("notification skipped mode=$mode locked=$locked pkg=${pkg ?: "?"}")
                return
            }
            val notif = try {
                event.parcelableData as? android.app.Notification
            } catch (_: Throwable) {
                null
            }
            val parcelTitle = notif?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            val parcelText = notif?.extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString()
                ?: notif?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
            val appLabel = resolveAppLabel(pkg)
            val formatted = NotificationHelper.formatNotificationText(
                appLabel = appLabel,
                parcelTitle = parcelTitle,
                parcelText = parcelText,
                eventTexts = event.text.map { it.toString() },
                speakSource = GesturePrefs.speakNotificationSource(this),
            )
            if (formatted.isBlank()) return
            DiagnosticLog.detailed("notificationStateChanged pkg=${pkg ?: "?"} src=${GesturePrefs.speakNotificationSource(this)} len=${formatted.length}")
            utterQueued(limit(formatted))
            return
        }
        val text = event.text.joinToString(" ").trim()
        if (text.isBlank()) return
        DiagnosticLog.detailed("${eventName(event.eventType)} pkg=${pkg ?: "?"} len=${text.length}")
        utterQueued(limit(text))
    }

    private fun resolveAppLabel(pkg: String?): String? {
        if (pkg.isNullOrBlank()) return null
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info)?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun announceScreenWakeStatus() {
        val statusIntent = try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        val level = statusIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = statusIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val chargeState = statusIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = chargeState == BatteryManager.BATTERY_STATUS_CHARGING ||
            chargeState == BatteryManager.BATTERY_STATUS_FULL
        val announcement = ScreenWakeHelper.buildWakeAnnouncement(
            timeText = clockText(),
            batteryPercent = pct,
            isCharging = isCharging,
            isDeviceLocked = isDeviceLocked(),
            timeMode = GesturePrefs.announceTimeOnScreenWake(this),
            batteryMode = GesturePrefs.announceBatteryOnScreenWake(this),
            batteryLabel = BATTERY,
            chargingLabel = str(R.string.reader_charging),
        )
        if (!announcement.isNullOrBlank()) {
            DiagnosticLog.info("screenWake announcement len=${announcement.length} charging=$isCharging")
            utterQueued(limit(announcement))
        }
    }

    private fun speakTargetImmediately(
        target: AccessibilityNodeInfo,
        label: String,
        focusSucceeded: Boolean,
        forceSpeak: Boolean = false,
    ) {
        val now = SystemClock.elapsedRealtime()
        lastDynamicNode = target
        lastDynamicText = label
        lastDynamicAt = now
        if (focusSucceeded && label.isNotBlank()) {
            recordPreSpoken(target, now)
        }
        if (forceSpeak) say(label) else speak(label)
    }

    private fun onFocusLanded(event: AccessibilityEvent) {
        val node = sourceOf(event) ?: return

        if (shouldSilenceStatusBarItem(node)) {
            Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> status bar, silent")
            return
        }

        if (consumePreSpoken(node)) {
            DiagnosticLog.detailed("a11yFocus (pre-spoken) " + nodeDiag(node))
            return
        }

        val stillFocused = try {
            node.refresh() && node.isAccessibilityFocused
        } catch (_: Throwable) {
            true
        }
        if (!stillFocused) {
            DiagnosticLog.detailed("a11yFocus skipped stale " + nodeDiag(node))
            return
        }

        val label = describeNode(node)
        lastDynamicNode = node
        lastDynamicText = label
        lastDynamicAt = SystemClock.elapsedRealtime()
        rememberWindowFocus(node)
        Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> " + label)
        DiagnosticLog.detailed("a11yFocus " + nodeDiag(node))
        speak(label)
    }

    private fun isDeviceLocked(windows: List<AccessibilityWindowInfo> = safeWindows()): Boolean = try {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        val keyguard = km.isKeyguardLocked
        if (!keyguard) return false
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val interactive = pm?.isInteractive != false
        if (!interactive) return true
        if (screenUnlocked) return false
        if (SystemClock.elapsedRealtime() - lastUnlockedAt < UNLOCK_SETTLE_MS) return false
        val appActive = windows.any {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused)
        }
        val locked = !appActive
        DiagnosticLog.detailed(
            "lockCheck locked=$locked keyguard=$keyguard interactive=$interactive unlocked=$screenUnlocked appActive=$appActive",
        )
        locked
    } catch (_: Throwable) {
        false
    }

    private fun onWindow(event: AccessibilityEvent) {
        val node = sourceOf(event)
        val pkg = event.packageName?.toString()
        val windows = safeWindows()
        val eventAgeMs = (SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0L)
        if (event.windowId >= 0 && activeWindowId >= 0 && event.windowId != activeWindowId) {
            val eventWin = windows.firstOrNull { it.id == event.windowId }
            val stillActive = eventWin != null && (eventWin.isActive || eventWin.isFocused)
            if (!stillActive && (node == null || eventAgeMs > STALE_WINDOW_EVENT_MS)) {
                DiagnosticLog.detailed(
                    "windowStateChanged skipped stale win=${event.windowId} active=$activeWindowId age=${eventAgeMs}ms hasRoot=${node != null}",
                )
                return
            }
        }
        if (node != null && event.windowId >= 0 && pkg != packageName) {
            activeWindowId = event.windowId
            activeWindowPkg = pkg
        } else if (node != null && event.windowId >= 0) {
            activeWindowId = event.windowId
            activeWindowPkg = pkg
        }
        if ((pkg == "com.android.systemui" || pkg == null) && isDeviceLocked(windows)) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastLockedNoticeAt >= LOCK_ANNOUNCE_COOLDOWN_MS) {
                lastLockedNoticeAt = now
                val lockText = str(R.string.reader_screen_locked)
                DiagnosticLog.info("window lock-screen masked pkg=${pkg ?: "?"} win=${event.windowId}")
                speak(lockText)
            }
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
            if (node != null && !dialog && event.windowId >= 0) {
                if (pkg != null && pkg != packageName) {
                    pendingEmptyAppWindowId = event.windowId
                    pendingEmptyAppWindowAt = SystemClock.elapsedRealtime()
                }
                scheduleRestoreWindowFocus(event.windowId, pkg)
            }
            return
        }
        Log.i(TAG, "event windowStateChanged [" + (node?.let { classNameOf(it) } ?: "none") + "] -> " + text)
        DiagnosticLog.info(
            "window pkg=${pkg ?: "?"} win=${event.windowId} dialog=$dialog cls=${node?.let { classNameOf(it) } ?: "none"}",
        )
        speak(text)
        if (node != null && !dialog && event.windowId >= 0) {
            if (pkg != null && pkg != packageName) {
                pendingEmptyAppWindowId = event.windowId
                pendingEmptyAppWindowAt = SystemClock.elapsedRealtime()
            }
            scheduleRestoreWindowFocus(event.windowId, pkg)
        }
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
        if (SystemClock.elapsedRealtime() < ignoreSystemGesturesUntil) {
            DiagnosticLog.detailed("system gesture id=$gestureId ignored (self-dispatch active)")
            return true
        }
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
    private fun dispatchGestureCommand(commandId: String): Boolean {
        val handler = navHandler ?: return false
        val posted = handler.post { runNvdaCommand(commandId) }
        if (!posted) {
            return runNvdaCommand(commandId)
        }
        return true
    }

    private fun runNvdaCommand(commandId: String): Boolean {
        if (!Python.isStarted() && !DeviceStorage.ensurePythonStarted(this)) {
            val handledDirect = performGestureAction(commandId)
            DiagnosticLog.detailed("directBoot command($commandId) -> $handledDirect (Python deferred)")
            return handledDirect
        }
        val started = SystemClock.elapsedRealtime()
        return try {
            val result = Python.getInstance().getModule("reader")
                .callAttr("run_command", commandId)
                .toString()
            DiagnosticLog.detailed("py run_command($commandId) -> $result in ${SystemClock.elapsedRealtime() - started}ms")
            result == "ok"
        } catch (t: Throwable) {
            Log.e(TAG, "run_command failed: " + commandId, t)
            DiagnosticLog.add("py run_command($commandId) error: ${t.javaClass.simpleName}")
            performGestureAction(commandId)
        }
    }

    /** Called by ReaderBridge from Python, on the navigation thread or gesture callback. */
    fun runCommand(actionId: String): Boolean = performGestureAction(actionId)

    private fun performGestureAction(actionId: String): Boolean {
        val handler = navHandler ?: return false
        if (Looper.myLooper() == handler.looper) {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                runGestureAction(actionId)
            } catch (t: Throwable) {
                Log.e(TAG, "gesture action failed: " + actionId, t)
                DiagnosticLog.add("gesture action failed: $actionId ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                val workMs = SystemClock.elapsedRealtime() - startedAt
                DiagnosticLog.detailed("navAction $actionId wait=0ms work=${workMs}ms")
            }
            return true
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
                requestInteractiveWindows()
                say(
                    str(
                        if (nextLayout == GesturePrefs.LAYOUT_NVDA) R.string.nvda_touch_layout_nvda
                        else R.string.nvda_touch_layout_talkback,
                    ),
                )
            }
            "TOGGLE_SLOW_SCROLL_FORWARD" -> toggleSlowScroll(forward = true)
            "TOGGLE_SLOW_SCROLL_BACKWARD" -> toggleSlowScroll(forward = false)
            "OPEN_NVDA_MENU" -> openNvdaMenu()
            "ENABLE_PASS_THROUGH" -> enablePassthrough()
            "TOGGLE_SCREEN_CURTAIN" -> toggleScreenCurtain()
            "OCR_CURRENT_ITEM" -> runOcr(focusedOnly = true)
            "OCR_SCREEN" -> runOcr(focusedOnly = false)
            "INSPECT_UI_TREE" -> inspectUiTree()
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
            "EXPORT_LOG" -> {
                logEventCountsSummary()
                say(DiagnosticLog.exportToDownloads(this))
            }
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
            DiagnosticLog.detailed("performOnFocus action=$action skipped: no focused node")
            say(NO_ELEMENT)
            return
        }
        val done = try {
            node.performAction(action)
        } catch (t: Throwable) {
            Log.w(TAG, "action " + action + " failed", t)
            false
        }
        DiagnosticLog.detailed("performOnFocus action=$action done=$done ${nodeDiag(node)}")
        if (!done) say(NO_ELEMENT)
    }

    private fun focusItem(index: Int) {
        val windows = orderedWindows()
        val appItems = collectBandItems(windows, 1)
        val items = if (appItems.isNotEmpty()) appItems else collectItems(windows)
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

    /**
     * Directional scroll candidates aligned with TalkBack's viewport-push model:
     * two-finger swipe UP ("SCROLL_UP") advances downward (SCROLL_DOWN / PAGE_DOWN / SCROLL_FORWARD).
     */
    private fun scrollCandidatesFor(actionId: String): List<Int> = when (actionId) {
        "SCROLL_UP" -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id)
            }
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        "SCROLL_DOWN" -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id)
            }
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        }
        "SCROLL_LEFT" -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id)
            }
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        "SCROLL_RIGHT" -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id)
            }
            add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id)
            add(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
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

    private fun isVerticalScrollCommand(actionId: String): Boolean =
        actionId == "SCROLL_UP" || actionId == "SCROLL_DOWN"

    private fun isHorizontalScrollCommand(actionId: String): Boolean =
        actionId == "SCROLL_LEFT" || actionId == "SCROLL_RIGHT"

    private fun isHorizontalPager(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString().orEmpty()
        if (
            cls.contains("ViewPager") ||
            cls.contains("Workspace") ||
            cls.contains("PagedView") ||
            cls.contains("HorizontalScrollView")
        ) {
            return true
        }
        val info = node.collectionInfo ?: return false
        return info.rowCount <= 1 && info.columnCount > 1
    }

    private fun isForwardScrollCommand(actionId: String): Boolean =
        actionId == "SCROLL_UP" || actionId == "SCROLL_LEFT" || actionId == "SCROLL_FORWARD"

    private fun swipeDirectionForCommand(actionId: String, container: AccessibilityNodeInfo?): String? = when (actionId) {
        "SCROLL_UP", "SCROLL_DOWN", "SCROLL_LEFT", "SCROLL_RIGHT" -> actionId
        "SCROLL_FORWARD" -> if (container != null && isHorizontalPager(container)) "SCROLL_LEFT" else "SCROLL_UP"
        "SCROLL_BACK" -> if (container != null && isHorizontalPager(container)) "SCROLL_RIGHT" else "SCROLL_DOWN"
        else -> null
    }

    private fun toggleSlowScroll(forward: Boolean) {
        if (slowScrollActive && slowScrollForward == forward) {
            stopSlowScroll(announce = true)
            return
        }
        stopSlowScroll(announce = false)
        val windows = orderedWindows()
        val anchor = currentFocused(windows) ?: collectBandItems(windows, 1).firstOrNull()
        val cmd = if (forward) "SCROLL_FORWARD" else "SCROLL_BACK"
        val container = findScrollContainerFor(anchor, cmd, scrollCandidatesFor(cmd), windows)
        if (container == null) {
            if (hasScrollableOnSameAxisAtBoundary(anchor, cmd, windows)) {
                hitScrollBoundary(forward)
            } else {
                say(NO_SCROLL)
            }
            return
        }
        slowScrollActive = true
        slowScrollForward = forward
        slowScrollWindowId = safeWindowOf(container)?.id ?: -1
        lastGestureScrollForward = forward
        lastGestureScrollAt = SystemClock.elapsedRealtime()
        say(str(R.string.reader_slow_scroll_start))
        scheduleSlowScrollStep(SLOW_SCROLL_INITIAL_DELAY_MS)
    }

    private fun stopSlowScroll(announce: Boolean) {
        val wasActive = slowScrollActive
        slowScrollActive = false
        slowScrollWindowId = -1
        slowScrollRunnable?.let { navHandler?.removeCallbacks(it) }
        slowScrollRunnable = null
        if (wasActive && announce) {
            DiagnosticLog.detailed("slowScroll stopped")
            say(str(R.string.reader_slow_scroll_stop))
        }
    }

    private fun scheduleSlowScrollStep(delayMs: Long) {
        if (!slowScrollActive) return
        val handler = navHandler ?: return
        slowScrollRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable { stepSlowScroll() }
        slowScrollRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun stepSlowScroll() {
        if (!slowScrollActive) return
        val forward = slowScrollForward
        val cmd = if (forward) "SCROLL_FORWARD" else "SCROLL_BACK"
        val windows = orderedWindows()
        val anchor = currentFocused(windows) ?: collectBandItems(windows, 1).firstOrNull()
        val container = findScrollContainerFor(anchor, cmd, scrollCandidatesFor(cmd), windows)
        val currentWinId = container?.let { safeWindowOf(it)?.id ?: -1 } ?: -1
        if (container == null || (slowScrollWindowId >= 0 && currentWinId >= 0 && currentWinId != slowScrollWindowId)) {
            if (container == null && hasScrollableOnSameAxisAtBoundary(anchor, cmd, windows)) {
                hitScrollBoundary(forward)
            }
            stopSlowScroll(announce = false)
            return
        }
        lastGestureScrollForward = forward
        lastGestureScrollAt = SystemClock.elapsedRealtime()
        val bounds = Rect().also { container.getBoundsInScreen(it) }
        val swipeDir = swipeDirectionForCommand(cmd, container)
        val stepped = if (swipeDir != null && canDispatchBoundsSwipe(bounds)) {
            dispatchScrollSwipe(swipeDir, bounds, SLOW_SCROLL_FRACTION, SCROLL_STAGE_MS)
        } else {
            val action = availableAutoScrollAction(container, forward)
            action != null && try { container.performAction(action) } catch (_: Throwable) { false }
        }
        if (!stepped) {
            stopSlowScroll(announce = false)
            return
        }
        scheduleSlowScrollStep(SLOW_SCROLL_INTERVAL_MS)
    }

    private fun hitScrollBoundary(forward: Boolean) {
        WaveEffects.playBoundaryTick(forward)
        say(NO_SCROLL)
    }

    private fun scroll(actionId: String) {
        if (slowScrollActive) stopSlowScroll(announce = false)
        val forward = isForwardScrollCommand(actionId)
        lastGestureScrollForward = forward
        lastGestureScrollAt = SystemClock.elapsedRealtime()

        val candidates = scrollCandidatesFor(actionId)
        val windows = orderedWindows()
        val anchor = currentFocused(windows) ?: collectBandItems(windows, 1).firstOrNull()
        val container = findScrollContainerFor(anchor, actionId, candidates, windows)
        var done = false
        var chosenAction = 0
        val actionIdList = if (container != null) {
            try {
                container.actionList.map { it.id }
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val containerActions = if (actionIdList.isNotEmpty()) {
            actionIdList.joinToString(",")
        } else {
            "none"
        }

        if (container == null && hasScrollableOnSameAxisAtBoundary(anchor, actionId, windows)) {
            DiagnosticLog.add(
                "scroll $actionId atBoundary=true anchor=${anchor?.let { nodeDiag(it) } ?: "none"}",
            )
            hitScrollBoundary(forward)
            return
        }

        val supportsGestureFallback = isVerticalScrollCommand(actionId) || isHorizontalScrollCommand(actionId)
        val stageMode = GesturePrefs.scrollStepMode(this) == GesturePrefs.SCROLL_STEP_STAGE
        if (container != null) {
            val containerBounds = Rect().also { container.getBoundsInScreen(it) }
            val stageDir = if (stageMode) swipeDirectionForCommand(actionId, container) else null
            if (stageDir != null && canDispatchBoundsSwipe(containerBounds)) {
                done = dispatchScrollSwipe(stageDir, containerBounds, SCROLL_STAGE_FRACTION, SCROLL_STAGE_MS)
                if (done) {
                    DiagnosticLog.add(
                        "scroll $actionId stageSwipe=true container=${nodeDiag(container)} actions=[$containerActions]",
                    )
                    return
                }
            }
            val advertisedCandidates = candidates.filter { it in actionIdList }
            val toTry = when {
                advertisedCandidates.isNotEmpty() -> advertisedCandidates
                !supportsGestureFallback -> candidates
                else -> emptyList()
            }
            for (action in toTry) {
                val ok = try {
                    container.performAction(action)
                } catch (t: Throwable) {
                    false
                }
                DiagnosticLog.detailed("scrollTry cmd=$actionId act=$action ok=$ok ${nodeDiag(container)}")
                if (ok) {
                    chosenAction = action
                    done = true
                    break
                }
            }
        }
        if (!done && supportsGestureFallback) {
            val bounds = container?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
            val fraction = if (stageMode && container != null) SCROLL_STAGE_FRACTION else 0.56f
            val duration = if (stageMode && container != null) SCROLL_STAGE_MS else SCROLL_SWIPE_MS
            val dispatched = dispatchScrollSwipe(actionId, bounds, fraction, duration)
            done = dispatched
            DiagnosticLog.add(
                "scroll $actionId gestureFallback=$dispatched afterAction=$chosenAction anchor=${anchor?.let { nodeDiag(it) } ?: "none"} candidate=${container?.let { nodeDiag(it) } ?: "none"} actions=[$containerActions]",
            )
        } else {
            Log.i(TAG, "scroll " + actionId + " [" + (container?.let { classNameOf(it) } ?: "none") + "] done=" + done)
            DiagnosticLog.add(
                "scroll $actionId done=$done act=$chosenAction container=${container?.let { nodeDiag(it) } ?: "none"} actions=[$containerActions]",
            )
        }
        if (!done) say(NO_SCROLL)
    }

    private fun canDispatchBoundsSwipe(bounds: Rect): Boolean =
        bounds.width() >= 120 && bounds.height() >= 120

    /**
     * Dispatch a controlled touch drag, scoped to [bounds] when available (or full display when
     * driving desktop surfaces such as Nova Launcher -> app drawer). Uses API 30+ passthrough so
     * TouchExplorer does not intercept the injected drag.
     */
    private fun dispatchScrollSwipe(
        actionId: String,
        bounds: Rect? = null,
        fraction: Float = 0.56f,
        durationMs: Long = SCROLL_SWIPE_MS,
    ): Boolean {
        val dm = resources.displayMetrics
        val dw = dm.widthPixels.toFloat().coerceAtLeast(100f)
        val dh = dm.heightPixels.toFloat().coerceAtLeast(100f)
        val rect = if (bounds != null && canDispatchBoundsSwipe(bounds)) {
            Rect(
                bounds.left.coerceIn(0, dm.widthPixels - 1),
                bounds.top.coerceIn(0, dm.heightPixels - 1),
                bounds.right.coerceIn(1, dm.widthPixels),
                bounds.bottom.coerceIn(1, dm.heightPixels),
            )
        } else {
            Rect(0, 0, dw.toInt(), dh.toInt())
        }
        if (!canDispatchBoundsSwipe(rect)) return false

        val cx = rect.exactCenterX()
        val cy = rect.exactCenterY()
        val spanY = (rect.height() * fraction.coerceIn(0.18f, 0.72f))
        val spanX = (rect.width() * fraction.coerceIn(0.18f, 0.72f))
        val minY = rect.top + rect.height() * 0.12f
        val maxY = rect.bottom - rect.height() * 0.12f
        val minX = rect.left + rect.width() * 0.12f
        val maxX = rect.right - rect.width() * 0.12f

        val (x1, y1, x2, y2) = when (actionId) {
            "SCROLL_UP" -> floatArrayOf(
                cx,
                (cy + spanY * 0.5f).coerceIn(minY, maxY),
                cx,
                (cy - spanY * 0.5f).coerceIn(minY, maxY),
            )
            "SCROLL_DOWN" -> floatArrayOf(
                cx,
                (cy - spanY * 0.5f).coerceIn(minY, maxY),
                cx,
                (cy + spanY * 0.5f).coerceIn(minY, maxY),
            )
            "SCROLL_LEFT" -> floatArrayOf(
                (cx + spanX * 0.5f).coerceIn(minX, maxX),
                cy,
                (cx - spanX * 0.5f).coerceIn(minX, maxX),
                cy,
            )
            "SCROLL_RIGHT" -> floatArrayOf(
                (cx - spanX * 0.5f).coerceIn(minX, maxX),
                cy,
                (cx + spanX * 0.5f).coerceIn(minX, maxX),
                cy,
            )
            else -> return false
        }
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        ignoreSystemGesturesUntil = SystemClock.elapsedRealtime() + durationMs + 180L
        armSwipePassthrough(durationMs)
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                clearSwipePassthrough()
                DiagnosticLog.detailed("dispatchGesture $actionId onCompleted (${x1.toInt()},${y1.toInt()})->(${x2.toInt()},${y2.toInt()})")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                clearSwipePassthrough()
                DiagnosticLog.add("dispatchGesture $actionId onCancelled (${x1.toInt()},${y1.toInt()})->(${x2.toInt()},${y2.toInt()})")
            }
        }
        val dispatched = try {
            dispatchGesture(gesture, callback, mainHandler)
        } catch (t: Throwable) {
            clearSwipePassthrough()
            DiagnosticLog.add("dispatchGesture $actionId error: ${t.javaClass.simpleName}")
            false
        }
        if (!dispatched) clearSwipePassthrough()
        return dispatched
    }

    private fun armSwipePassthrough(durationMs: Long = SCROLL_SWIPE_MS) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || passthroughArmed) return
        try {
            val metrics = resources.displayMetrics
            val fullDisplay = Region(0, 0, metrics.widthPixels, metrics.heightPixels)
            setTouchExplorationPassthroughRegion(Display.DEFAULT_DISPLAY, fullDisplay)
            setGestureDetectionPassthroughRegion(Display.DEFAULT_DISPLAY, fullDisplay)
            swipePassthroughActive = true
            mainHandler.removeCallbacks(swipePassthroughCleanupRunnable)
            mainHandler.postDelayed(swipePassthroughCleanupRunnable, durationMs + 350L)
        } catch (t: Throwable) {
            swipePassthroughActive = false
            DiagnosticLog.detailed("armSwipePassthrough failed: ${t.javaClass.simpleName}")
        }
    }

    private fun clearSwipePassthrough() {
        mainHandler.removeCallbacks(swipePassthroughCleanupRunnable)
        if (!swipePassthroughActive) return
        swipePassthroughActive = false
        if (passthroughArmed || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val empty = Region()
            setTouchExplorationPassthroughRegion(Display.DEFAULT_DISPLAY, empty)
            setGestureDetectionPassthroughRegion(Display.DEFAULT_DISPLAY, empty)
        } catch (_: Throwable) {
        }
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

    private fun inspectUiTree() {
        UiTreeInspector.inspectAsync(
            windowsProvider = { orderedWindows() },
            onFinished = { summary ->
                if (summary == null) {
                    say(str(R.string.tree_inspect_busy))
                } else {
                    say(localizedFormat(R.string.tree_inspect_saved, summary.nodeCount, summary.windowCount))
                }
            },
        )
    }

    private fun runOcr(focusedOnly: Boolean) {
        val ctrl = ocrController ?: run {
            say(str(R.string.ocr_unavailable))
            return
        }
        val focused = currentFocused()
        val cropBounds = if (focusedOnly) {
            if (focused == null) {
                say(NO_ELEMENT)
                return
            }
            Rect().also { focused.getBoundsInScreen(it) }.takeIf { it.width() >= 4 && it.height() >= 4 }
        } else {
            null
        }
        val targetWinId = focused?.let { safeWindowOf(it)?.id } ?: activeWindowId
        ctrl.recognizeScreenOrRegion(screenCurtain, targetWinId, cropBounds) { resultText ->
            say(resultText)
        }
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
        if (focused != null &&
            (focused.isEditable || NodeTextHelper.isWebViewClassName(focused.className)) &&
            nativeMask != 0 &&
            (focused.movementGranularities and nativeMask) != 0
        ) {
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY
            } else {
                AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
            }
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, nativeMask)
                putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, false)
            }
            // Stamp before performAction so synchronous selectionChanged events never cut off onTextTraversed.
            lastGranularityStepAt = System.currentTimeMillis()
            val stepped = try {
                focused.performAction(action, args)
            } catch (_: Throwable) {
                false
            }
            if (stepped) return
        }

        if (focused != null && !focused.isEditable) {
            val nodeTextLabel = describeNode(focused)
            if (nodeTextLabel.isNotBlank()) {
                val nodeKey = nodeSignature(focused)
                val span = logicalGranularity.step(nodeKey, nodeTextLabel, unit, forward)
                if (span != null) {
                    DiagnosticLog.detailed("granularity logical [$unit forward=$forward] len=${span.text.length}")
                    if ((unit == "characters" || unit == "character") && span.text.isNotEmpty()) {
                        speakCharacter(span.text)
                    } else {
                        say(limit(span.text))
                    }
                    return
                }
            }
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
            if (pyUnit == "character" && result.isNotEmpty()) {
                speakCharacter(result)
            } else {
                say(result)
            }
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

    private fun speakCharacter(text: String) {
        if (text.isEmpty()) return
        lastSpoken = text
        if (!voiceFeedback) return
        try {
            speech?.stop()
        } catch (_: Throwable) {
        }
        if (!Python.isStarted()) {
            speech?.speak(text, flush = true)
            return
        }
        try {
            Python.getInstance().getModule("reader").callAttr("speak_character", text, true)
        } catch (t: Throwable) {
            Log.e(TAG, "speak_character failed", t)
            say(text)
        }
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

    private fun hitListBoundary(forward: Boolean, startedMs: Long, reason: String) {
        val elapsed = SystemClock.elapsedRealtime() - startedMs
        DiagnosticLog.detailed("moveFocus boundary forward=$forward reason=$reason total=${elapsed}ms")
        WaveEffects.playBoundaryTick(forward)
    }

    private fun safeWindowOf(node: AccessibilityNodeInfo): AccessibilityWindowInfo? = try {
        node.window
    } catch (_: Throwable) {
        null
    }

    private fun nodeSignature(node: AccessibilityNodeInfo): String {
        val label = describeNode(node)
        val cls = classNameOf(node)
        val vid = try { node.viewIdResourceName.orEmpty() } catch (_: Throwable) { "" }
        val ci = try { node.collectionItemInfo } catch (_: Throwable) { null }
        val rowCol = if (ci != null) "${ci.rowIndex}:${ci.columnIndex}" else ""
        return "$label|$cls|$vid|$rowCol"
    }

    private fun isDescendantOf(node: AccessibilityNodeInfo, ancestor: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < MAX_SEARCH_DEPTH) {
            if (cur == ancestor) return true
            cur = try { cur.parent } catch (_: Throwable) { null }
            depth++
        }
        return false
    }

    private fun findScrollableAncestors(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>()
        var cur: AccessibilityNodeInfo? = try { node.parent } catch (_: Throwable) { null }
        var climbed = 0
        while (cur != null && climbed < MAX_SCROLL_CLIMB) {
            if (cur.isScrollable) result.add(cur)
            cur = try { cur.parent } catch (_: Throwable) { null }
            climbed++
        }
        return result
    }

    private fun availableAutoScrollAction(node: AccessibilityNodeInfo, forward: Boolean): Int? {
        if (!node.isVisibleToUser) return null
        val actions = try { node.actionList.map { it.id } } catch (_: Throwable) { return null }
        val horizontal = isHorizontalPager(node)
        val wanted = if (forward) {
            if (horizontal) {
                listOf(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
                )
            } else {
                listOf(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
                )
            }
        } else {
            if (horizontal) {
                listOf(
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
                )
            } else {
                listOf(
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
                )
            }
        }
        return wanted.firstOrNull { it in actions }
    }

    private fun canAutoScrollDirection(node: AccessibilityNodeInfo, forward: Boolean): Boolean =
        availableAutoScrollAction(node, forward) != null

    private fun collectSubtreeItems(
        container: AccessibilityNodeInfo,
        filterBounds: Boolean = true,
    ): List<AccessibilityNodeInfo> {
        val raw = ArrayList<AccessibilityNodeInfo>()
        val budget = intArrayOf(0)
        val containerBounds = Rect().also { container.getBoundsInScreen(it) }
        val insideActionable = isActionable(container)
        for (index in 0 until container.childCount) {
            if (budget[0] >= MAX_NODES) break
            val child = try { container.getChild(index) } catch (_: Throwable) { null } ?: continue
            budget[0]++
            collect(child, raw, insideActionable, 1, budget)
        }
        if (!filterBounds || containerBounds.isEmpty) return raw
        val itemRect = Rect()
        val intersection = Rect()
        return raw.filter { item ->
            item.getBoundsInScreen(itemRect)
            if (itemRect.isEmpty) {
                true
            } else if (!intersection.setIntersect(containerBounds, itemRect)) {
                false
            } else {
                val minW = minOf(itemRect.width() / 3, 16).coerceAtLeast(1)
                val minH = minOf(itemRect.height() / 3, 16).coerceAtLeast(1)
                intersection.width() >= minW && intersection.height() >= minH
            }
        }
    }

    private fun collectBandItems(
        windows: List<AccessibilityWindowInfo>,
        band: Int,
    ): List<AccessibilityNodeInfo> {
        if (band == 0 && !GesturePrefs.readStatusBar(this)) return emptyList()
        var cacheKey = ""
        if (band == 1) {
            val sb = StringBuilder()
            sb.append(globalTreeVersion).append('|').append(GesturePrefs.readStatusBar(this))
            for (window in windows) {
                if (windowBand(window) != 1) continue
                val wid = window.id
                sb.append(';').append(wid).append(':').append(windowTreeVersions[wid] ?: 0L)
            }
            cacheKey = sb.toString()
            if (cacheKey == band1CacheKey && band1CacheItems.isNotEmpty()) {
                val sampleValid = try {
                    band1CacheItems.first().refresh()
                } catch (_: Throwable) {
                    false
                }
                if (sampleValid) {
                    DiagnosticLog.detailed("collectBand band=1 cacheHit items=${band1CacheItems.size} ms=0")
                    return band1CacheItems
                }
            }
        }
        val started = SystemClock.elapsedRealtime()
        val items = ArrayList<AccessibilityNodeInfo>()
        var visited = 0
        var matchedWindows = 0
        for (window in windows) {
            if (windowBand(window) != band) continue
            val root = window.root ?: continue
            matchedWindows++
            val budget = intArrayOf(0)
            collect(root, items, false, 0, budget)
            visited += budget[0]
        }
        if (band == 1 && cacheKey.isNotEmpty()) {
            band1CacheKey = cacheKey
            band1CacheItems = items
        }
        DiagnosticLog.detailed(
            "collectBand band=$band windows=$matchedWindows visited=$visited items=${items.size} ms=${SystemClock.elapsedRealtime() - started}",
        )
        return items
    }

    private fun focusChosenItem(
        target: AccessibilityNodeInfo,
        index1Based: Int,
        total: Int,
        forward: Boolean,
        started: Long,
        bandLabel: String,
    ) {
        val label = describeNode(target)
        if (label.isNotBlank()) {
            recordPreSpoken(target)
        }
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        if (bandLabel == "app") {
            rememberWindowFocus(target)
        }
        val elapsed = SystemClock.elapsedRealtime() - started
        Log.i(TAG, "move forward=" + forward + " [" + classNameOf(target) + "] -> " + label + " focus=" + moved)
        DiagnosticLog.detailed(
            "moveFocus forward=$forward band=$bandLabel $index1Based/$total focus=$moved total=${elapsed}ms ${nodeDiag(target)}",
        )
        speakTargetImmediately(target, label, moved, forceSpeak = true)
    }

    private fun cancelPendingAutoScroll() {
        autoScrollToken++
        pendingAutoScroll?.let { navHandler?.removeCallbacks(it.runnable) }
        pendingAutoScroll = null
    }

    /**
     * Navigate linearly with TalkBack-style container/list auto-scrolling:
     * - While inside a scrollable list, swipe NEXT at the bottom visible item (or PREVIOUS at
     *   the top visible item) scrolls the list first and lands on the newly revealed item (e.g.
     *   39 -> 40, or 30 -> 29) instead of jumping into toolbars, Navigation Bar, or Status Bar.
     * - Status Bar sits strictly before item 0 (< 0) and Navigation Bar strictly after all items.
     */
    private fun moveFocus(forward: Boolean) {
        val started = SystemClock.elapsedRealtime()
        cancelPendingAutoScroll()
        val windows = orderedWindows()
        val current = currentFocused(windows)
        val currentBand = current?.let { safeWindowOf(it)?.let { w -> windowBand(w) } } ?: -1

        if (current == null || currentBand == -1) {
            val appItems = collectBandItems(windows, 1)
            if (appItems.isNotEmpty()) {
                val rememberedIdx = findRememberedFocusIndex(windows, appItems)
                val targetIndex = if (rememberedIdx >= 0) {
                    rememberedIdx
                } else if (forward) {
                    0
                } else {
                    appItems.lastIndex
                }
                focusChosenItem(appItems[targetIndex], targetIndex + 1, appItems.size, forward, started, "app")
                return
            }
            val barItems = collectBandItems(windows, if (forward) 2 else 0)
            if (barItems.isNotEmpty()) {
                val targetIndex = if (forward) 0 else barItems.lastIndex
                focusChosenItem(barItems[targetIndex], targetIndex + 1, barItems.size, forward, started, "bar")
                return
            }
            hitListBoundary(forward, started, "empty")
            return
        }

        if (currentBand == 0) {
            val statusItems = collectBandItems(windows, 0)
            val idx = statusItems.indexOfFirst { it == current }
            val nextIdx = if (idx < 0) (if (forward) 0 else statusItems.lastIndex) else (if (forward) idx + 1 else idx - 1)
            if (nextIdx in statusItems.indices) {
                focusChosenItem(statusItems[nextIdx], nextIdx + 1, statusItems.size, forward, started, "status")
                return
            }
            if (forward) {
                val appItems = collectBandItems(windows, 1)
                if (appItems.isNotEmpty()) {
                    focusChosenItem(appItems.first(), 1, appItems.size, true, started, "app")
                    return
                }
                val navItems = collectBandItems(windows, 2)
                if (navItems.isNotEmpty()) {
                    focusChosenItem(navItems.first(), 1, navItems.size, true, started, "nav")
                    return
                }
            }
            hitListBoundary(forward, started, "status_boundary")
            return
        }

        if (currentBand == 2) {
            val navItems = collectBandItems(windows, 2)
            val idx = navItems.indexOfFirst { it == current }
            val nextIdx = if (idx < 0) (if (forward) 0 else navItems.lastIndex) else (if (forward) idx + 1 else idx - 1)
            if (nextIdx in navItems.indices) {
                focusChosenItem(navItems[nextIdx], nextIdx + 1, navItems.size, forward, started, "nav")
                return
            }
            if (!forward) {
                val appItems = collectBandItems(windows, 1)
                if (appItems.isNotEmpty()) {
                    focusChosenItem(appItems.last(), appItems.size, appItems.size, false, started, "app")
                    return
                }
                val statusItems = collectBandItems(windows, 0)
                if (statusItems.isNotEmpty()) {
                    focusChosenItem(statusItems.last(), statusItems.size, statusItems.size, false, started, "status")
                    return
                }
            }
            hitListBoundary(forward, started, "nav_boundary")
            return
        }

        // currentBand == 1: inside App / Panel / Overlay window.
        val appItems = collectBandItems(windows, 1)
        if (appItems.isEmpty()) {
            val fallbackBand = if (forward) 2 else 0
            val barItems = collectBandItems(windows, fallbackBand)
            if (barItems.isNotEmpty()) {
                val targetIndex = if (forward) 0 else barItems.lastIndex
                focusChosenItem(barItems[targetIndex], targetIndex + 1, barItems.size, forward, started, "bar")
            } else {
                hitListBoundary(forward, started, "empty_app")
            }
            return
        }

        val idx = appItems.indexOfFirst { it == current }
        val nextIdx = when {
            idx < 0 -> if (forward) 0 else appItems.lastIndex
            forward -> idx + 1
            else -> idx - 1
        }
        val nextCandidate = appItems.getOrNull(nextIdx)

        // Check innermost-to-outermost scrollable ancestors before leaving any scrollable list.
        val scrollers = findScrollableAncestors(current)
        for (scroller in scrollers) {
            val leavesScroller = nextCandidate == null || !isDescendantOf(nextCandidate, scroller)
            if (leavesScroller && canAutoScrollDirection(scroller, forward)) {
                if (beginAutoScrollForMove(scroller, current, forward, started)) return
            }
        }

        if (nextCandidate != null) {
            focusChosenItem(nextCandidate, nextIdx + 1, appItems.size, forward, started, "app")
            return
        }

        // Only enter Navigation Bar (> akhir) or Status Bar (< 0) once app items + scrollers are exhausted.
        val edgeBand = if (forward) 2 else 0
        val edgeItems = collectBandItems(windows, edgeBand)
        if (edgeItems.isNotEmpty()) {
            val edgeTarget = if (forward) edgeItems.first() else edgeItems.last()
            val edgePos = if (forward) 1 else edgeItems.size
            val bandName = if (forward) "nav" else "status"
            focusChosenItem(edgeTarget, edgePos, edgeItems.size, forward, started, bandName)
            return
        }
        hitListBoundary(forward, started, "end_of_list")
    }

    private fun beginAutoScrollForMove(
        scroller: AccessibilityNodeInfo,
        anchor: AccessibilityNodeInfo,
        forward: Boolean,
        startedMs: Long,
    ): Boolean {
        val action = availableAutoScrollAction(scroller, forward) ?: return false
        val handler = navHandler ?: return false
        val beforeItems = collectSubtreeItems(scroller)
        val beforeSigs = beforeItems.map { nodeSignature(it) }
        val anchorSig = nodeSignature(anchor)
        val scrollerWinId = safeWindowOf(scroller)?.id ?: -1

        suppressScrollAnnouncementUntil = SystemClock.elapsedRealtime() + AUTO_SCROLL_SUPPRESS_MS
        val token = ++autoScrollToken
        lateinit var pending: PendingAutoScroll
        val settleRunnable = Runnable { completeAutoScroll(pending) }
        pending = PendingAutoScroll(
            token = token,
            scroller = scroller,
            scrollerWindowId = scrollerWinId,
            anchor = anchor,
            anchorSig = anchorSig,
            beforeSigs = beforeSigs,
            forward = forward,
            startedMs = startedMs,
            runnable = settleRunnable,
        )
        pendingAutoScroll = pending

        val ok = try {
            scroller.performAction(action)
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            if (pendingAutoScroll === pending) pendingAutoScroll = null
            DiagnosticLog.detailed("autoScroll rejected forward=$forward act=$action ${nodeDiag(scroller)}")
            return false
        }
        DiagnosticLog.detailed("autoScroll started forward=$forward act=$action before=${beforeItems.size} ${nodeDiag(scroller)}")
        handler.postDelayed(settleRunnable, AUTO_SCROLL_MAX_WAIT_MS)
        return true
    }

    private fun completeAutoScroll(pending: PendingAutoScroll) {
        if (pending.completed || pending.token != autoScrollToken) return
        pending.completed = true
        navHandler?.removeCallbacks(pending.runnable)
        if (pendingAutoScroll === pending) pendingAutoScroll = null

        try {
            pending.scroller.refresh()
        } catch (_: Throwable) {
        }
        val afterItems = collectSubtreeItems(pending.scroller)
        val afterSigs = afterItems.map { nodeSignature(it) }

        var chosen: AccessibilityNodeInfo? = null
        var chosenIndex = 0
        if (afterItems.isNotEmpty() && afterSigs != pending.beforeSigs) {
            val anchorStillValid = try {
                pending.anchor.refresh() && pending.anchor.isVisibleToUser
            } catch (_: Throwable) {
                false
            }
            val anchorPos = if (anchorStillValid) {
                afterItems.indexOfFirst { it == pending.anchor && nodeSignature(it) == pending.anchorSig }
            } else {
                -1
            }
            chosen = when {
                anchorPos >= 0 && pending.forward && anchorPos + 1 < afterItems.size -> {
                    chosenIndex = anchorPos + 1
                    afterItems[chosenIndex]
                }
                anchorPos >= 0 && !pending.forward && anchorPos - 1 >= 0 -> {
                    chosenIndex = anchorPos - 1
                    afterItems[chosenIndex]
                }
                else -> {
                    val beforeSet = pending.beforeSigs.toHashSet()
                    if (pending.forward) {
                        val overlap = afterSigs.indexOfLast { it in beforeSet }
                        when {
                            overlap >= 0 && overlap + 1 < afterItems.size -> {
                                chosenIndex = overlap + 1
                                afterItems[chosenIndex]
                            }
                            overlap < 0 -> {
                                chosenIndex = 0
                                afterItems[0]
                            }
                            else -> null
                        }
                    } else {
                        val overlap = afterSigs.indexOfFirst { it in beforeSet }
                        when {
                            overlap > 0 -> {
                                chosenIndex = overlap - 1
                                afterItems[chosenIndex]
                            }
                            overlap < 0 -> {
                                chosenIndex = afterItems.lastIndex
                                afterItems[chosenIndex]
                            }
                            else -> null
                        }
                    }
                }
            }
        }

        val elapsed = SystemClock.elapsedRealtime() - pending.startedMs
        if (chosen == null && afterSigs == pending.beforeSigs && elapsed < AUTO_SCROLL_MAX_WAIT_MS) {
            val remaining = (AUTO_SCROLL_MAX_WAIT_MS - elapsed).coerceIn(20L, AUTO_SCROLL_MAX_WAIT_MS)
            pending.completed = false
            pendingAutoScroll = pending
            navHandler?.let { handler ->
                handler.removeCallbacks(pending.runnable)
                handler.postDelayed(pending.runnable, remaining)
            }
            return
        }

        val finishedAt = SystemClock.elapsedRealtime()
        lastAutoScrollWindowId = pending.scrollerWindowId
        lastAutoScrollFinishedAt = finishedAt
        suppressScrollAnnouncementUntil = finishedAt + AUTO_SCROLL_SUPPRESS_MS
        band1CacheKey = ""

        if (chosen != null) {
            focusChosenItem(chosen, chosenIndex + 1, afterItems.size, pending.forward, pending.startedMs, "autoScroll")
            return
        }
        finishMoveAcrossBoundary(pending.forward, pending.anchor, pending.scroller, pending.startedMs)
    }

    private fun finishMoveAcrossBoundary(
        forward: Boolean,
        anchor: AccessibilityNodeInfo,
        exhaustedScroller: AccessibilityNodeInfo,
        startedMs: Long,
    ) {
        val windows = orderedWindows()
        val appItems = collectBandItems(windows, 1)
        val idx = appItems.indexOfFirst { it == anchor }
        val nextIdx = when {
            idx >= 0 && forward -> idx + 1
            idx >= 0 && !forward -> idx - 1
            else -> -1
        }
        val nextCandidate = appItems.getOrNull(nextIdx)

        // Check outer scrollable ancestors above exhaustedScroller before exiting app band.
        val outerScrollers = findScrollableAncestors(exhaustedScroller)
        for (outer in outerScrollers) {
            val leavesOuter = nextCandidate == null || !isDescendantOf(nextCandidate, outer)
            if (leavesOuter && canAutoScrollDirection(outer, forward)) {
                if (beginAutoScrollForMove(outer, anchor, forward, startedMs)) return
            }
        }

        if (nextCandidate != null) {
            focusChosenItem(nextCandidate, nextIdx + 1, appItems.size, forward, startedMs, "app")
            return
        }

        val edgeBand = if (forward) 2 else 0
        val edgeItems = collectBandItems(windows, edgeBand)
        if (edgeItems.isNotEmpty()) {
            val edgeTarget = if (forward) edgeItems.first() else edgeItems.last()
            val edgePos = if (forward) 1 else edgeItems.size
            val bandName = if (forward) "nav" else "status"
            focusChosenItem(edgeTarget, edgePos, edgeItems.size, forward, startedMs, bandName)
            return
        }
        hitListBoundary(forward, startedMs, "auto_scroll_end")
    }

    private fun currentFocused(windows: List<AccessibilityWindowInfo> = orderedWindows()): AccessibilityNodeInfo? {
        for (window in windows) {
            val root = window.root ?: continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (focused != null) return focused
        }
        return null
    }

    private fun collectItems(windows: List<AccessibilityWindowInfo> = orderedWindows()): List<AccessibilityNodeInfo> {
        val started = SystemClock.elapsedRealtime()
        val ordered = orderedWindows(windows)
        val includeStatus = GesturePrefs.readStatusBar(this)
        val items = ArrayList<AccessibilityNodeInfo>()
        var totalVisited = 0
        for (window in ordered) {
            if (!includeStatus && isStatusBarWindow(window)) continue
            val root = window.root ?: continue
            val windowBudget = intArrayOf(0)
            collect(root, items, false, 0, windowBudget)
            totalVisited += windowBudget[0]
        }
        DiagnosticLog.detailed(
            "collectItems windows=${ordered.size} visited=$totalVisited items=${items.size} ms=${SystemClock.elapsedRealtime() - started}",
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
        if (shouldSilenceStatusBarItem(node)) return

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

    private fun hasExplicitAxisAction(node: AccessibilityNodeInfo, actionId: String): Boolean {
        val actionIds = try { node.actionList.map { it.id } } catch (_: Throwable) { return false }
        return if (isVerticalScrollCommand(actionId)) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id in actionIds ||
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id in actionIds ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    (AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id in actionIds ||
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id in actionIds))
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id in actionIds ||
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id in actionIds ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    (AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id in actionIds ||
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id in actionIds))
        }
    }

    private fun isScrollableFor(node: AccessibilityNodeInfo, actionId: String, candidates: List<Int>): Boolean {
        if (!node.isVisibleToUser) return false
        val actions = try {
            node.actionList
        } catch (_: Throwable) {
            emptyList()
        }
        val actionIds = actions.map { it.id }
        val explicitDirectionalActions = setOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
        )
        val hasExplicitDirection = actionIds.any { it in explicitDirectionalActions }
        if (hasExplicitDirection) {
            val axisSpecific = candidates.filter {
                it != AccessibilityNodeInfo.ACTION_SCROLL_FORWARD &&
                    it != AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (axisSpecific.isNotEmpty() && actionIds.any { it in axisSpecific }) return true
            if (isVerticalScrollCommand(actionId) || isHorizontalScrollCommand(actionId)) return false
        }
        if (node.isScrollable) {
            if (isVerticalScrollCommand(actionId) && isHorizontalPager(node)) return false
            if (isHorizontalScrollCommand(actionId) && !isHorizontalPager(node)) {
                val cls = node.className?.toString().orEmpty()
                if (cls.contains("ListView") || cls.contains("ScrollView") && !cls.contains("Horizontal")) {
                    return false
                }
            }
            return true
        }
        return actionIds.any { it in candidates }
    }

    private fun hasScrollableOnSameAxisAtBoundary(
        anchor: AccessibilityNodeInfo?,
        actionId: String,
        windows: List<AccessibilityWindowInfo>,
    ): Boolean {
        val horizontal = isHorizontalScrollCommand(actionId)
        val oppositeCmd = when (actionId) {
            "SCROLL_UP" -> "SCROLL_DOWN"
            "SCROLL_DOWN" -> "SCROLL_UP"
            "SCROLL_LEFT" -> "SCROLL_RIGHT"
            "SCROLL_RIGHT" -> "SCROLL_LEFT"
            "SCROLL_FORWARD" -> "SCROLL_BACK"
            "SCROLL_BACK" -> "SCROLL_FORWARD"
            else -> return false
        }
        val oppositeCandidates = scrollCandidatesFor(oppositeCmd)

        fun matchesAxisBoundary(node: AccessibilityNodeInfo): Boolean {
            if (!node.isVisibleToUser || !node.isScrollable) return false
            if (horizontal && !isHorizontalPager(node)) {
                val cls = node.className?.toString().orEmpty()
                if (cls.contains("ListView") || (cls.contains("ScrollView") && !cls.contains("Horizontal"))) {
                    return false
                }
            }
            if (isVerticalScrollCommand(actionId) && isHorizontalPager(node)) return false
            val actionIds = try { node.actionList.map { it.id } } catch (_: Throwable) { return false }
            return oppositeCandidates.any { it in actionIds }
        }

        if (anchor != null && !isSystemBarItem(anchor)) {
            var cur: AccessibilityNodeInfo? = anchor
            var climbed = 0
            while (cur != null && climbed < MAX_SCROLL_CLIMB) {
                if (matchesAxisBoundary(cur)) return true
                cur = try { cur.parent } catch (_: Throwable) { null }
                climbed++
            }
        }
        val appRoots = windows.filter { windowBand(it) == 1 }.mapNotNull { it.root }
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (r in appRoots) queue.addLast(r to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (cur, depth) = queue.removeFirst()
            visited++
            if (matchesAxisBoundary(cur)) return true
            if (depth >= MAX_SEARCH_DEPTH) continue
            for (i in 0 until cur.childCount) {
                val child = try { cur.getChild(i) } catch (_: Throwable) { null } ?: continue
                if (child.isVisibleToUser) queue.addLast(child to depth + 1)
            }
        }
        return false
    }

    private fun findScrollContainerFor(
        anchor: AccessibilityNodeInfo?,
        actionId: String,
        candidates: List<Int>,
        windows: List<AccessibilityWindowInfo> = orderedWindows(),
    ): AccessibilityNodeInfo? {
        if (anchor != null && !isSystemBarItem(anchor)) {
            var ancestor: AccessibilityNodeInfo? = anchor
            var climbed = 0
            while (ancestor != null && climbed < MAX_SCROLL_CLIMB) {
                if (isScrollableFor(ancestor, actionId, candidates)) return ancestor
                ancestor = ancestor.parent
                climbed++
            }
        }
        val orderedRoots = buildList {
            windows.firstOrNull { windowBand(it) == 1 && it.isActive }?.root?.let { add(it) }
            for (window in windows) {
                if (windowBand(window) != 1) continue
                window.root?.let { root -> if (root !in this) add(root) }
            }
        }
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (root in orderedRoots) {
            queue.addLast(root to 0)
        }
        var visited = 0
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = -1L
        val rect = Rect()
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (current, depth) = queue.removeFirst()
            visited++
            if (isScrollableFor(current, actionId, candidates)) {
                current.getBoundsInScreen(rect)
                val area = rect.width().toLong().coerceAtLeast(0L) * rect.height().toLong().coerceAtLeast(0L)
                if (area > bestArea) {
                    bestArea = area
                    bestNode = current
                }
            }
            if (depth >= MAX_SEARCH_DEPTH) continue
            for (i in 0 until current.childCount) {
                val child = try { current.getChild(i) } catch (_: Throwable) { null } ?: continue
                if (child.isVisibleToUser) queue.addLast(child to depth + 1)
            }
        }
        return bestNode
    }

    /**
     * Order windows deterministically: Status Bar at the start (reachable before first app item),
     * app/overlay windows in the middle (active first), and Navigation Bar at the very end.
     */
    private fun windowBand(window: AccessibilityWindowInfo): Int = when {
        isStatusBarWindow(window) -> 0
        isNavigationBarWindow(window) -> 2
        else -> 1
    }

    private fun orderedWindows(raw: List<AccessibilityWindowInfo> = safeWindows()): List<AccessibilityWindowInfo> {
        if (raw.size <= 1) return raw
        val bounds = Rect()
        return raw.sortedWith { a, b ->
            val bandDiff = windowBand(a) - windowBand(b)
            if (bandDiff != 0) return@sortedWith bandDiff
            if (windowBand(a) == 1) {
                val activeDiff = (if (b.isActive || b.isFocused) 1 else 0) -
                    (if (a.isActive || a.isFocused) 1 else 0)
                if (activeDiff != 0) return@sortedWith activeDiff
            }
            a.getBoundsInScreen(bounds)
            val aTop = bounds.top
            val aLeft = bounds.left
            b.getBoundsInScreen(bounds)
            val topDiff = aTop - bounds.top
            if (topDiff != 0) topDiff else aLeft - bounds.left
        }
    }

    private fun isStatusBarWindow(window: AccessibilityWindowInfo): Boolean {
        if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        val screenH = resources.displayMetrics.heightPixels
        val limit = screenH / STATUS_BAR_DIVISOR
        return bounds.height() in 1 until limit && bounds.top < limit
    }

    private fun isNavigationBarWindow(window: AccessibilityWindowInfo): Boolean {
        if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val limitH = screenH / STATUS_BAR_DIVISOR
        val limitW = screenW / STATUS_BAR_DIVISOR
        if (bounds.height() in 1 until limitH && bounds.bottom > screenH - limitH) return true
        // Landscape navigation bar anchored on left or right edge
        return bounds.height() > screenH / 2 && bounds.width() in 1 until limitW &&
            (bounds.left < limitW || bounds.right > screenW - limitW)
    }

    private fun toggleScreenCurtain() {
        val next = !GesturePrefs.screenCurtain(this)
        GesturePrefs.setScreenCurtain(this, next)
        syncScreenCurtain()
        say(str(if (next) R.string.reader_screen_curtain_on else R.string.reader_screen_curtain_off))
    }

    fun syncScreenCurtain() {
        val enabled = GesturePrefs.screenCurtain(this)
        val locked = isDeviceLocked()
        screenCurtain?.onLockStateChanged(locked)
        screenCurtain?.setEnabled(enabled)
    }

    private fun findClickableNavNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isClickable) return node
        var parent = try { node.parent } catch (_: Throwable) { null }
        var climbed = 0
        while (parent != null && climbed < 4) {
            if (isNavigationBarContainer(parent)) break
            if (parent.isClickable) return parent
            parent = try { parent.parent } catch (_: Throwable) { null }
            climbed++
        }
        return null
    }

    private fun activateNavBarSingleTap(target: AccessibilityNodeInfo) {
        val ok = try {
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Throwable) {
            false
        }
        DiagnosticLog.detailed("navBarSingleTap ok=$ok ${nodeDiag(target)}")
    }

    private fun isNavigationBarContainer(node: AccessibilityNodeInfo): Boolean =
        isNavigationBarItem(node) && ownLabel(node) == null && node.childCount > 1

    private fun isSystemBarItem(node: AccessibilityNodeInfo): Boolean =
        isStatusBarItem(node) || isNavigationBarItem(node)

    private fun shouldSilenceStatusBarItem(node: AccessibilityNodeInfo): Boolean =
        !GesturePrefs.readStatusBar(this) && isStatusBarItem(node)

    private fun isStatusBarItem(node: AccessibilityNodeInfo): Boolean {
        val window = try { node.window } catch (_: Throwable) { null } ?: return false
        return isStatusBarWindow(window)
    }

    private fun isNavigationBarItem(node: AccessibilityNodeInfo): Boolean {
        val window = try { node.window } catch (_: Throwable) { null } ?: return false
        return isNavigationBarWindow(window)
    }

    private fun safeWindows(): List<AccessibilityWindowInfo> = try {
        windows ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }

    private fun isInputMethodWindow(node: AccessibilityNodeInfo): Boolean =
        safeWindowOf(node)?.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD

    private fun isLikelyTextEntryKey(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && node.isTextEntryKey) return true
        val cls = classNameOf(node)
        if (cls.contains("Key")) return true
        val raw = firstNonBlank(node.text?.toString(), node.contentDescription?.toString())?.trim().orEmpty()
        return raw.isNotEmpty() && raw.codePointCount(0, raw.length) <= 2
    }

    private fun findClickableImeKeyNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val mode = GesturePrefs.keyboardTypingMode(this)
        if (mode == GesturePrefs.KEYBOARD_TYPING_DOUBLE_TAP) return null
        if (!isInputMethodWindow(node)) return null
        var candidate: AccessibilityNodeInfo? = node
        var climbed = 0
        while (candidate != null && climbed < 3) {
            if (candidate.isClickable) {
                if (mode == GesturePrefs.KEYBOARD_TYPING_LIFT_IME_ALL) return candidate
                if (isLikelyTextEntryKey(node) || isLikelyTextEntryKey(candidate)) return candidate
                return null
            }
            candidate = try { candidate.parent } catch (_: Throwable) { null }
            climbed++
        }
        return null
    }

    private fun activateImeKeyLiftToType(target: AccessibilityNodeInfo, seq: Long) {
        if (seq != touchInteractionSeq || touchClickedInInteraction) {
            DiagnosticLog.detailed("imeLift skipped (already clicked in touch interaction)")
            return
        }
        val ok = try {
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Throwable) {
            false
        }
        if (ok) touchClickedInInteraction = true
        DiagnosticLog.detailed("imeLift click ok=$ok ${nodeDiag(target)}")
    }

    /**
     * Typing echo. Android gives us the field's text, so we work out what was typed and hand the
     * characters to NVDA, which owns the echo rules: characters, whole words, and in which fields.
     * Protected password fields never log or inspect character values — only length changes.
     */
    private fun announceTyping(event: AccessibilityEvent) {
        val viewId = event.source?.viewIdResourceName.orEmpty()
        val key = event.windowId.toString() + ":" + event.className + ":" + viewId
        val editable = try {
            event.source?.let { it.isEditable || classNameOf(it) == "EditText" } ?: true
        } catch (_: Throwable) {
            true
        }
        val pwdStyle = GesturePrefs.passwordEchoStyle(this)

        if (event.isPassword) {
            typingTracker.reset()
            if (pwdStyle == GesturePrefs.PASSWORD_ECHO_OFF) return
            val prevLen = event.beforeText?.length ?: passwordLengths[key] ?: 0
            val eventLen = event.text.firstOrNull()?.length
            val newLen = eventLen ?: try {
                event.source?.text?.length ?: prevLen
            } catch (_: Throwable) {
                prevLen
            }
            val now = SystemClock.elapsedRealtime()
            val delta = newLen - prevLen
            val insertedCount = if (delta > 0) delta else if (delta == 0) event.addedCount.coerceAtLeast(0) else 0
            val deletedCount = if (delta < 0) -delta else if (delta == 0) event.removedCount.coerceAtLeast(0) else 0
            if (insertedCount <= 0 && deletedCount <= 0) return
            if (
                key == lastPasswordEventKey &&
                newLen == lastPasswordEventLen &&
                now - lastPasswordEventAt < 45L
            ) {
                return
            }
            passwordLengths[key] = newLen
            lastPasswordEventKey = key
            lastPasswordEventLen = newLen
            lastPasswordEventAt = now

            val maskedChar = if (pwdStyle == GesturePrefs.PASSWORD_ECHO_BULLET) "\u2022" else "*"
            val payload = if (insertedCount > 0) {
                maskedChar.repeat(minOf(insertedCount, MAX_TYPING_ECHO))
            } else {
                BACKSPACE.repeat(minOf(deletedCount, MAX_TYPING_ECHO))
            }
            DiagnosticLog.detailed(
                "typingEvent win=${event.windowId} protected=true len=${payload.length} cls=${event.className ?: "?"}",
            )
            if (!Python.isStarted()) return
            try {
                Python.getInstance().getModule("reader").callAttr("on_typed", payload, editable, true, pwdStyle)
            } catch (t: Throwable) {
                Log.e(TAG, "on_typed protected failed", t)
            }
            return
        }

        val newText = event.text.firstOrNull()?.toString().orEmpty()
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
        DiagnosticLog.detailed("typingEvent win=${event.windowId} len=${typed.length} cls=${event.className ?: "?"}")
        if (!Python.isStarted()) return
        try {
            Python.getInstance().getModule("reader").callAttr("on_typed", typed, editable, false, pwdStyle)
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
        if (shouldSilenceStatusBarItem(node)) return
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

        DiagnosticLog.detailed(
            "selectionChanged cls=${classNameOf(node)} from=$start to=$end len=${content.length} selLen=${lastSelectionText.length}",
        )
        lastSelectionText = ""
        if (!node.isEditable) return
        if (System.currentTimeMillis() - lastGranularityStepAt < GRANULARITY_SILENCE_MS) return
        if (!Python.isStarted() || !echoCharacters()) return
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

    private fun utterQueued(text: String) {
        if (text.isBlank()) return
        lastSpoken = text
        if (!voiceFeedback) return
        if (!Python.isStarted()) {
            speech?.speak(text, flush = false)
            return
        }
        val t0 = SystemClock.elapsedRealtime()
        try {
            Python.getInstance().getModule("reader").callAttr("on_focus", text, false, false)
        } catch (t: Throwable) {
            Log.e(TAG, "on_focus queued failed", t)
            speech?.speak(text, flush = false)
        }
        DiagnosticLog.detailed("utterQueued len=${text.length} pyFocus=${SystemClock.elapsedRealtime() - t0}ms")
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

        if (!Python.isStarted()) {
            speech?.speak(text, flush = true)
            DiagnosticLog.detailed(
                "utterDirectBoot bypass=$bypassRepeat len=${text.length} ttsStop=${tStop - t0}ms",
            )
            return
        }

        try {
            Python.getInstance().getModule("reader").callAttr("on_focus", text, true)
        } catch (t: Throwable) {
            Log.e(TAG, "on_focus failed", t)
            speech?.speak(text, flush = true)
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
        val inSystemBar = isSystemBarItem(node)
        if (isActionable(node)) {
            if (inSystemBar && isCompositeSystemBarContainer(node)) {
                return findFirstUsefulDescendant(node, 0)
            }
            return node
        }

        var ancestor = node.parent
        var climbed = 0
        while (ancestor != null && climbed < MAX_CLIMB) {
            if (ancestor.isScrollable) break
            if ((inSystemBar || isSystemBarItem(ancestor)) && isCompositeSystemBarContainer(ancestor)) break
            if (isActionable(ancestor)) return ancestor
            ancestor = ancestor.parent
            climbed++
        }

        if (ownLabel(node) != null) return node
        if (!node.isScrollable && node.childCount in 1..6) {
            val childTarget = findFirstUsefulDescendant(node, 0)
            if (childTarget != null) return childTarget
            if (!inSystemBar && !isWindowSpanningContainer(node) && countSpokenBranches(node) <= 2 && descendantText(node) != null) {
                return node
            }
        }
        return null
    }

    private fun isCompositeSystemBarContainer(node: AccessibilityNodeInfo): Boolean =
        ownLabel(node) == null && node.childCount > 1 && countSpokenBranches(node) > 1

    private fun isWindowSpanningContainer(node: AccessibilityNodeInfo): Boolean {
        if (node.childCount <= 1) return false
        val window = try { node.window } catch (_: Throwable) { null } ?: return false
        val winRect = Rect()
        val nodeRect = Rect()
        window.getBoundsInScreen(winRect)
        node.getBoundsInScreen(nodeRect)
        if (winRect.width() <= 0 || winRect.height() <= 0) return false
        return nodeRect.width() >= (winRect.width() * 85) / 100 &&
            nodeRect.height() >= (winRect.height() * 85) / 100
    }

    private fun countSpokenBranches(node: AccessibilityNodeInfo, maxCount: Int = 3): Int {
        var found = 0
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(node to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < 64 && found < maxCount) {
            val (cur, depth) = queue.removeFirst()
            visited++
            if (cur != node && ownLabel(cur) != null) {
                found++
                continue
            }
            if (depth >= 4) continue
            for (i in 0 until cur.childCount) {
                val child = try { cur.getChild(i) } catch (_: Throwable) { null } ?: continue
                if (child.isVisibleToUser) queue.addLast(child to depth + 1)
            }
        }
        return found
    }

    private fun findFirstUsefulDescendant(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth >= 5) return null
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Throwable) { null } ?: continue
            if (!child.isVisibleToUser) continue
            if (isActionable(child)) {
                if (!(isSystemBarItem(child) && isCompositeSystemBarContainer(child))) return child
            } else if (ownLabel(child) != null) {
                return child
            }
            val nested = findFirstUsefulDescendant(child, depth + 1)
            if (nested != null) return nested
        }
        return null
    }

    /** Label, then role, then state: "حفظ، زر" reads better than a bare word. */
    private fun describeNode(node: AccessibilityNodeInfo): String {
        val roleText = roleOf(node)
        val stateTokens = listOf(
            str(R.string.reader_state_checked),
            str(R.string.reader_state_unchecked),
            str(R.string.reader_state_selected),
            str(R.string.reader_state_disabled),
            str(R.string.reader_on),
            str(R.string.reader_off),
        )
        val rawLabel = if (node.isPassword) {
            str(R.string.reader_password)
        } else {
            ownLabel(node) ?: descendantText(node)
        }
        val label = if (!node.isPassword && NodeTextHelper.isOnlyRoleOrState(rawLabel, roleText, stateTokens)) {
            firstNonBlank(
                descendantText(node),
                NodeTextHelper.extractSiblingTileLabel(node, SEPARATOR, ::isWindowSpanningContainer, ::isActionable),
                rawLabel,
            )
        } else {
            rawLabel
        }
        if (label.isNullOrBlank() && (node.isCheckable || node.isClickable) && node.childCount > 0) {
            DiagnosticLog.detailed("blankActionable " + NodeTextHelper.structureDiag(node))
        }

        val parts = ArrayList<String>(3)
        if (!label.isNullOrBlank()) parts.add(label)

        // Some apps already say the role in the label. Saying it again is what made it read
        // "button, button": the element keeps its own words, and we only add what is missing.
        val speakRoles = GesturePrefs.speakControlTypes(this)
        val role = if (speakRoles || parts.isEmpty()) roleText else null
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
        collectionItemPositionText(node)?.let { posText ->
            if (!mentions(label, posText)) parts.add(posText)
        }

        return limit(parts.joinToString(SEPARATOR))
    }

    private fun collectionItemPositionText(node: AccessibilityNodeInfo): String? {
        if (!GesturePrefs.speakPositions(this)) return null
        val itemInfo = node.collectionItemInfo ?: return null
        var collection: AccessibilityNodeInfo.CollectionInfo? = null
        var parent = try { node.parent } catch (_: Throwable) { null }
        var climbed = 0
        while (parent != null && climbed < 6) {
            collection = parent.collectionInfo
            if (collection != null) break
            parent = try { parent.parent } catch (_: Throwable) { null }
            climbed++
        }
        if (collection == null) return null
        val rows = collection.rowCount
        val cols = collection.columnCount
        val rowIdx = itemInfo.rowIndex
        val colIdx = itemInfo.columnIndex
        return when {
            rows > 1 && rowIdx in 0 until rows -> localizedFormat(R.string.reader_list_position, rowIdx + 1, rows)
            cols > 1 && colIdx in 0 until cols -> localizedFormat(R.string.reader_list_position, colIdx + 1, cols)
            else -> null
        }
    }

    /** Text of the children, used only when the node has no label of its own. */
    private fun descendantText(node: AccessibilityNodeInfo): String? =
        NodeTextHelper.extractDescendantText(node, MAX_SEARCH_DEPTH, MAX_NODES, SEPARATOR, ::isActionable)

    private fun windowMemoryKey(window: AccessibilityWindowInfo?): String? {
        window ?: return null
        if (windowBand(window) != 1) return null
        val root = try { window.root } catch (_: Throwable) { null }
        val pkg = root?.packageName?.toString() ?: return null
        if (pkg == packageName) return null
        val rootId = root.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val title = try { window.title?.toString().orEmpty() } catch (_: Throwable) { "" }
        return "$pkg|${window.type}|$rootId|$title"
    }

    private fun rememberWindowFocus(node: AccessibilityNodeInfo) {
        if (isSystemBarItem(node)) return
        val window = safeWindowOf(node) ?: return
        val key = windowMemoryKey(window) ?: return
        val sig = nodeSignature(node)
        if (sig.isBlank()) return
        synchronized(rememberedFocusByWindowKey) {
            rememberedFocusByWindowKey[key] = sig
        }
    }

    private fun findRememberedFocusIndex(
        windows: List<AccessibilityWindowInfo>,
        appItems: List<AccessibilityNodeInfo>,
    ): Int {
        if (appItems.isEmpty()) return -1
        val targetWin = windows.firstOrNull { windowBand(it) == 1 && (it.isActive || it.isFocused) }
            ?: windows.firstOrNull { windowBand(it) == 1 }
            ?: return -1
        val key = windowMemoryKey(targetWin) ?: return -1
        val savedSig = synchronized(rememberedFocusByWindowKey) { rememberedFocusByWindowKey[key] }
            ?: return -1
        return appItems.indexOfFirst { nodeSignature(it) == savedSig }
    }

    private fun scheduleRestoreWindowFocus(windowId: Int, pkg: String?) {
        if (pkg == null || pkg == packageName) return
        val handler = navHandler ?: return
        pendingRestoreFocusRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            if (activeWindowId != windowId || touchInteractionActive || touchExploringActive) return@Runnable
            val windows = orderedWindows()
            if (currentFocused(windows) != null) return@Runnable
            val targetWin = windows.firstOrNull { it.id == windowId && windowBand(it) == 1 } ?: return@Runnable
            val appItems = collectBandItems(windows, 1)
            val rememberedIdx = findRememberedFocusIndex(listOf(targetWin), appItems)
            if (rememberedIdx !in appItems.indices) return@Runnable
            val node = appItems[rememberedIdx]
            val moved = try {
                node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            } catch (_: Throwable) {
                false
            }
            if (moved) {
                DiagnosticLog.detailed("restoreWindowFocus win=$windowId pkg=$pkg idx=$rememberedIdx")
            }
        }
        pendingRestoreFocusRunnable = runnable
        handler.postDelayed(runnable, RESTORE_WINDOW_FOCUS_DELAY_MS)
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

    private fun ownLabel(node: AccessibilityNodeInfo): String? =
        NodeTextHelper.extractOwnLabel(node)

    private fun isActionable(node: AccessibilityNodeInfo): Boolean =
        node.isClickable ||
            node.isLongClickable ||
            node.isCheckable ||
            node.isEditable ||
            node.rangeInfo != null ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (node.isScreenReaderFocusable || (node.isHeading && ownLabel(node) != null))) ||
            (node.isFocusable && !node.isScrollable && (ownLabel(node) != null || (node.childCount > 0 && descendantText(node) != null)))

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
        AccessibilityEvent.TYPE_SPEECH_STATE_CHANGE -> "speechStateChange"
        AccessibilityEvent.TYPE_VIEW_TARGETED_BY_SCROLL -> "targetedByScroll"
        else -> type.toString()
    }

    private fun logEventCountsSummary() {
        if (eventCountsLogged || eventCounts.isEmpty()) return
        eventCountsLogged = true
        val summary = eventCounts.entries.sortedByDescending { it.value }
            .joinToString(", ") { "${it.key}=${it.value}" }
        DiagnosticLog.info("eventCounts: $summary")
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
            if (!Python.isStarted()) return@post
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

    override fun onUnbind(intent: Intent?): Boolean {
        DiagnosticLog.info("service onUnbind")
        logEventCountsSummary()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        logEventCountsSummary()
        DiagnosticLog.info("service onDestroy")
        activeServiceRef = null
        if (Python.isStarted()) {
            try {
                Python.getInstance().getModule("reader").callAttr("play_exit_sound")
            } catch (_: Throwable) {
            }
        }
        pendingScrollAnnouncement?.let { navHandler?.removeCallbacks(it) }
        pendingScrollAnnouncement = null
        pendingRestoreFocusRunnable?.let { navHandler?.removeCallbacks(it) }
        pendingRestoreFocusRunnable = null
        pendingAutoScroll?.let { navHandler?.removeCallbacks(it.runnable) }
        pendingAutoScroll = null
        stopSlowScroll(announce = false)
        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (_: Throwable) {
            }
            screenReceiverRegistered = false
        }
        eventQueue?.shutdown()
        eventQueue = null
        stopNavigationThread()
        clearSwipePassthrough()
        screenCurtain?.destroy()
        screenCurtain = null
        ocrController?.close()
        ocrController = null
        mainHandler.removeCallbacksAndMessages(null)
        // ReaderBridge holds this service: leaving it set would run commands against a dead one.
        ReaderBridge.detach(this)
        SpeechBridge.detach()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }

    companion object {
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
        const val MAX_CLIMB = 12
        const val MAX_SCROLL_CLIMB = 24
        const val HOVER_REANNOUNCE_MS = 1200L
        const val GRANULARITY_SILENCE_MS = 250L
        const val PASSTHROUGH_TIMEOUT_MS = 8000L
        const val PASSTHROUGH_RELEASE_DELAY_MS = 120L
        const val REPEAT_WINDOW_MS = 300L
        const val PRE_SPOKEN_WINDOW_MS = 350L
        const val MAX_PRE_SPOKEN_HISTORY = 12
        const val EMPTY_WINDOW_RECOVERY_MS = 2200L
        const val UNLOCK_SETTLE_MS = 700L
        const val LOCK_ANNOUNCE_COOLDOWN_MS = 2000L
        const val SCROLL_ANNOUNCE_DELAY_MS = 220L
        const val SCROLL_ANNOUNCE_FAST_MS = 120L
        const val SCROLL_LIVE_MIN_INTERVAL_MS = 130L
        const val SCROLL_ANNOUNCE_TRAILING_MS = 140L
        const val SCROLL_DEDUPE_MS = 350L
        const val LIVE_REGION_DEDUPE_MS = 500L
        const val DYNAMIC_CHANGE_MIN_MS = 350L
        const val SCROLL_SWIPE_MS = 240L
        const val SCROLL_STAGE_MS = 260L
        const val SCROLL_STAGE_FRACTION = 0.42f
        const val SLOW_SCROLL_FRACTION = 0.28f
        const val SLOW_SCROLL_INITIAL_DELAY_MS = 600L
        const val SLOW_SCROLL_INTERVAL_MS = 1050L
        const val AUTO_SCROLL_SETTLE_AFTER_EVENT_MS = 8L
        const val AUTO_SCROLL_MAX_WAIT_MS = 220L
        const val AUTO_SCROLL_SUPPRESS_MS = 650L
        const val AUTO_SCROLL_POST_SUPPRESS_MS = 800L
        const val IME_LIFT_DOUBLE_CLICK_GUARD_MS = 35L
        const val STALE_WINDOW_EVENT_MS = 250L
        const val RESTORE_WINDOW_FOCUS_DELAY_MS = 90L
        const val STATUS_BAR_DIVISOR = 8

        @Volatile
        private var activeServiceRef: WeakReference<ReaderService>? = null

        fun notifyUserUnlocked() {
            activeServiceRef?.get()?.onUserUnlocked()
        }

        @JvmStatic
        fun notifyScreenCurtainChanged() {
            activeServiceRef?.get()?.syncScreenCurtain()
        }

        @JvmStatic
        fun notifyServiceFlagsChanged() {
            activeServiceRef?.get()?.mainHandler?.post {
                activeServiceRef?.get()?.requestInteractiveWindows()
            }
        }

        val HANDLED_TYPES = intArrayOf(
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SELECTED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_ANNOUNCEMENT,
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END,
        )
    }
}
