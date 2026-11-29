package com.mobius.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v8.6 EARLY-STOP / DONE-GATE ([GoalChecker]).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.GoalCheckerTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji di sini: fungsi pemeriksa tujuan yang murni (pure Kotlin, tanpa
 * Android, tanpa LLM). Loop [PlanningAgent.execute] sendiri TIDAK diuji di
 * sini — ia butuh SystemClock (Android), AIRouter, dan Tool sungguhan, jadi
 * butuh Robolectric / perangkat (lihat Batasan di bawah).
 *
 * Batasan:
 * - Test ini membuktikan logika gate-nya benar, BUKAN bahwa PlanningAgent
 *   benar-benar memanggilnya di titik yang tepat — itu hanya bisa dibuktikan
 *   dengan membaca diff PlanningAgent.kt (pre-loop check + post-step check)
 *   atau dengan test perangkat / emulator.
 * - Tidak ada test "PlanningAgent berhenti setelah launchApp tanpa memanggil
 *   LLM lagi" di level unit: AIRouter dan Tool tidak bisa di-mock tanpa
 *   MockK/Robolectric (tidak ada di dependencies test saat ini).
 */
class GoalCheckerTest {

    // --- pureOpenAppTarget: tugas murni buka aplikasi -----------------------

    @Test
    fun `buka WhatsApp maps to com whatsapp`() {
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("buka WhatsApp"))
    }

    @Test
    fun `buka wa alias maps to com whatsapp`() {
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("buka wa"))
    }

    @Test
    fun `leading filler and trailing filler are allowed`() {
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("tolong buka WA dong"))
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("buka whatsapp sekarang"))
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("Buka WhatsApp!"))
    }

    @Test
    fun `open verb variants work`() {
        assertEquals("com.google.android.youtube", GoalChecker.pureOpenAppTarget("open YouTube"))
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("masuk ke whatsapp"))
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("buka aplikasi whatsapp"))
        assertEquals("com.whatsapp", GoalChecker.pureOpenAppTarget("bukain wa"))
    }

    @Test
    fun `two-word app names win over one-word names`() {
        assertEquals("com.google.android.calendar", GoalChecker.pureOpenAppTarget("buka google calendar"))
        assertEquals("com.google.android.apps.nbu.files", GoalChecker.pureOpenAppTarget("buka google files"))
        assertEquals("com.xiaomi.calendar", GoalChecker.pureOpenAppTarget("buka kalender"))
    }

    @Test
    fun `other known apps resolve`() {
        assertEquals("com.brave.browser", GoalChecker.pureOpenAppTarget("buka brave"))
        assertEquals("com.android.settings", GoalChecker.pureOpenAppTarget("buka pengaturan"))
        assertEquals("com.miui.gallery", GoalChecker.pureOpenAppTarget("buka galeri"))
        assertEquals("com.shopee.id", GoalChecker.pureOpenAppTarget("buka shopee"))
    }

    // --- pureOpenAppTarget: BUKAN tugas murni -> null (fail-closed) ----------

    @Test
    fun `multi-step task is not a pure open-app task`() {
        assertNull(GoalChecker.pureOpenAppTarget("buka whatsapp dan kirim pesan ke moko"))
        assertNull(GoalChecker.pureOpenAppTarget("buka whatsapp lalu balas pesan"))
        assertNull(GoalChecker.pureOpenAppTarget("buka wa dan balas moko"))
    }

    @Test
    fun `unknown app or extra words after app name return null`() {
        assertNull(GoalChecker.pureOpenAppTarget("buka aplikasi yang tadi"))
        assertNull(GoalChecker.pureOpenAppTarget("buka whatsapp business"))
        assertNull(GoalChecker.pureOpenAppTarget("buka jam 7"))
    }

    @Test
    fun `non-open requests return null`() {
        assertNull(GoalChecker.pureOpenAppTarget("kirim pesan whatsapp ke moko"))
        assertNull(GoalChecker.pureOpenAppTarget("buka"))
        assertNull(GoalChecker.pureOpenAppTarget(""))
        assertNull(GoalChecker.pureOpenAppTarget("ringkas halaman ini"))
    }

    // --- isOpenAppGoalAchieved: berhenti hanya bila bukti kuat --------------

    @Test
    fun `verified launchApp of the target stops the loop`() {
        assertTrue(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka WhatsApp",
                toolName = "launchApp",
                args = mapOf("package" to "com.whatsapp"),
                stepSucceeded = true,
                foregroundPackage = "com.whatsapp",
            ),
        )
    }

    @Test
    fun `unreadable foreground still stops on launchApp verification alone`() {
        // launchApp sukses = verifikasi foreground 3 detik (v7.8) sudah jalan;
        // re-check hanya ikat pinggang tambahan.
        assertTrue(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka wa",
                toolName = "launchApp",
                args = mapOf("package" to "com.whatsapp"),
                stepSucceeded = true,
                foregroundPackage = null,
            ),
        )
    }

    @Test
    fun `different foreground app does not stop`() {
        assertFalse(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka WhatsApp",
                toolName = "launchApp",
                args = mapOf("package" to "com.whatsapp"),
                stepSucceeded = true,
                foregroundPackage = "com.google.android.youtube",
            ),
        )
    }

    @Test
    fun `launching the wrong app does not stop`() {
        assertFalse(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka WhatsApp",
                toolName = "launchApp",
                args = mapOf("package" to "com.android.chrome"),
                stepSucceeded = true,
                foregroundPackage = "com.android.chrome",
            ),
        )
    }

    @Test
    fun `multi-step task never early-stops even after a verified launch`() {
        assertFalse(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka whatsapp dan kirim pesan ke moko",
                toolName = "launchApp",
                args = mapOf("package" to "com.whatsapp"),
                stepSucceeded = true,
                foregroundPackage = "com.whatsapp",
            ),
        )
    }

    @Test
    fun `other tools and failed steps never early-stop`() {
        assertFalse(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka WhatsApp",
                toolName = "tapText",
                args = mapOf("package" to "com.whatsapp", "text" to "Chats"),
                stepSucceeded = true,
                foregroundPackage = "com.whatsapp",
            ),
        )
        assertFalse(
            GoalChecker.isOpenAppGoalAchieved(
                userText = "buka WhatsApp",
                toolName = "launchApp",
                args = mapOf("package" to "com.whatsapp"),
                stepSucceeded = false,
                foregroundPackage = "com.whatsapp",
            ),
        )
    }
}
