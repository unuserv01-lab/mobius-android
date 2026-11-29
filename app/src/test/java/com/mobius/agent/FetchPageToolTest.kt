package com.mobius.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for FetchPageTool (v9.2.4, Fitur 2): read a web page directly
 * over HTTP so agents/skills can read pages the accessibility reader cannot
 * (Alibaba, WebViews that draw their own interface).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.FetchPageToolTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * What these tests can and cannot prove: the pure helpers (htmlToText,
 * extractPrices, isHttpUrl) are fully proven here, and the fetch success
 * path is proven via [FetchPageTool.resultFromResponse] (direct response
 * parsing, no server — `com.sun.net.httpserver` is not on the Android
 * unit-test classpath). Whether a real shop (Alibaba) actually serves
 * readable HTML to this tool's User-Agent — and whether its prices survive
 * the fetch — still needs a live test on Tuan's phone against the real site.
 */
class FetchPageToolTest {

    // --- htmlToText ------------------------------------------------------

    @Test
    fun `htmlToText strips tags and keeps visible text`() {
        val html = "<html><head><title>Toko</title></head>" +
            "<body><h1>Sepatu Lari</h1><p>Harga murah sekali.</p></body></html>"
        val text = FetchPageTool.htmlToText(html)
        assertTrue(text.contains("Sepatu Lari"))
        assertTrue(text.contains("Harga murah sekali."))
        assertFalse(text.contains("<"))
        assertFalse(text.contains(">"))
    }

