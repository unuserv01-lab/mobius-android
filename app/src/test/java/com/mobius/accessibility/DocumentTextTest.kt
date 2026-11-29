package com.mobius.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v8.7 baca halaman ([DocumentText.select]).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.accessibility.DocumentTextTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji: logika seleksi teks bacaan yang murni (pure Kotlin, tanpa
 * Android). Test ini MEMBUKTIKAN perbaikan bug baca halaman di level logika:
 * pada halaman web, paragraf artikel (panjang) harus menang atas label
 * navigasi/chrome (pendek). Pembuktian ujung-ke-ujung di halaman Chrome
 * asli tetap butuh HP Tuan — tidak ada emulator di VM ini.
 */
class DocumentTextTest {

    // Teks halaman web seperti yang dikembalikan readScreen (urutan tree):
    // chrome browser, nav situs, lalu isi artikel.
    private fun webPageTexts(): List<String> = listOf(
        "Search or type web address",
        "Home",
        "News",
        "Sports",
        "Entertainment",
        "Technology",
        "About Us",
        "Contact",
        "Privacy Policy",
        "Advertisement",
        "Breaking: Scientists Discover New Way To Store Solar Energy Overnight",
        "Researchers at the National Laboratory announced on Tuesday that a new " +
            "battery chemistry can store solar energy for up to eighteen hours with " +
            "almost no loss, a result the team calls a turning point for renewable grids.",
        "The team tested the cells for six months across desert heat and freezing " +
            "nights. In every run the cells kept more than ninety percent of their " +
            "charge, while the previous design lost a third of its energy by morning.",
        "Related articles",
        "Most read",
        "Subscribe to our newsletter",
        "© 2026 Example News",
    )

    @Test
    fun `article paragraphs win over chrome and nav labels`() {
        val out = DocumentText.select(webPageTexts())
        assertTrue("paragraf artikel harus ada di hasil", "battery chemistry" in out)
        assertTrue("paragraf kedua harus ada di hasil", "six months across desert heat" in out)
        assertFalse("label nav tidak boleh ada di hasil", "Privacy Policy" in out)
        assertFalse("chrome browser tidak boleh ada di hasil", "Search or type web address" in out)
        assertFalse("label pendek tidak boleh ada di hasil", "Most read" in out)
    }

    @Test
    fun `headline is kept because it is long enough`() {
        val out = DocumentText.select(webPageTexts())
        assertTrue("headline panjang adalah isi, bukan nav", "Scientists Discover New Way" in out)
    }

    @Test
    fun `duplicate texts are kept once`() {
        val out = DocumentText.select(
            listOf(
                "This paragraph is long enough to count as body copy for the test.",
                "This paragraph is long enough to count as body copy for the test.",
                "Another paragraph that is also long enough to count as body copy here.",
            ),
        )
        assertEquals(1, out.split("This paragraph is long enough").size - 1)
    }

    @Test
    fun `short-only screens fall back to all texts instead of nothing`() {
        // Layar chat / daftar: tidak ada paragraf panjang — perilaku lama
        // (semua teks) dipertahankan supaya "ringkas halaman ini" di WA
        // tetap bisa jalan.
        val out = DocumentText.select(listOf("Moko", "Halo", "Besok jadi?", "Jam 9 pagi", "Oke"))
        assertTrue("teks pendek tetap dikembalikan sebagai fallback", "Besok jadi?" in out)
        assertTrue("fallback harus memuat semua teks pendek", "Moko" in out)
    }

    @Test
    fun `empty input returns empty`() {
        assertEquals("", DocumentText.select(emptyList()))
        assertEquals("", DocumentText.select(listOf("   ", "", "  ")))
    }

    @Test
    fun `maxChars cuts at a text boundary`() {
        val long = "A".repeat(100)
        val out = DocumentText.select(listOf(long, "B".repeat(100)), maxChars = 120)
        assertTrue("paragraf pertama harus utuh", out.startsWith("A".repeat(100)))
        assertFalse("paragraf kedua harus terpotong habis", "B" in out)
        assertTrue("hasil tidak boleh melebihi batas", out.length <= 120)
    }

    @Test
    fun `a single paragraph longer than maxChars is hard-cut`() {
        val out = DocumentText.select(listOf("X".repeat(200)), maxChars = 80)
        assertEquals(80, out.length)
    }
}
