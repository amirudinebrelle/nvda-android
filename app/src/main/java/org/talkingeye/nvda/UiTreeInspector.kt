package org.talkingeye.nvda

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Non-blocking deep UI accessibility tree inspector.
 *
 * Walks every window from root to deepest descendant on a dedicated background thread
 * (never touching the main thread or navigation thread) and writes a structured report
 * into DiagnosticLog so inaccessible third-party/OEM screens can be diagnosed offline.
 */
internal object UiTreeInspector {

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "talkingeye-inspector").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(false)

    data class DumpSummary(
        val windowCount: Int,
        val nodeCount: Int,
        val maxDepth: Int,
        val elapsedMs: Long,
    )

    fun inspectAsync(
        windowsProvider: () -> List<AccessibilityWindowInfo>,
        onFinished: (DumpSummary?) -> Unit,
    ) {
        if (!running.compareAndSet(false, true)) {
            onFinished(null)
            return
        }
        worker.execute {
            val started = System.currentTimeMillis()
            try {
                val windows = windowsProvider()
                val summary = dumpWindows(windows) { line ->
                    DiagnosticLog.info(line)
                }
                onFinished(summary.copy(elapsedMs = (System.currentTimeMillis() - started).coerceAtLeast(0L)))
            } catch (t: Throwable) {
                DiagnosticLog.add("treeInspector failed: ${t.javaClass.simpleName}: ${t.message}")
                onFinished(null)
            } finally {
                running.set(false)
            }
        }
    }

    fun dumpWindows(
        windows: List<AccessibilityWindowInfo>,
        maxNodesPerWindow: Int = 1500,
        emit: (String) -> Unit,
    ): DumpSummary {
        var totalNodes = 0
        var deepest = 0
        emit("[TREE] === UI Tree Inspection Start (windows=${windows.size}) ===")
        for ((wIdx, win) in windows.withIndex()) {
            val winRect = Rect().also {
                try {
                    win.getBoundsInScreen(it)
                } catch (_: Throwable) {
                }
            }
            val title = try {
                win.title?.toString()?.take(60) ?: ""
            } catch (_: Throwable) {
                ""
            }
            val root = try {
                win.root
            } catch (_: Throwable) {
                null
            }
            val pkg = root?.packageName?.toString() ?: "?"
            emit(
                "[TREE] win#$wIdx id=${win.id} type=${win.type} active=${win.isActive} focused=${win.isFocused} pkg=$pkg bounds=[${winRect.left},${winRect.top},${winRect.right},${winRect.bottom}] title=\"$title\"",
            )
            if (root == null) {
                emit("[TREE]   (root=null)")
                continue
            }
            val visited = HashSet<AccessibilityNodeInfo>(128)
            val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            stack.addLast(root to 0)
            var count = 0
            while (stack.isNotEmpty() && count < maxNodesPerWindow) {
                val (node, depth) = stack.removeLast()
                if (!visited.add(node)) continue
                count++
                totalNodes++
                if (depth > deepest) deepest = depth
                emit(formatNodeLine(node, depth))
                for (i in node.childCount - 1 downTo 0) {
                    val child = try {
                        node.getChild(i)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    stack.addLast(child to depth + 1)
                }
            }
            if (stack.isNotEmpty()) {
                emit("[TREE]   (truncated at $maxNodesPerWindow nodes)")
            }
        }
        emit("[TREE] === UI Tree Inspection End (nodes=$totalNodes maxDepth=$deepest) ===")
        return DumpSummary(windows.size, totalNodes, deepest, 0L)
    }

    fun formatNodeLine(node: AccessibilityNodeInfo, depth: Int): String {
        val indent = "  ".repeat(depth.coerceAtMost(24))
        val cls = node.className?.toString()?.substringAfterLast('.') ?: "?"
        val id = try {
            node.viewIdResourceName?.substringAfterLast('/') ?: ""
        } catch (_: Throwable) {
            ""
        }
        val rect = Rect().also {
            try {
                node.getBoundsInScreen(it)
            } catch (_: Throwable) {
            }
        }
        val flags = buildFlags(node)
        val imp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            node.isImportantForAccessibility
        } else {
            true
        }
        val hasLabeledBy = try {
            node.labeledBy != null
        } catch (_: Throwable) {
            false
        }
        val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.stateDescription?.toString()
        } else {
            null
        }
        val preview = buildTextPreview(
            isPassword = node.isPassword,
            text = node.text?.toString(),
            desc = node.contentDescription?.toString(),
            state = stateDesc,
            hint = node.hintText?.toString(),
        )
        return "[TREE] $indent[$depth] $cls" +
            (if (id.isNotEmpty()) " id=$id" else "") +
            " vis=${node.isVisibleToUser} imp=$imp flags=[$flags] gran=${node.movementGranularities} ch=${node.childCount} lblBy=$hasLabeledBy" +
            " b=[${rect.left},${rect.top},${rect.right},${rect.bottom}]" +
            (if (preview.isNotEmpty()) " $preview" else "")
    }

    fun buildTextPreview(
        isPassword: Boolean,
        text: String?,
        desc: String?,
        state: String?,
        hint: String?,
    ): String {
        if (isPassword) return "txt=<redacted-password>"
        val parts = ArrayList<String>(4)
        if (!text.isNullOrBlank()) parts.add("txt=\"${sanitizePreview(text)}\"")
        if (!desc.isNullOrBlank()) parts.add("desc=\"${sanitizePreview(desc)}\"")
        if (!state.isNullOrBlank()) parts.add("state=\"${sanitizePreview(state)}\"")
        if (!hint.isNullOrBlank()) parts.add("hint=\"${sanitizePreview(hint)}\"")
        return parts.joinToString(" ")
    }

    private fun sanitizePreview(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(80)

    private fun buildFlags(node: AccessibilityNodeInfo): String = buildString {
        if (node.isClickable) append('C')
        if (node.isLongClickable) append('L')
        if (node.isFocusable) append('F')
        if (node.isScrollable) append('S')
        if (node.isCheckable) append('K')
        if (node.isChecked) append('+')
        if (node.isEditable) append('E')
        if (node.isPassword) append('P')
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading) append('H')
        if (node.rangeInfo != null) append('R')
        if (node.isAccessibilityFocused) append('*')
    }
}
