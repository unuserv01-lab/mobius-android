package com.mobius.ui

/**
 * v8.9 — model murni urutan baris drawer (pure Kotlin, tanpa Android,
 * tanpa Compose) supaya urutannya bisa diuji unit test.
 *
 * Urutan yang disetujui Tuan (27 Nov 2026): Percakapan baru, Log,
 * Pengaturan, pemisah, Bubble mengambang, lalu Riwayat PALING BAWAH.
 * Riwayat adalah baris expand/collapse: bila dibuka, entri sesi muncul
 * di bawah baris Riwayat (urutan sesi = apa adanya dari
 * observeSessionSummaries(): terbaru dulu).
 *
 * v9.0 — dua baris baru: "Skills" di antara Pengaturan dan Bubble
 * mengambang (halaman daftar skill + Tambah Skill), dan "Tema"
 * (Gelap/Terang) tepat di BAWAH Bubble mengambang, di atas Riwayat
 * (koreksi Tuan 27 Nov 18:57 — tema di drawer, BUKAN di Settings).
 */
enum class DrawerRowKind {
    NEW_CHAT,
    LOG,
    SETTINGS,
    SKILLS,
    BUBBLE_TOGGLE,
    THEME,
    HISTORY,
    HISTORY_ENTRY,
}

/** Satu baris drawer. [sessionId] hanya terisi untuk HISTORY_ENTRY. */
data class DrawerRow(val kind: DrawerRowKind, val sessionId: String? = null)

/**
 * Baris drawer dalam urutan tampil.
 *
 * @param historyExpanded true bila baris Riwayat sedang dibuka.
 * @param sessionIds id sesi riwayat, terbaru dulu (boleh kosong).
 */
fun drawerRows(historyExpanded: Boolean, sessionIds: List<String>): List<DrawerRow> {
    val rows = mutableListOf(
        DrawerRow(DrawerRowKind.NEW_CHAT),
        DrawerRow(DrawerRowKind.LOG),
        DrawerRow(DrawerRowKind.SETTINGS),
        DrawerRow(DrawerRowKind.SKILLS),
        DrawerRow(DrawerRowKind.BUBBLE_TOGGLE),
        DrawerRow(DrawerRowKind.THEME),
        DrawerRow(DrawerRowKind.HISTORY),
    )
    if (historyExpanded) {
        sessionIds.forEach { id ->
            rows.add(DrawerRow(DrawerRowKind.HISTORY_ENTRY, sessionId = id))
        }
    }
    return rows
}
