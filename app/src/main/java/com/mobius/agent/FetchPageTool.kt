package com.mobius.agent

import com.mobius.core.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * FetchPageTool — reads a web page directly over HTTP (GET only).
 * Tool name: "fetch_page". Args: {"url": "<http(s) URL>"}.
 *
 * Why this exists (v9.2.4, Fitur 2): the accessibility screen reader cannot
 * read pages that draw their own interface (Alibaba, some WebViews) — the
 * reader sees <50 chars and the agent answers "no readable text". This tool
 * bypasses the screen entirely: it fetches the page's HTML over the network
 * and extracts the visible text + prices from it, so agents/skills can answer
 * "cari harga termurah" and similar page-content questions.
 *
 * READ-ONLY by design: plain HTTP GET, no POST/PUT/DELETE, no cookies, no
 * credentials, only the URL the caller asked for (http/https only — any other
 * scheme is rejected). Every failure is a ToolResult(success=false) with a
 * clear message — never an exception that kills the agent loop or the skill
 * run. The caller (SkillRunner / PlanningAgent) treats a failed fetch as one
 * failed step, not a crash.
 *
 * Pure helpers ([htmlToText], [extractPrices], [isHttpUrl]) are unit-testable
 * without network; only [fetch] touches the network (on Dispatchers.IO).
 */
object FetchPageTool {

    const val TOOL_NAME = "fetch_page"

    /** Per-leg network timeout (connect + read). */
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 15_000

    /** Max readable text returned to the caller (the LLM / skill vars). */
    const val MAX_TEXT_CHARS = 8000

    /** Max prices returned in [ToolResult.data]. */
    const val MAX_PRICES = 20

    /** Cap on the raw HTML read, so a huge page cannot OOM the app. */
    const val MAX_HTML_CHARS = 2_000_000

    /** A plain browser UA: some shops refuse the default Java UA. */
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    /**
     * Fetches [url] and returns its readable text (max [maxChars]) as the
     * result message, plus any prices found in [ToolResult.data] as
     * {"0": "Rp135.152", "1": "Rp11.263", "count": "2"} (same indexed
     * convention as [ToolResult.data] documents). Never throws.
     */
    suspend fun fetch(url: String, maxChars: Int = MAX_TEXT_CHARS): ToolResult {
        val trimmed = url.trim()
        if (!isHttpUrl(trimmed)) {
            return ToolResult(
                false,
                "fetch_page: URL tidak valid atau bukan http/https: \"$trimmed\"",
            )
        }
        return try {
            withContext(Dispatchers.IO) { fetchBlocking(trimmed, maxChars) }
        } catch (e: Exception) {
            ToolResult(
                false,
                "fetch_page: gagal mengambil $trimmed (${e.javaClass.simpleName}: ${e.message ?: "tanpa pesan"})",
            )
        }
    }

