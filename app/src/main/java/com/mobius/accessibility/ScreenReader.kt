package com.mobius.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * (v7.9-repair) One node of the accessibility tree, copied out as plain data.
 * All fields are read off the live [AccessibilityNodeInfo] at snapshot time,
 * so the list stays valid after the node objects go stale — no live node is
 * ever kept or returned.
 *
 * Naming note: this is the PER-NODE record. The screen-level snapshot used
 * for change detection ([com.mobius.core.ScreenSnapshot] in Verification.kt:
 * set of texts + node count) already owns the name `ScreenSnapshot`, so this
 * record is called [ScreenNode] to avoid a same-name collision across
 * packages. A "rich screen snapshot" is a `List<ScreenNode>` (see
 * [ScreenReader.snapshot]) compressed by [ScreenReader.compressForAi].
 */
data class ScreenNode(
    /** Visible text, or null when the node has none (see [displayText]). */
    val text: String?,
    /** Accessibility label (icon buttons often have ONLY this, no [text]). */
    val contentDescription: String?,
    /** e.g. "com.whatsapp:id/entry", or null. */
    val viewId: String?,
    /** e.g. "android.widget.Button", or null. */
    val className: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    /** Bounds on screen (copied [Rect], not a live reference). */
    val bounds: Rect,
    val enabled: Boolean,
    /** [AccessibilityNodeInfo.isVisibleToUser]. */
    val visible: Boolean,
) {
    /**
     * The text the AI / user should see for this node: [text] when it has
     * real content, else [contentDescription]. A node whose text is blank
     * but whose description says something (icon-only button) is NOT
     * skipped — its description IS its text.
     */
    val displayText: String?
        get() = text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }

    /** True when the user can DO something with this node. */
    val isActionable: Boolean get() = clickable || editable
}

/**
 * (v7.9-repair) A [List] of [ScreenNode]s compressed for the AI: relevance-
 * ranked, deduplicated, capped at a character budget far above the old
 * 500-char truncation — but the counts travel with it, so the model knows
 * how much it did NOT see instead of silently getting 10 fragments.
 */
data class CompressedScreen(
    /** The text actually sent to the AI (header + one line per shown node). */
    val text: String,
    /** The shown node lines, without the header (for ToolResult data). */
    val lines: List<String>,
    /** Nodes collected from the tree (before dedup / budget). */
    val totalNodes: Int,
    /** Nodes whose text made it into [text]. */
    val shownNodes: Int,
    /** Nodes with unique text cut by the character budget (NOT dedup). */
    val truncatedNodes: Int,
    /** Identical-text duplicates removed (kept the most relevant copy). */
    val deduplicatedNodes: Int,
)

/**
 * Reads other apps' screens through the AccessibilityService. All lookups are scoped to one package
 * so we never act on (or read) a different app than the one the task is about.
 *
 * NO screenshot / OCR fallback exists here on purpose: capturing the screen
 * needs the user's capture consent and must respect secure windows, so a
 * silent screenshot path is never built. Everything below reads only the
 * accessibility tree the user already enabled.
 */
class ScreenReader(private val service: AccessibilityService) {

