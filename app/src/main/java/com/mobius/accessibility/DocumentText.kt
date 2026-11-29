package com.mobius.accessibility

/**
 * v8.7 — reading-optimized text selection for "ringkas halaman ini".
 *
 * ROOT CAUSE (bug baca halaman, blocker demo): the old summarize path used
 * [ScreenReader.readScreen], which returns the FIRST N texts in tree order
 * (walk capped at 500 nodes, 200 texts). On a real web page (Chrome/WebView
 * tree: thousands of nodes) the first texts are browser chrome + site
 * header/nav — the article body sits beyond the cap, so the AI "summarized"
 * nav labels instead of the article. The enriched path ([ScreenReader.
 * snapshotText]) has the opposite bias for reading: it ranks clickable /
 * editable nodes FIRST, so a 4000-char budget is eaten by nav links while
 * plain article paragraphs rank last and get truncated out.
 *
 * Selection rule (deterministic, no heuristics about any one app): body copy
 * is LONG, chrome/nav labels are SHORT. Keep texts of at least
 * [MIN_PARAGRAPH_CHARS]; if that leaves too little to summarize (a chat
 * screen, a list of short items), fall back to all collected texts — the
 * old behavior — instead of returning nothing. Pure Kotlin, no Android:
 * unit-tested in DocumentTextTest.
 */
object DocumentText {

    /** A text this long is body copy, not a nav label, button, or tab title. */
    const val MIN_PARAGRAPH_CHARS = 40

    /** Below this the screen holds only labels/buttons — not a summarizable page. */
    const val MIN_READABLE_CHARS = 50

    /**
     * Picks the readable page text out of [texts] (tree order), capped at
     * [maxChars] and cut at a text boundary (never mid-paragraph unless one
     * paragraph alone exceeds the budget).
     */
    fun select(texts: List<String>, maxChars: Int = 8000): String {
        val cleaned = texts.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isEmpty()) return ""
        val longForm = cleaned.filter { it.length >= MIN_PARAGRAPH_CHARS }
        // Long-form wins when it can carry a summary; otherwise keep
        // everything (chat/list screens have no long paragraphs at all).
        val chosen =
            if (longForm.joinToString("\n").length >= MIN_READABLE_CHARS) longForm else cleaned
        val out = StringBuilder()
        for (t in chosen) {
            if (out.isEmpty()) {
                out.append(t.take(maxChars))
                if (out.length >= maxChars) break
                continue
            }
            if (out.length + 1 + t.length <= maxChars) {
                out.append('\n').append(t)
            } else {
                break
            }
        }
        return out.toString().trim()
    }
}