    @Test
    fun `htmlToText removes script and style blocks`() {
        val html = "<html><head><style>.a{color:red}</style>" +
            "<script>var secret = 123; alert('x');</script></head>" +
            "<body><p>Teks asli.</p></body></html>"
        val text = FetchPageTool.htmlToText(html)
        assertTrue(text.contains("Teks asli."))
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("color:red"))
        assertFalse(text.contains("alert"))
    }

    @Test
    fun `htmlToText decodes entities`() {
        val html = "<p>Sepatu &amp; Sandal &nbsp; &#39;diskon&#39; &quot;50%&quot; &#65;</p>"
        val text = FetchPageTool.htmlToText(html)
        assertTrue(text.contains("Sepatu & Sandal"))
        assertTrue(text.contains("'diskon'"))
        assertTrue(text.contains("\"50%\""))
        assertTrue(text.contains("A"))
    }

    @Test
    fun `htmlToText keeps block boundaries so words do not merge`() {
        val html = "<div>Harga</div><div>Rp135.152</div><p>Sepatu</p><p>Lari</p>"
        val text = FetchPageTool.htmlToText(html)
        assertFalse(text.contains("HargaRp135.152"))
        assertFalse(text.contains("SepatuLari"))
        assertTrue(text.contains("Harga"))
        assertTrue(text.contains("Rp135.152"))
    }

    // --- extractPrices ---------------------------------------------------

    @Test
    fun `extractPrices finds Indonesian rupiah prices and ranges`() {
        val text = "Sepatu Rp135.152 dan sandal Rp11.263-18.772, kaos Rp500, tas IDR 25.000."
        val prices = FetchPageTool.extractPrices(text)
        assertTrue(prices.contains("Rp135.152"))
        assertTrue(prices.contains("Rp11.263-18.772"))
        assertTrue(prices.contains("Rp500"))
        assertTrue(prices.contains("IDR 25.000"))
    }

    @Test
    fun `extractPrices finds dollar prices`() {
        val text = "Shoes \$12.99, boots \$1,299.00, hat \$5, watch USD 49.99."
        val prices = FetchPageTool.extractPrices(text)
        assertTrue(prices.contains("\$12.99"))
        assertTrue(prices.contains("\$1,299.00"))
        assertTrue(prices.contains("\$5"))
        assertTrue(prices.contains("USD 49.99"))
    }

    @Test
    fun `extractPrices does not emit prefix duplicates`() {
        // "Rp135.152" must not also yield the shorter prefix "Rp135.15".
        val prices = FetchPageTool.extractPrices("Harga Rp135.152 saja.")
        assertEquals(listOf("Rp135.152"), prices)
    }

    @Test
    fun `extractPrices ignores bare numbers without currency`() {
        val text = "Tahun 2017, ada 42 barang, diskon 50 persen, ukuran 38-42."
        assertTrue(FetchPageTool.extractPrices(text).isEmpty())
    }

    @Test
    fun `extractPrices respects the max cap and preserves order`() {
        val text = "Rp10.000 Rp20.000 Rp30.000 Rp40.000 Rp50.000"
        val prices = FetchPageTool.extractPrices(text, max = 3)
        assertEquals(listOf("Rp10.000", "Rp20.000", "Rp30.000"), prices)
    }

    // --- isHttpUrl ---------------------------------------------------------

    @Test
    fun `isHttpUrl accepts http and https with a host only`() {
        assertTrue(FetchPageTool.isHttpUrl("https://www.alibaba.com/item/123"))
        assertTrue(FetchPageTool.isHttpUrl("http://example.com/"))
        assertFalse(FetchPageTool.isHttpUrl("file:///sdcard/page.html"))
        assertFalse(FetchPageTool.isHttpUrl("javascript:alert(1)"))
        assertFalse(FetchPageTool.isHttpUrl("ftp://example.com/x"))
        assertFalse(FetchPageTool.isHttpUrl("not a url"))
        assertFalse(FetchPageTool.isHttpUrl(""))
        assertFalse(FetchPageTool.isHttpUrl("https://"))
    }

    // --- fetch (error paths — no network needed) ---------------------------

    @Test
    fun `fetch rejects a non-http URL with a clear error, never throws`() = runBlocking {
        val result = FetchPageTool.fetch("file:///sdcard/page.html")
        assertFalse(result.success)
        assertTrue(result.message.contains("fetch_page"))
        assertTrue(result.message.contains("http"))
    }

    @Test
    fun `fetch unknown host returns an error result, never throws`() = runBlocking {
        val result = FetchPageTool.fetch("https://nonexistent.invalid/")
        assertFalse(result.success)
        assertTrue(result.message.contains("fetch_page"))
    }

    // --- fetch result parsing (no network — direct response parsing) ------

    @Test
    fun `resultFromResponse returns text and prices from an HTTP page`() {
        val html = "<html><body><h1>Sepatu Lari</h1>" +
            "<p>Harga sepatu Rp135.152 dan Rp11.263.</p>" +
            "<script>var x = 1;</script></body></html>"
        val result = FetchPageTool.resultFromResponse("http://127.0.0.1/page", 200, html)
        assertTrue(result.success)
        assertTrue(result.message.contains("Sepatu Lari"))
        assertTrue(result.message.contains("Harga sepatu"))
        assertFalse(result.message.contains("var x"))
        assertEquals("2", result.data["count"])
        assertEquals("Rp135.152", result.data["0"])
        assertEquals("Rp11.263", result.data["1"])
    }

    @Test
    fun `resultFromResponse truncates long text to maxChars`() {
        val filler = "kata ".repeat(200) // ~1000 chars of filler
        val html = "<html><body><p>Harga sepatu Rp135.152.</p><p>$filler</p></body></html>"
        val result = FetchPageTool.resultFromResponse("http://127.0.0.1/page", 200, html, maxChars = 60)
        assertTrue(result.success)
        assertTrue(result.message.length <= 60)
        // The price is in the first line, so it survives the truncation.
        assertEquals("Rp135.152", result.data["0"])
    }

    @Test
    fun `resultFromResponse returns a clear error for HTTP errors`() {
        val result = FetchPageTool.resultFromResponse("http://127.0.0.1/page", 404, "<p>ok</p>")
        assertFalse(result.success)
        assertTrue(result.message.contains("404"))
    }

    @Test
    fun `resultFromResponse rejects a blank page`() {
        val result = FetchPageTool.resultFromResponse("http://127.0.0.1/page", 200, "   ")
        assertFalse(result.success)
        assertTrue(result.message.contains("kosong"))
    }
}