    /** Root node of the window that belongs to [pkg], or null if that app is not on screen. */
    fun rootFor(pkg: String): AccessibilityNodeInfo? {
        try {
            for (window in service.windows) {
                val root = window.root ?: continue
                if (root.packageName?.toString() == pkg) return root
            }
        } catch (e: Exception) {
            // windows can throw while the screen is changing; fall through to the active window
        }
        return service.rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }
    }

    /** Which package owns the active window right now. */
    fun currentPackage(): String? = service.rootInActiveWindow?.packageName?.toString()

    /**
     * v7.7 bug 4b — true when a software keyboard (IME) window is showing.
     * Primary check is the window TYPE ([AccessibilityWindowInfo.TYPE_INPUT_METHOD]),
     * not a package name, so it works for any keyboard. The package-name
     * fallback covers the case where the window list itself is unavailable:
     * when the keyboard is up, the active window belongs to the IME.
     */
    fun isKeyboardVisible(): Boolean {
        try {
            if (service.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
                return true
            }
        } catch (e: Exception) {
            // windows can throw while the screen is changing; fall through
        }
        return currentPackage() in IME_PACKAGES
    }

    /** Plain-text dump of visible texts (debugging aid / possible prompt context). */
    fun readScreen(pkg: String, limit: Int = 200): List<String> =
        collectTexts(pkg, nodeBudget = 500, limit = limit)

    /**
     * v8.7 — reading-optimized page text for the summarize agent ("ringkas
     * halaman ini"). Same tree walk as [readScreen] but with a 10x node
     * budget (web trees run to thousands of nodes) and [DocumentText.select]
     * picking long-form body copy over chrome/nav labels, capped at
     * [maxChars]. Returns "" when the app is not on screen.
     */
    fun readDocument(pkg: String, maxChars: Int = 8000): String {
        val texts = collectTexts(pkg, nodeBudget = 5000, limit = 1000)
        return DocumentText.select(texts, maxChars)
    }

    /** Shared tree walk: collects visible texts (or content descriptions). */
    private fun collectTexts(pkg: String, nodeBudget: Int, limit: Int): List<String> {
        val out = mutableListOf<String>()
        val root = rootFor(pkg) ?: return out
        walk(root, intArrayOf(nodeBudget)) { node ->
            // (v7.9-repair) Blank text must NOT hide the description: the old
            // `node.text ?: node.contentDescription` kept a blank-but-non-null
            // text and threw the description away with it. Text wins only
            // when it is non-blank, else the description is the text.
            val s = node.text?.toString()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            s?.let { out += it }
            out.size >= limit
        }
        return out
    }

    /**
     * (v7.9-repair) The rich snapshot: every node that carries text OR a
     * content description, as plain [ScreenNode] data (see its KDoc for the
     * stale-node note). Nodes with neither are skipped as rows but still
     * traversed — their children may carry text. [limit] caps NODES VISITED
     * in the tree walk (default 500), not texts returned; a screen with more
     * nodes than that is cut off depth-first, top of the tree first.
     */
    fun snapshot(pkg: String, limit: Int = 500): List<ScreenNode> {
        val out = mutableListOf<ScreenNode>()
        val root = rootFor(pkg) ?: return out
        walk(root, intArrayOf(limit.coerceAtLeast(1))) { node ->
            val bounds = Rect()
            runCatching { node.getBoundsInScreen(bounds) }
            val text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            // Fallback: a node with no text but a description still counts —
            // icon-only buttons live or die by their description.
            if (text != null || desc != null) {
                out += ScreenNode(
                    text = text,
                    contentDescription = desc,
                    viewId = node.viewIdResourceName,
                    className = node.className?.toString(),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    bounds = bounds,
                    enabled = node.isEnabled,
                    visible = node.isVisibleToUser,
                )
            }
            out.size >= limit
        }
        return out
    }

    /**
     * (v7.9-repair) Compresses [nodes] into what the AI actually gets. NEVER
     * send the raw node list: relevance first, then dedup, then a character
     * budget — with the counts in the header so truncation is visible.
     *
     * Ranking (stable, so equal scores keep tree order): editable fields
     * first (where the user types), then clickable nodes (what can be
     * tapped), then other visible text; invisible nodes last. Identical
     * display texts are deduplicated (keep the most relevant copy — WebView
     * trees repeat the same node text). Lines are added until [maxChars];
     * the rest are counted as truncated, never silently dropped. A line that
     * alone would bust the budget is hard-cut to what is left, so the budget
     * is a hard cap, not an estimate.
     */
    fun compressForAi(nodes: List<ScreenNode>, maxChars: Int = 4000): CompressedScreen {
        val total = nodes.size
        if (total == 0) {
            return CompressedScreen(
                text = "Layar: 0 elemen.",
                lines = emptyList(),
                totalNodes = 0,
                shownNodes = 0,
                truncatedNodes = 0,
                deduplicatedNodes = 0,
            )
        }
        val ranked = nodes.sortedWith(
            compareByDescending<ScreenNode> { it.editable }
                .thenByDescending { it.clickable }
                .thenByDescending { it.visible }
                .thenByDescending { it.displayText != null },
        )
        // Header length is reserved up front (computed with the widest
        // possible counts, including the optional dedup clause, so the
        // final header can only be shorter).
        val headerReserve = "Layar: $total elemen ($total ditampilkan, $total terpotong, $total duplikat dihapus).\n".length
        val lineBudget = (maxChars - headerReserve).coerceAtLeast(0)
        val seen = HashSet<String>()
        val lines = ArrayList<String>()
        var used = 0
        var shown = 0
        var deduped = 0
        var skipped = 0 // nodes with no display text at all (cannot happen from snapshot(), only from hand-built lists)
        for (node in ranked) {
            val text = node.displayText?.trim() ?: run { skipped++; continue }
            if (!seen.add(text)) {
                deduped++ // identical text, keep first (most relevant) copy
                continue
            }
            val marker = when {
                node.editable -> "[input] "
                node.clickable -> "[klik] "
                else -> ""
            }
            val line = marker + text
            val cost = line.length + 1 // +1 for the newline
            if (used + cost <= lineBudget) {
                lines += line
                used += cost
                shown++
            } else if (lines.isEmpty() && lineBudget > 0) {
                // Nothing shown yet and one line alone busts the budget:
                // hard-cut that one line to the room left, instead of
                // returning an empty observation.
                lines += line.take(lineBudget - 1)
                used = lineBudget
                shown = 1
                break
            } else {
                break // rest counts as truncated
            }
        }
        // "Terpotong" = unique text the budget cut off. Duplicates and
        // text-less nodes are counted separately, so the numbers always add
        // up: total = shown + truncated + deduplicated + skipped.
        val truncated = (total - shown - deduped - skipped).coerceAtLeast(0)
        val header = "Layar: $total elemen ($shown ditampilkan, $truncated terpotong" +
            (if (deduped > 0) ", $deduped duplikat dihapus" else "") + ").\n"
        val text = (header + lines.joinToString("\n")).take(maxChars)
        return CompressedScreen(
            text = text,
            lines = lines.toList(),
            totalNodes = total,
            shownNodes = shown,
            truncatedNodes = truncated,
            deduplicatedNodes = deduped,
        )
    }

    /** Snapshot + compress in one call: the enriched observation for the AI. */
    fun snapshotText(pkg: String, nodeLimit: Int = 500, maxChars: Int = 4000): CompressedScreen =
        compressForAi(snapshot(pkg, nodeLimit), maxChars)

    fun find(pkg: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = rootFor(pkg) ?: return null
        var found: AccessibilityNodeInfo? = null
        walk(root, intArrayOf(800)) { node ->
            if (predicate(node)) {
                found = node
                true
            } else false
        }
        return found
    }

    fun findByIdSuffix(pkg: String, suffix: String): AccessibilityNodeInfo? =
        find(pkg) { it.viewIdResourceName?.endsWith(suffix) == true }

    /** Exact match on visible text OR content description (icon-only buttons have no text). */
    fun findByText(pkg: String, text: String): AccessibilityNodeInfo? =
        find(pkg) { node ->
            node.text?.toString()?.equals(text, ignoreCase = true) == true ||
                node.contentDescription?.toString()?.equals(text, ignoreCase = true) == true
        }

    /** First node whose visible text OR content description CONTAINS [text] (case-insensitive). */
    fun findByTextContains(pkg: String, text: String): AccessibilityNodeInfo? =
        find(pkg) { node ->
            node.text?.toString()?.contains(text, ignoreCase = true) == true ||
                node.contentDescription?.toString()?.contains(text, ignoreCase = true) == true
        }

    /** All nodes matching [predicate], up to [limit]. */
    fun findAll(pkg: String, predicate: (AccessibilityNodeInfo) -> Boolean, limit: Int = 50): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val root = rootFor(pkg) ?: return out
        walk(root, intArrayOf(1000)) { node ->
            if (predicate(node)) out += node
            out.size >= limit
        }
        return out
    }

    /** First node that can scroll (a list, a feed, a web view). */
    fun findScrollable(pkg: String): AccessibilityNodeInfo? = find(pkg) { it.isScrollable }

    /** First editable field on screen (any app's text input, not just a chat box). */
    fun findEditable(pkg: String): AccessibilityNodeInfo? = find(pkg) { it.isEditable }

    /** WhatsApp's message box: id ".../entry", else the first editable field. */
    fun findChatInput(pkg: String): AccessibilityNodeInfo? =
        findByIdSuffix(pkg, ":id/entry") ?: find(pkg) { it.isEditable }

    /**
     * WhatsApp's Send button. Deliberately strict: the node must be labelled Send (in a few
     * languages). WhatsApp reuses the same slot for the voice-message button, and we must never
     * press that one, so an unlabelled/unknown button is treated as "not found".
     */
    fun findSendButton(pkg: String): AccessibilityNodeInfo? = find(pkg) { node ->
        val label = node.contentDescription?.toString()?.trim()?.lowercase()
        node.isClickable && label != null && label in SEND_LABELS
    }

    /** Depth-first walk. [visit] returns true to stop. [budget] caps total nodes visited.
     * (v8.3 hardening) [depth] caps recursion depth at [MAX_WALK_DEPTH]: a pathological
     * tree deeper than that would otherwise overflow the stack and kill the whole process.
     * A node at the depth cap is still visited, only its children are not descended into. */
    private fun walk(node: AccessibilityNodeInfo, budget: IntArray, depth: Int = 0, visit: (AccessibilityNodeInfo) -> Boolean): Boolean {
        if (budget[0]-- <= 0) return true
        if (visit(node)) return true
        if (depth >= MAX_WALK_DEPTH) return false
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (walk(child, budget, depth + 1, visit)) return true
        }
        return false
    }

    private companion object {
        /** (v8.3 hardening) Max depth of the accessibility-tree walk — see [walk]. */
        const val MAX_WALK_DEPTH = 60

        val SEND_LABELS = setOf("send", "kirim", "enviar", "envoyer", "senden", "invia")

        /**
         * Known keyboard packages (fallback for [isKeyboardVisible] only).
         * Gboard is what Tuan uses; the Xiaomi entries are best-effort —
         * the TYPE_INPUT_METHOD check above is what normally catches them.
         */
        val IME_PACKAGES = setOf(
            "com.google.android.inputmethod.latin", // Gboard
            "com.sohu.inputmethod.sogou.xiaomi", // Sogou input (some Xiaomi ROMs)
            "com.xiaomi.inputmethod", // Xiaomi keyboard (some ROMs)
        )
    }
}
