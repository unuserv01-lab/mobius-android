package com.mobius.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit test untuk v8.9 drawer (Riwayat pindah ke bawah Bubble mengambang +
 * expand/collapse inline).
 *
 * v9.0 — dua baris baru: Skills di antara Pengaturan dan Bubble
 * mengambang; Tema tepat di bawah Bubble mengambang, di atas Riwayat
 * (koreksi Tuan 27 Nov 18:57 — tema di drawer, bukan di Settings).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ui.DrawerModelTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji di sini: urutan baris murni dari [drawerRows] — fungsi
 * composable-nya sendiri (MobiusDrawer) TIDAK diuji di sini karena butuh
 * Compose UI test / perangkat; yang dibuktikan di perangkat adalah
 * tampilan + kliknya.
 */
class DrawerModelTest {

    // v9.0 — urutan penuh drawer (dipakai ketiga tes di bawah).
    private val collapsedOrder = listOf(
        DrawerRow(DrawerRowKind.NEW_CHAT),
        DrawerRow(DrawerRowKind.LOG),
        DrawerRow(DrawerRowKind.SETTINGS),
        DrawerRow(DrawerRowKind.SKILLS),
        DrawerRow(DrawerRowKind.BUBBLE_TOGGLE),
        DrawerRow(DrawerRowKind.THEME),
        DrawerRow(DrawerRowKind.HISTORY),
    )

    @Test
    fun `collapsed - Riwayat paling bawah setelah Tema dan Bubble mengambang`() {
        val rows = drawerRows(historyExpanded = false, sessionIds = listOf("s1", "s2"))
        assertEquals(collapsedOrder, rows)
    }

    @Test
    fun `v9_0 - Skills di antara Pengaturan dan Bubble mengambang`() {
        val kinds = drawerRows(historyExpanded = false, sessionIds = emptyList()).map { it.kind }
        assertEquals(
            listOf(DrawerRowKind.SETTINGS, DrawerRowKind.SKILLS, DrawerRowKind.BUBBLE_TOGGLE),
            kinds.subList(kinds.indexOf(DrawerRowKind.SETTINGS), kinds.indexOf(DrawerRowKind.BUBBLE_TOGGLE) + 1),
        )
    }

    @Test
    fun `v9_0 - Tema di bawah Bubble mengambang dan di atas Riwayat`() {
        val kinds = drawerRows(historyExpanded = false, sessionIds = emptyList()).map { it.kind }
        assertEquals(
            listOf(DrawerRowKind.BUBBLE_TOGGLE, DrawerRowKind.THEME, DrawerRowKind.HISTORY),
            kinds.subList(kinds.indexOf(DrawerRowKind.BUBBLE_TOGGLE), kinds.indexOf(DrawerRowKind.HISTORY) + 1),
        )
    }

    @Test
    fun `expanded - entri sesi muncul di bawah Riwayat dengan urutan yang sama`() {
        val rows = drawerRows(historyExpanded = true, sessionIds = listOf("s1", "s2", "s3"))
        assertEquals(
            collapsedOrder + listOf(
                DrawerRow(DrawerRowKind.HISTORY_ENTRY, sessionId = "s1"),
                DrawerRow(DrawerRowKind.HISTORY_ENTRY, sessionId = "s2"),
                DrawerRow(DrawerRowKind.HISTORY_ENTRY, sessionId = "s3"),
            ),
            rows,
        )
    }

    @Test
    fun `expanded tanpa sesi - tidak ada entri tambahan`() {
        val rows = drawerRows(historyExpanded = true, sessionIds = emptyList())
        assertEquals(collapsedOrder, rows)
    }
}
