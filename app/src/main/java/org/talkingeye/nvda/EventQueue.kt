package org.talkingeye.nvda

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * طابور أحداث العين المتكلمة — v0.2.
 *
 * ينقل معالجة أحداث Accessibility من main thread إلى عامل خلفي واحد.
 * سياسة v0.2 هي latest-wins: نحتفظ بحدث واحد قيد الانتظار فقط،
 * حتى لا ينطق القارئ أحداثًا قديمة بعد حركة سريعة.
 */
class EventQueue(
    private val consumer: (AccessibilityEvent) -> Unit
) {

    private val worker = HandlerThread(
        WORKER_NAME,
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    ).apply {
        start()
    }

    private val handler = Handler(worker.looper)
    private val stateLock = Any()

    @Volatile
    private var stopped = false

    private var pendingWindow: AccessibilityEvent? = null
    private var pendingWindowAt: Long = 0L
    private var pendingHover: AccessibilityEvent? = null
    private var pendingHoverAt: Long = 0L
    private val pendingFocus = ArrayDeque<Pair<AccessibilityEvent, Long>>()
    private val pendingContent = ArrayDeque<Pair<AccessibilityEvent, Long>>()
    private val pendingOther = ArrayDeque<Pair<AccessibilityEvent, Long>>()
    private var drainPosted = false

    @Suppress("DEPRECATION")
    private fun enqueueBounded(
        queue: ArrayDeque<Pair<AccessibilityEvent, Long>>,
        copy: AccessibilityEvent,
        now: Long,
        limit: Int,
        droppedStats: IntArray,
    ) {
        if (queue.size >= limit) {
            val evicted = queue.removeFirst()
            droppedStats[0] = evicted.first.eventType
            droppedStats[1] = (now - evicted.second).toInt()
            evicted.first.recycle()
        }
        queue.addLast(copy to now)
    }

    /**
     * Copies and routes events off the main thread without letting hover or touch events overwrite
     * accessibility focus or window state transitions.
     */
    @Suppress("DEPRECATION")
    fun offer(event: AccessibilityEvent) {
        val copy = AccessibilityEvent.obtain(event)
        val type = copy.eventType
        val now = SystemClock.elapsedRealtime()
        val dropped = intArrayOf(0, 0)
        var shouldPostDrain = false

        synchronized(stateLock) {
            if (stopped) {
                copy.recycle()
                return
            }

            when (type) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                    pendingWindow?.let {
                        dropped[0] = it.eventType
                        dropped[1] = (now - pendingWindowAt).toInt()
                        it.recycle()
                    }
                    pendingWindow = copy
                    pendingWindowAt = now
                }
                AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> {
                    pendingHover?.let {
                        dropped[0] = it.eventType
                        dropped[1] = (now - pendingHoverAt).toInt()
                        it.recycle()
                    }
                    pendingHover = copy
                    pendingHoverAt = now
                }
                AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
                AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                    enqueueBounded(pendingFocus, copy, now, MAX_FOCUS_QUEUE, dropped)
                }
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                    enqueueBounded(pendingContent, copy, now, MAX_CONTENT_QUEUE, dropped)
                }
                else -> {
                    enqueueBounded(pendingOther, copy, now, MAX_OTHER_QUEUE, dropped)
                }
            }

            if (!drainPosted) {
                drainPosted = true
                shouldPostDrain = true
            }
        }

        if (dropped[0] != 0) {
            DiagnosticLog.detailed("queue replaced stale eventType=${dropped[0]} age=${dropped[1]}ms")
        }

        if (shouldPostDrain) {
            val accepted = handler.post(::drain)
            if (!accepted) {
                synchronized(stateLock) {
                    recycleAllLocked()
                    drainPosted = false
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleAllLocked() {
        pendingWindow?.recycle()
        pendingWindow = null
        pendingHover?.recycle()
        pendingHover = null
        while (pendingFocus.isNotEmpty()) pendingFocus.removeFirst().first.recycle()
        while (pendingContent.isNotEmpty()) pendingContent.removeFirst().first.recycle()
        while (pendingOther.isNotEmpty()) pendingOther.removeFirst().first.recycle()
    }

    /** Drains on the worker thread: window state first, then focus, then hover, then other. */
    @Suppress("DEPRECATION")
    private fun drain() {
        while (true) {
            var enqueuedAt = 0L
            val next = synchronized(stateLock) {
                if (stopped) {
                    recycleAllLocked()
                    drainPosted = false
                    null
                } else {
                    val current = when {
                        pendingWindow != null -> {
                            val ev = pendingWindow
                            pendingWindow = null
                            enqueuedAt = pendingWindowAt
                            ev
                        }
                        pendingFocus.isNotEmpty() -> {
                            val pair = pendingFocus.removeFirst()
                            enqueuedAt = pair.second
                            pair.first
                        }
                        pendingHover != null -> {
                            val ev = pendingHover
                            pendingHover = null
                            enqueuedAt = pendingHoverAt
                            ev
                        }
                        pendingOther.isNotEmpty() -> {
                            val pair = pendingOther.removeFirst()
                            enqueuedAt = pair.second
                            pair.first
                        }
                        pendingContent.isNotEmpty() -> {
                            val pair = pendingContent.removeFirst()
                            enqueuedAt = pair.second
                            pair.first
                        }
                        else -> null
                    }
                    if (current == null) {
                        drainPosted = false
                    }
                    current
                }
            } ?: return

            val started = SystemClock.elapsedRealtime()
            val waitMs = if (enqueuedAt > 0L) started - enqueuedAt else 0L
            val eventType = next.eventType
            try {
                consumer(next)
            } catch (problem: Throwable) {
                // Keep a single bad event from crashing the screen reader.
                Log.e(TAG, "Event consumer failed", problem)
                DiagnosticLog.add("Event consumer failed for type=$eventType: ${problem.javaClass.simpleName}")
            } finally {
                val workMs = SystemClock.elapsedRealtime() - started
                DiagnosticLog.detailed("queue processed type=$eventType wait=${waitMs}ms work=${workMs}ms")
                next.recycle()
            }
        }
    }

    /** Stops the worker thread and recycles all queued events. */
    @Suppress("DEPRECATION")
    fun shutdown() {
        synchronized(stateLock) {
            if (stopped) return
            stopped = true
            recycleAllLocked()
            drainPosted = false
        }

        handler.removeCallbacksAndMessages(null)
        worker.quitSafely()
    }

    private companion object {
        const val TAG = "TalkingEye"
        const val WORKER_NAME = "talkingeye-worker"
        const val MAX_FOCUS_QUEUE = 4
        const val MAX_CONTENT_QUEUE = 6
        const val MAX_OTHER_QUEUE = 8
    }
}
