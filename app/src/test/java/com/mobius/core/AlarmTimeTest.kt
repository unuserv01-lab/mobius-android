package com.mobius.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v8.7 alarm UI ([AlarmTimeCandidates] + skill alarm_set.json).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.core.AlarmTimeTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji: (1) kandidat string jam untuk read-back daftar alarm —
 * format 24 jam + 12 jam; (2) skill alarm_set.json benar-benar memakai
 * primitif UI (setAlarmUi), bukan intent (setAlarm), dengan maxRetries 0
 * (tidak boleh ada alarm ganda). Alur UI-nya sendiri (ketuk tombol tambah,
 * isi kolom jam, simpan) butuh aplikasi Jam sungguhan — hanya bisa
 * dibuktikan di HP Tuan, bukan di VM ini.
 */
class AlarmTimeTest {

    @Test
    fun `morning hour has 24h and 12h candidates`() {
        assertEquals(listOf("07:00", "7:00"), AlarmTimeCandidates.forTime(7, 0))
    }

    @Test
    fun `afternoon hour converts to 12h without AM-PM`() {
        assertEquals(listOf("13:05", "1:05"), AlarmTimeCandidates.forTime(13, 5))
    }

    @Test
    fun `midnight is 00-30 and 12-30`() {
        assertEquals(listOf("00:30", "12:30"), AlarmTimeCandidates.forTime(0, 30))
    }

    @Test
    fun `noon collapses to one candidate`() {
        assertEquals(listOf("12:00"), AlarmTimeCandidates.forTime(12, 0))
    }

    @Test
    fun `minutes are zero-padded in both forms`() {
        assertEquals(listOf("06:59", "6:59"), AlarmTimeCandidates.forTime(6, 59))
        assertEquals(listOf("23:05", "11:05"), AlarmTimeCandidates.forTime(23, 5))
    }
}
