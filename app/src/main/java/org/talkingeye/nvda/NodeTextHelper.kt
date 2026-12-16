package org.talkingeye.nvda

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Pure and Android node-label extraction helpers shared by ReaderService and JVM unit tests.
 *
 * Handles:
 * - `labeledBy` / `tooltipText` / `paneTitle` resolution in `ownLabel`
 * - Multi-stage child extraction (`includeActionable` + hidden-child fallback for custom tiles
 *   like MIUI Control Center `Switch` tiles whose inner TextViews have `isVisibleToUser = false`)
 * - Sibling tile label lookup when an icon/switch inside a small tile wrapper has no own/child label
 */
internal object NodeTextHelper {

    private val WEBVIEW_CLASS_HINTS = arrayOf("webkit.WebView", "WebView", "GeckoView")

    fun isWebViewClassName(className: CharSequence?): Boolean {
        val raw = className?.toString() ?: return false
        return WEBVIEW_CLASS_HINTS.any { raw.contains(it, ignoreCase = false) }
    }

    fun firstNonBlank(vararg candidates: String?): String? {
        for (value in candidates) {
            if (!value.isNullOrBlank()) return value.trim()
        }
        return null
    }

    fun isOnlyRoleOrState(
        label: String?,
        roleText: String?,
        stateTokens: List<String>,
    ): Boolean {
        val trimmed = label?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        if (!roleText.isNullOrBlank() && trimmed.equals(roleText.trim(), ignoreCase = true)) return true
        return stateTokens.any { token ->
            token.isNotBlank() && trimmed.equals(token.trim(), ignoreCase = true)
        }
    }

