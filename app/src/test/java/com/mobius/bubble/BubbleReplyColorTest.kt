package com.mobius.bubble

import androidx.compose.material3.contentColorFor
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit test untuk v8.7 bug warna teks balasan bubble (27 Nov 2026).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.bubble.BubbleReplyColorTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Bagian 1 — MEKANISME (runtime, melawan Material3 1.3.1 sungguhan):
 * membuktikan kenapa balasan kadang tampil HITAM di atas bubble gelap.
 * Bagian 2 — PENJAGA SUMBER: memastikan perbaikan (provider
 * LocalContentColor + warna eksplisit di teks balasan) tetap ada di kode.
 * Tidak ada Robolectric di proyek ini, jadi tampilan Compose-nya sendiri
 * tidak bisa dirender di JVM — penjaga sumber adalah satu-satunya
 * penangkap regresi di level unit. Pembuktian visual tetap butuh HP Tuan.
 */
class BubbleReplyColorTest {

    // Skema gelap MOBIUS (MainActivity.MobiusColors): surface #17122E,
    // onSurface #F2EDFF (tulang terang).
    private val scheme = darkColorScheme(
        surface = Color(0xFF17122E),
        onSurface = Color(0xFFF2EDFF),
    )

    // --- Bagian 1: mekanisme root cause -------------------------------------

    @Test
    fun `exact scheme color maps to its on-color`() {
        assertEquals(
            Color(0xFFF2EDFF),
            scheme.contentColorFor(Color(0xFF17122E)),
        )
    }

    @Test
    fun `alpha-modified surface maps to Unspecified - the black-text bug`() {
        // Panel bubble memakai surface.copy(alpha = 0.75f). Warna itu TIDAK
        // sama persis dengan warna skema mana pun, jadi contentColorFor
        // mengembalikan Color.Unspecified — dan Text() tanpa warna eksplisit
        // merender HITAM di atas latar gelap. Inilah yang dilaporkan Tuan.
        assertEquals(
            "surface 0.75 alpha harus Unspecified (bukan onSurface)",
            Color.Unspecified,
            scheme.contentColorFor(Color(0xFF17122E).copy(alpha = 0.75f)),
        )
        assertEquals(
            "surface 0.93 alpha (chip status) juga Unspecified",
            Color.Unspecified,
            scheme.contentColorFor(Color(0xFF17122E).copy(alpha = 0.93f)),
        )
    }

    // --- Bagian 2: penjaga sumber -------------------------------------------

    private fun readSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/java/$relativePath"),
            File("app/src/main/java/$relativePath"),
        )
        val found = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "$relativePath tidak ditemukan — jalankan tes dari module dir " +
                    "(./gradlew testDebugUnitTest). Dicari: ${candidates.joinToString()}",
            )
        return found.readText()
    }

    private fun assertRegionContains(
        source: String,
        anchor: String,
        needle: String,
        linesAfter: Int,
        what: String,
    ) {
        val idx = source.indexOf(anchor)
        assertTrue("jangkar tidak ditemukan: $anchor", idx >= 0)
        val region = source.substring(idx).lineSequence().take(linesAfter).joinToString("\n")
        assertTrue("$what — tidak ditemukan \"$needle\" setelah \"$anchor\"", needle in region)
    }

    @Test
    fun `MobiusTheme provides onSurface as default content color`() {
        val src = readSource("com/mobius/ui/MainActivity.kt")
        val themeIdx = src.indexOf("fun MobiusTheme(")
        assertTrue("MobiusTheme tidak ditemukan", themeIdx >= 0)
        val region = src.substring(themeIdx).lineSequence().take(25).joinToString("\n")
        assertTrue(
            "MobiusTheme harus menyediakan LocalContentColor onSurface (root fix bug teks hitam)",
            "LocalContentColor provides MaterialTheme.colorScheme.onSurface" in region,
        )
    }

    @Test
    fun `bubble panel provides onSurface inside its Surface`() {
        val src = readSource("com/mobius/bubble/BubbleInput.kt")
        assertTrue(
            "BubblePanel harus menyediakan LocalContentColor onSurface di dalam Surface-nya",
            "CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface)" in src,
        )
    }

    @Test
    fun `long reply Result text has an explicit light color`() {
        val src = readSource("com/mobius/bubble/BubbleInput.kt")
        // v8.9 — teks balasan dibungkus SelectionContainer (bisa di-copy);
        // warna terang eksplisit tetap ada di dalam, satu tingkat lebih dalam.
        assertRegionContains(
            src,
            "is PanelState.Result -> SelectionContainer {",
            "color = MaterialTheme.colorScheme.onSurface",
            8,
            "Teks balasan panjang (PanelState.Result) harus memakai warna terang eksplisit",
        )
    }

    @Test
    fun `plan and confirm texts have explicit light colors`() {
        val src = readSource("com/mobius/bubble/BubbleInput.kt")
        assertRegionContains(
            src, "strings.panel.planTitle",
            "color = MaterialTheme.colorScheme.onSurface", 1,
            "Judul kartu rencana harus memakai warna terang eksplisit",
        )
        assertRegionContains(
            src, "strings.panel.confirmTitle.format(state.sender)",
            "color = MaterialTheme.colorScheme.onSurface", 1,
            "Judul konfirmasi kirim harus memakai warna terang eksplisit",
        )
    }

    @Test
    fun `chat history empty text has an explicit light color`() {
        val src = readSource("com/mobius/ui/ChatHistoryView.kt")
        assertRegionContains(
            src, "strings.panel.chatEmpty",
            "color = MaterialTheme.colorScheme.onSurface", 6,
            "Teks kosong riwayat chat harus memakai warna terang eksplisit",
        )
    }

    @Test
    fun `approval card description has an explicit light color`() {
        val src = readSource("com/mobius/ui/ApprovalCard.kt")
        assertRegionContains(
            src, "Text(request.description",
            "color = MaterialTheme.colorScheme.onSurface", 1,
            "Deskripsi kartu approval harus memakai warna terang eksplisit",
        )
    }
}
