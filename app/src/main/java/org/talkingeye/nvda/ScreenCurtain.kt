package org.talkingeye.nvda

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen black privacy overlay ("Screen Curtain") drawn via `TYPE_ACCESSIBILITY_OVERLAY`.
 *
 * Works across Android versions without needing `SYSTEM_ALERT_WINDOW`:
 * - On Android 14+ (API 34+), screenshots for OCR/image description capture the target window
 *   directly via `takeScreenshotOfWindow`, leaving the curtain uninterrupted.
 * - On Android 11–13 (API 30–33), `captureWithCurtainHandled()` briefly lifts the overlay for
 *   the few milliseconds needed by `takeScreenshot(DEFAULT_DISPLAY)` and restores it right away.
 * - Automatically hides while the screen is locked or when the service stops so the user is
 *   never stranded on a dark lock screen.
 */
internal class ScreenCurtain(private val service: AccessibilityService) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager? by lazy {
        service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }

    private var overlayView: View? = null
    private var layoutParams: LayoutParams? = null

    @Volatile
    private var enabled = false

    @Volatile
    private var deviceLocked = false

    @Volatile
    private var visible = false

    @Volatile
    private var captureLiftActive = false

    fun isVisible(): Boolean = visible

    fun isEnabled(): Boolean = enabled

    fun setEnabled(wantEnabled: Boolean) {
        enabled = wantEnabled
        applyState()
    }

    fun onLockStateChanged(locked: Boolean) {
        deviceLocked = locked
        applyState()
    }

    fun updateSize() {
        mainHandler.post {
            if (!visible) return@post
            val view = overlayView ?: return@post
            val params = layoutParams ?: return@post
            applyCurtainSize(params)
            try {
                windowManager?.updateViewLayout(view, params)
            } catch (t: Throwable) {
                DiagnosticLog.add("screenCurtain updateSize failed: ${t.javaClass.simpleName}")
            }
        }
    }

    /**
     * Prepares the screen for an accessibility screenshot (for OCR / image description):
     * - API 34+: keeps the curtain active because `takeScreenshotOfWindow` excludes overlays.
     * - API 30–33: lifts the curtain cleanly for a few milliseconds, invokes [runCapture] once
     *   the display frame settles, and calls `restore()` when done (with a safety timeout guard).
     */
    fun captureWithCurtainHandled(
        windowId: Int,
        callback: (Bitmap?) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && windowId >= 0) {
            takeWindowShot(windowId, callback)
            return
        }
        val wasVisible = visible
        if (!wasVisible) {
            takeDisplayShot(callback)
            return
        }

        val restored = AtomicBoolean(false)
        fun restoreCurtain() {
            if (restored.compareAndSet(false, true)) {
                captureLiftActive = false
                applyState()
            }
        }

        captureLiftActive = true
        applyState()
        // Safety restore so an aborted OEM callback can never leave the curtain stuck off.
        mainHandler.postDelayed({ restoreCurtain() }, CAPTURE_LIFT_TIMEOUT_MS)
        mainHandler.postDelayed({
            takeDisplayShot { bitmap ->
                restoreCurtain()
                callback(bitmap)
            }
        }, CAPTURE_LIFT_SETTLE_MS)
    }

    fun destroy() {
        enabled = false
        captureLiftActive = false
        runOnMainSync {
            removeOverlayLocked()
        }
    }

    private fun applyState() {
        val shouldShow = enabled && !deviceLocked && !captureLiftActive
        mainHandler.post {
            if (shouldShow && !visible) {
                showOverlayLocked()
            } else if (!shouldShow && visible) {
                removeOverlayLocked()
            }
        }
    }

    private fun showOverlayLocked() {
        val wm = windowManager ?: return
        val params = layoutParams ?: buildLayoutParams().also { layoutParams = it }
        applyCurtainSize(params)
        val view = overlayView ?: View(service).apply {
            setBackgroundColor(Color.BLACK)
        }.also { overlayView = it }

        try {
            if (view.windowToken == null) {
                wm.addView(view, params)
            }
            visible = true
            DiagnosticLog.info("screenCurtain shown (${params.width}x${params.height} sdk=${Build.VERSION.SDK_INT})")
        } catch (t: Throwable) {
            visible = false
            DiagnosticLog.add("screenCurtain show failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun removeOverlayLocked() {
        val view = overlayView ?: run {
            visible = false
            return
        }
        try {
            if (view.isAttachedToWindow) {
                windowManager?.removeViewImmediate(view)
            }
        } catch (t: Throwable) {
            DiagnosticLog.detailed("screenCurtain remove ignored: ${t.javaClass.simpleName}")
        } finally {
            visible = false
            DiagnosticLog.detailed("screenCurtain hidden")
        }
    }

    private fun buildLayoutParams(): LayoutParams = LayoutParams().apply {
        type = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        flags = LayoutParams.FLAG_NOT_FOCUSABLE or
            LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_FULLSCREEN or
            LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN
        format = PixelFormat.OPAQUE
        dimAmount = CURTAIN_DIM_AMOUNT
        screenBrightness = CURTAIN_BRIGHTNESS
    }

    private fun applyCurtainSize(params: LayoutParams) {
        val wm = windowManager ?: return
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val cutout = metrics.windowInsets.getInsets(WindowInsets.Type.displayCutout())
            bounds.width() to (bounds.height() + cutout.top + cutout.bottom)
        } else {
            val pt = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(pt)
            pt.x to pt.y
        }
        // Leaving 1 pixel uncovered matches TalkBack (b/404312072) so Android does not kill wake locks.
        params.width = w.coerceAtLeast(100)
        params.height = (h - 1).coerceAtLeast(100)
    }

    private fun takeWindowShot(windowId: Int, callback: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            takeDisplayShot(callback)
            return
        }
        try {
            service.takeScreenshotOfWindow(
                windowId,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bmp = toSoftwareBitmap(screenshot)
                        callback(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        DiagnosticLog.add("takeScreenshotOfWindow failed code=$errorCode")
                        callback(null)
                    }
                },
            )
        } catch (t: Throwable) {
            DiagnosticLog.add("takeScreenshotOfWindow error: ${t.javaClass.simpleName}")
            callback(null)
        }
    }

    private fun takeDisplayShot(callback: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null)
            return
        }
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bmp = toSoftwareBitmap(screenshot)
                        callback(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        DiagnosticLog.add("takeScreenshot failed code=$errorCode")
                        callback(null)
                    }
                },
            )
        } catch (t: Throwable) {
            DiagnosticLog.add("takeScreenshot error: ${t.javaClass.simpleName}")
            callback(null)
        }
    }

    private fun toSoftwareBitmap(result: AccessibilityService.ScreenshotResult): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val hw = result.hardwareBuffer
        return try {
            val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
            wrapped?.copy(Bitmap.Config.ARGB_8888, false)?.also { wrapped.recycle() }
        } catch (t: Throwable) {
            DiagnosticLog.add("screenshot decode failed: ${t.javaClass.simpleName}")
            null
        } finally {
            try {
                hw.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(1500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val CURTAIN_DIM_AMOUNT = 0.9f
        const val CURTAIN_BRIGHTNESS = 0.05f
        const val CAPTURE_LIFT_SETTLE_MS = 60L
        const val CAPTURE_LIFT_TIMEOUT_MS = 1200L
    }
}