    fun extractOwnLabel(
        node: AccessibilityNodeInfo,
        depth: Int = 0,
        visited: MutableSet<AccessibilityNodeInfo>? = null,
    ): String? {
        val direct = firstNonBlank(
            node.contentDescription?.toString(),
            node.text?.toString(),
            node.hintText?.toString(),
        )
        if (direct != null) return direct

        if (depth < 2) {
            val seen = visited ?: HashSet<AccessibilityNodeInfo>(4)
            if (seen.add(node)) {
                val labeledBy = try {
                    node.labeledBy
                } catch (_: Throwable) {
                    null
                }
                if (labeledBy != null) {
                    val label = extractOwnLabel(labeledBy, depth + 1, seen)
                        ?: extractDirectDescendantLabel(labeledBy, maxDepth = 4)
                    if (label != null) return label
                }
                val extraLabels = extractLabeledByListSafe(node)
                if (!extraLabels.isNullOrEmpty()) {
                    val parts = ArrayList<String>(extraLabels.size)
                    for (lbl in extraLabels) {
                        val txt = extractOwnLabel(lbl, depth + 1, seen)
                            ?: extractDirectDescendantLabel(lbl, maxDepth = 4)
                        if (!txt.isNullOrBlank() && !parts.contains(txt)) parts.add(txt)
                    }
                    if (parts.isNotEmpty()) return parts.joinToString(", ")
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return firstNonBlank(
                node.tooltipText?.toString(),
                node.paneTitle?.toString(),
            )
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractLabeledByListSafe(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo>? {
        if (Build.VERSION.SDK_INT < 36) return null
        return try {
            val method = AccessibilityNodeInfo::class.java.getMethod("getLabeledByList")
            method.invoke(node) as? List<AccessibilityNodeInfo>
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractDirectDescendantLabel(
        node: AccessibilityNodeInfo,
        maxDepth: Int,
        depth: Int = 0,
        budget: IntArray = intArrayOf(0),
    ): String? {
        if (depth >= maxDepth) return null
        for (i in 0 until node.childCount) {
            if (budget[0]++ >= 64) return null
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            val direct = firstNonBlank(
                child.contentDescription?.toString(),
                child.text?.toString(),
                child.hintText?.toString(),
            )
            if (direct != null) return direct
            val nested = extractDirectDescendantLabel(child, maxDepth, depth + 1, budget)
            if (nested != null) return nested
        }
        return null
    }

    /**
     * Collects descriptive text from [node]'s subtree, falling back across:
     * 1) visible non-actionable descendants (standard Android layout),
     * 2) visible descendants including nested actionable items (notifications / compound cards),
     * 3) hidden (`!isVisibleToUser`) descendants ONLY for composite actionable controls that
     *    returned empty in passes 1–2 (such as MIUI Control Center `Switch` tiles).
     */
    fun extractDescendantText(
        node: AccessibilityNodeInfo,
        maxDepth: Int,
        maxNodes: Int,
        separator: String,
        isActionable: (AccessibilityNodeInfo) -> Boolean,
    ): String? {
        val parts = ArrayList<String>()
        gather(node, parts, 0, intArrayOf(0), maxDepth, maxNodes, includeActionable = false, includeInvisible = false, isActionable)
        if (parts.isEmpty()) {
            gather(node, parts, 0, intArrayOf(0), maxDepth, maxNodes, includeActionable = true, includeInvisible = false, isActionable)
        }
        if (parts.isEmpty() && node.childCount > 0 && (node.isClickable || node.isCheckable || node.isFocusable)) {
            gather(node, parts, 0, intArrayOf(0), maxDepth, maxNodes, includeActionable = true, includeInvisible = true, isActionable)
        }
        return if (parts.isEmpty()) null else parts.joinToString(separator)
    }

    private fun gather(
        node: AccessibilityNodeInfo,
        parts: MutableList<String>,
        depth: Int,
        budget: IntArray,
        maxDepth: Int,
        maxNodes: Int,
        includeActionable: Boolean,
        includeInvisible: Boolean,
        isActionable: (AccessibilityNodeInfo) -> Boolean,
    ) {
        if (depth >= maxDepth) return
        for (index in 0 until node.childCount) {
            if (budget[0] >= maxNodes) return
            val child = try {
                node.getChild(index)
            } catch (_: Throwable) {
                null
            } ?: continue
            budget[0]++

            if (!includeInvisible && !child.isVisibleToUser) continue
            if (!includeActionable && isActionable(child)) continue

            val label = extractOwnLabel(child)
            if (label != null && (parts.isEmpty() || parts.last() != label)) {
                parts.add(label)
            }
            gather(child, parts, depth + 1, budget, maxDepth, maxNodes, includeActionable, includeInvisible, isActionable)
        }
    }

    /**
     * Fallback for composite controls (e.g. MIUI Control Center tiles) where an interactive `Switch`
     * sits alongside its label `TextView` inside a small non-spanning parent `ViewGroup`.
     * Walks up at most 2 tight wrapper containers when a toggle/button still lacks a descriptive name.
     */
    fun extractSiblingTileLabel(
        node: AccessibilityNodeInfo,
        separator: String,
        isWindowSpanning: (AccessibilityNodeInfo) -> Boolean,
        isActionable: (AccessibilityNodeInfo) -> Boolean,
    ): String? {
        if (!(node.isCheckable || node.isClickable)) return null
        var cur: AccessibilityNodeInfo? = try { node.parent } catch (_: Throwable) { null }
        var climbed = 0
        while (cur != null && climbed < 2) {
            if (cur.isScrollable || isWindowSpanning(cur)) return null
            val childCount = cur.childCount
            if (childCount in 2..6) {
                var toggleSiblings = 0
                val siblingParts = ArrayList<String>(4)
                for (i in 0 until childCount) {
                    val sibling = try {
                        cur.getChild(i)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    if (sibling == node) continue
                    if (sibling.isCheckable) {
                        toggleSiblings++
                        if (toggleSiblings > 0) return null
                    }
                    val lbl = extractOwnLabel(sibling)
                        ?: extractDescendantText(sibling, maxDepth = 6, maxNodes = 48, separator = separator, isActionable = isActionable)
                    if (!lbl.isNullOrBlank() && !siblingParts.contains(lbl)) {
                        siblingParts.add(lbl)
                    }
                }
                if (siblingParts.isNotEmpty()) {
                    return siblingParts.joinToString(separator)
                }
            }
            cur = try { cur.parent } catch (_: Throwable) { null }
            climbed++
        }
        return null
    }

    /**
     * Privacy-safe node-tree metadata snapshot for blank interactive controls (never logs screen text).
     */
    fun structureDiag(node: AccessibilityNodeInfo, maxChildren: Int = 6): String {
        val sb = StringBuilder()
        sb.append("self=").append(node.className?.toString()?.substringAfterLast('.') ?: "?")
        sb.append("(vis=").append(node.isVisibleToUser)
        sb.append(",txt=").append(!node.text.isNullOrBlank())
        sb.append(",desc=").append(!node.contentDescription.isNullOrBlank())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            sb.append(",state=").append(!node.stateDescription.isNullOrBlank())
        }
        sb.append(",lblBy=").append(try { node.labeledBy != null } catch (_: Throwable) { false })
        sb.append(",ch=").append(node.childCount).append(')')

        val parent = try { node.parent } catch (_: Throwable) { null }
        if (parent != null) {
            sb.append(" parent=").append(parent.className?.toString()?.substringAfterLast('.') ?: "?")
            sb.append("(ch=").append(parent.childCount).append(')')
        }

        val count = minOf(node.childCount, maxChildren)
        if (count > 0) {
            sb.append(" kids=[")
            for (i in 0 until count) {
                if (i > 0) sb.append(';')
                val child = try { node.getChild(i) } catch (_: Throwable) { null }
                if (child == null) {
                    sb.append("null")
                } else {
                    sb.append(child.className?.toString()?.substringAfterLast('.') ?: "?")
                    sb.append(":v").append(if (child.isVisibleToUser) '1' else '0')
                    sb.append(":t").append(if (!child.text.isNullOrBlank()) '1' else '0')
                    sb.append(":d").append(if (!child.contentDescription.isNullOrBlank()) '1' else '0')
                    sb.append(":c").append(child.childCount)
                }
            }
            sb.append(']')
        }
        return sb.toString()
    }
}