    /** Blocking fetch body (runs on Dispatchers.IO via [fetch]). Never throws. */
    private fun fetchBlocking(url: String, maxChars: Int): ToolResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
            }
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) {
                return ToolResult(false, "fetch_page: HTTP $code untuk $url")
            }
            val charset = conn.contentType
                ?.split(";")
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                ?.substringAfter("=", "")
                ?.takeIf { it.isNotBlank() }
                ?: "UTF-8"
            val reader = BufferedReader(InputStreamReader(conn.inputStream, charset))
            val sb = StringBuilder()
            val buf = CharArray(8192)
            var total = 0
            while (total < MAX_HTML_CHARS) {
                val n = reader.read(buf, 0, minOf(buf.size, MAX_HTML_CHARS - total))
                if (n < 0) break
                sb.append(buf, 0, n)
                total += n
            }
            reader.close()
            return resultFromResponse(url, code, sb.toString(), maxChars)
        } catch (e: Exception) {
            ToolResult(
                false,
                "fetch_page: gagal mengambil $url (${e.javaClass.simpleName}: ${e.message ?: "tanpa pesan"})",
            )
        } finally {
            try { conn?.disconnect() } catch (_: Exception) { /* ignore */ }
        }
    }

    /**
     * Turns an HTTP response (status + raw HTML) into the tool result. Pure —
     * no network — so the fetch success path is unit-testable without a
     * server. [fetchBlocking] calls this after reading the body.
     */
    internal fun resultFromResponse(url: String, code: Int, html: String, maxChars: Int = MAX_TEXT_CHARS): ToolResult {
        if (code !in 200..299) {
            return ToolResult(false, "fetch_page: HTTP $code untuk $url")
        }
        if (html.isBlank()) {
            return ToolResult(false, "fetch_page: halaman kosong: $url")
        }
        val text = htmlToText(html).take(maxChars)
        val prices = extractPrices(text)
        val data = LinkedHashMap<String, String>()
        prices.forEachIndexed { i, p -> data[i.toString()] = p }
        data["count"] = prices.size.toString()
        return ToolResult(success = true, message = text, data = data)
    }

    /** True only for http/https URLs with a host. Anything else is rejected. */
    fun isHttpUrl(url: String): Boolean {
        val t = url.trim()
        if (t.isEmpty()) return false
        return try {
            val u = URL(t)
            (u.protocol == "http" || u.protocol == "https") && !u.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Extracts visible text from HTML: drops script/style blocks and comments,
     * turns block boundaries into line breaks (so words from different blocks
     * do not merge), strips all remaining tags, decodes entities, and
     * collapses whitespace / drops empty lines. Pure — no network.
     */
    fun htmlToText(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
        s = s.replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
        s = s.replace(Regex("(?s)<!--.*?-->"), " ")
        s = s.replace(Regex("(?i)</?(p|div|li|tr|h[1-6]|section|article|br|hr)[^>]*>"), "\n")
        s = s.replace(Regex("<[^>]+>"), " ")
        s = decodeEntities(s)
        return s.lines()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun decodeEntities(s: String): String {
        var out = s
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = out.replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        out = out.replace(Regex("(?i)&#x([0-9a-f]+);")) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        return out
    }

    /**
     * Finds prices in [text]. Matches currency-prefixed amounts only (Rp/IDR/
     * $/USD/€/£) so bare numbers (years, counts, quantities) are not mistaken
     * for prices. Indonesian thousand separators (Rp135.152, Rp11.263-18.772
     * ranges) and US ones ($1,299.00) are both handled. Order-preserving,
     * de-duplicated; a match that is a strict prefix of a longer match is
     * dropped (so "Rp135.15" never survives next to "Rp135.152"). Pure.
     */
    fun extractPrices(text: String, max: Int = MAX_PRICES): List<String> {
        val found = LinkedHashSet<String>()
        for (pattern in PRICE_PATTERNS) {
            for (m in pattern.findAll(text)) {
                found.add(m.value.trim().replace(Regex("\\s+"), " "))
                if (found.size >= max) break
            }
            if (found.size >= max) break
        }
        // Drop prefix-duplicates ("Rp135.15" next to "Rp135.152").
        val deduped = found.filter { v -> found.none { w -> w != v && w.startsWith(v) } }
        return deduped.take(max)
    }

    private val PRICE_PATTERNS = listOf(
        // Rp135.152 / Rp135.152,50 / Rp11.263-18.772 (range)
        Regex("Rp\\s?\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?(?:\\s*[-–]\\s*\\d{1,3}(?:[.,]\\d{3})*(?:[.,]\\d{1,2})?)?"),
        // Rp500 / Rp 99 (no thousand separator)
        Regex("Rp\\s?\\d+(?:[.,]\\d{1,2})?"),
        // IDR 25.000
        Regex("IDR\\s?\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?"),
        // $1,299.00
        Regex("\\$\\s?\\d{1,3}(?:,\\d{3})+(?:\\.\\d{2})?"),
        // $12.99 / $5
        Regex("\\$\\s?\\d+(?:\\.\\d{2})?"),
        // USD 49.99
        Regex("USD\\s?\\d{1,3}(?:,\\d{3})*(?:\\.\\d{2})?"),
        // €19,99
        Regex("€\\s?\\d{1,3}(?:[.,]\\d{3})*(?:[.,]\\d{2})?"),
        // £9.99
        Regex("£\\s?\\d{1,3}(?:,\\d{3})*(?:\\.\\d{2})?"),
    )
}
