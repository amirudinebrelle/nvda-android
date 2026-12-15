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
    private var pendingInteractive: AccessibilityEvent? = null
    private var pendingInteractiveAt: Long = 0L
    private var drainPosted = false

    /**
     * ينسخ الحدث قبل إرساله؛ لأن Android يعيد تدوير الكائن بعد انتهاء callback.
     * تفصل بين أحداث تغيير النافذة وأحداث التفاعل السريعة حتى لا يسقط إعلان حوار بسبب تمرير الإصبع.
     */
    @Suppress("DEPRECATION")
    fun offer(event: AccessibilityEvent) {
        val copy = AccessibilityEvent.obtain(event)
        val isWindowEvent = copy.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val now = SystemClock.elapsedRealtime()
        var droppedType = 0
        var droppedAgeMs = 0L
        var shouldPostDrain = false

        synchronized(stateLock) {
            if (stopped) {
                copy.recycle()
                return
            }

            if (isWindowEvent) {
                pendingWindow?.let {
                    droppedType = it.eventType
                    droppedAgeMs = now - pendingWindowAt
                    it.recycle()
                }
                pendingWindow = copy
                pendingWindowAt = now
            } else {
                pendingInteractive?.let {
                    droppedType = it.eventType
                    droppedAgeMs = now - pendingInteractiveAt
                    it.recycle()
                }
                pendingInteractive = copy
                pendingInteractiveAt = now
            }

            if (!drainPosted) {
                drainPosted = true
                shouldPostDrain = true
            }
        }

        if (droppedType != 0) {
            DiagnosticLog.detailed("queue replaced stale eventType=$droppedType age=${droppedAgeMs}ms")
        }

        if (shouldPostDrain) {
            val accepted = handler.post(::drain)
            if (!accepted) {
                var orphan: AccessibilityEvent? = null
                synchronized(stateLock) {
                    if (pendingWindow === copy) {
                        orphan = pendingWindow
                        pendingWindow = null
                    } else if (pendingInteractive === copy) {
                        orphan = pendingInteractive
                        pendingInteractive = null
                    }
                    drainPosted = false
                }
                orphan?.recycle()
            }
        }
    }

    /** يعمل على العامل الخلفي، ويستهلك أحداث النافذة أولاً ثم أحدث حدث تفاعلي. */
    @Suppress("DEPRECATION")
    private fun drain() {
        while (true) {
            var enqueuedAt = 0L
            val next = synchronized(stateLock) {
                if (stopped) {
                    pendingWindow?.recycle()
                    pendingWindow = null
                    pendingInteractive?.recycle()
                    pendingInteractive = null
                    drainPosted = false
                    null
                } else {
                    val current = pendingWindow ?: pendingInteractive
                    if (pendingWindow != null) {
                        pendingWindow = null
                        enqueuedAt = pendingWindowAt
                    } else {
                        pendingInteractive = null
                        enqueuedAt = pendingInteractiveAt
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
                // لا نسمح لخطأ في معالجة حدث واحد بإسقاط خدمة قارئ الشاشة.
                Log.e(TAG, "Event consumer failed", problem)
                DiagnosticLog.add("Event consumer failed for type=$eventType: ${problem.javaClass.simpleName}")
            } finally {
                val workMs = SystemClock.elapsedRealtime() - started
                DiagnosticLog.detailed("queue processed type=$eventType wait=${waitMs}ms work=${workMs}ms")
                next.recycle()
            }
        }
    }

    /** يوقف العامل الخلفي ويحرر كل الأحداث والموارد. */
    @Suppress("DEPRECATION")
    fun shutdown() {
        synchronized(stateLock) {
            if (stopped) return
            stopped = true
            pendingWindow?.recycle()
            pendingWindow = null
            pendingInteractive?.recycle()
            pendingInteractive = null
            drainPosted = false
        }

        handler.removeCallbacksAndMessages(null)
        worker.quitSafely()
    }

    private companion object {
        const val TAG = "TalkingEye"
        const val WORKER_NAME = "talkingeye-worker"
    }
}
