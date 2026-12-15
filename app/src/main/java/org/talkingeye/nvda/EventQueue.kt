package org.talkingeye.nvda

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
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
        Process.THREAD_PRIORITY_DEFAULT
    ).apply {
        start()
    }

    private val handler = Handler(worker.looper)
    private val stateLock = Any()

    @Volatile
    private var stopped = false

    private var pendingWindow: AccessibilityEvent? = null
    private var pendingInteractive: AccessibilityEvent? = null
    private var drainPosted = false

    /**
     * ينسخ الحدث قبل إرساله؛ لأن Android يعيد تدوير الكائن بعد انتهاء callback.
     * تفصل بين أحداث تغيير النافذة وأحداث التفاعل السريعة حتى لا يسقط إعلان حوار بسبب تمرير الإصبع.
     */
    @Suppress("DEPRECATION")
    fun offer(event: AccessibilityEvent) {
        val copy = AccessibilityEvent.obtain(event)
        val isWindowEvent = copy.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        var shouldPostDrain = false

        synchronized(stateLock) {
            if (stopped) {
                copy.recycle()
                return
            }

            if (isWindowEvent) {
                pendingWindow?.recycle()
                pendingWindow = copy
            } else {
                pendingInteractive?.recycle()
                pendingInteractive = copy
            }

            if (!drainPosted) {
                drainPosted = true
                shouldPostDrain = true
            }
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
                    } else {
                        pendingInteractive = null
                    }
                    if (current == null) {
                        drainPosted = false
                    }
                    current
                }
            } ?: return

            try {
                consumer(next)
            } catch (problem: Throwable) {
                // لا نسمح لخطأ في معالجة حدث واحد بإسقاط خدمة قارئ الشاشة.
                Log.e(TAG, "Event consumer failed", problem)
            } finally {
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
