package com.mobius.ai

import com.mobius.agent.TaskContext
import com.mobius.core.Skill
import com.mobius.core.SkillOutcome
import com.mobius.notification.CapturedNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v9.2.2 multi-language: bahasa output AI mengikuti bahasa yang
 * diminta eksplisit di perintah, bukan terkunci ke pengaturan aplikasi (EN/ID).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ai.RequestedLanguageTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji di sini: deteksi bahasa dari teks perintah ([PromptBuilder.requestedLanguage])
 * + aturan bahasa di prompt balasan/ringkasan. Prompt-nya sendiri yang dikirim ke model
 * TIDAK diuji di perangkat — tes ini membuktikan prompt yang dibangun membawa bahasa
 * yang benar; perilaku model di HP Tuan tetap butuh tes langsung (ringkas halaman
 * dengan "bahasa jepang" dan lihat hasilnya).
 */
class RequestedLanguageTest {

    // -- requestedLanguage: Indonesian phrasings --------------------------------

    @Test fun japaneseIndonesian() {
        assertEquals(
            "Japanese",
            PromptBuilder.requestedLanguage("ringkas halaman ini menggunakan bahasa jepang")
        )
    }

    @Test fun koreanIndonesian() {
        assertEquals(
            "Korean",
            PromptBuilder.requestedLanguage("tolong balas dalam bahasa Korea")
        )
    }

    @Test fun arabicIndonesian() {
        assertEquals("Arabic", PromptBuilder.requestedLanguage("jawab dalam bahasa Arab"))
    }

    @Test fun germanIndonesian() {
        assertEquals("German", PromptBuilder.requestedLanguage("balas pakai bahasa Jerman"))
    }

    @Test fun mandarinIndonesian() {
        assertEquals("Chinese", PromptBuilder.requestedLanguage("tulis dalam bahasa Mandarin"))
    }

    @Test fun turkishIndonesian() {
        assertEquals("Turkish", PromptBuilder.requestedLanguage("balas dengan bahasa Turki"))
    }

    // -- requestedLanguage: English phrasings -----------------------------------

    @Test fun russianEnglish() {
        assertEquals(
            "Russian",
            PromptBuilder.requestedLanguage("reply with Russian language")
        )
    }

    @Test fun russianTypoStillMatches() {
        // Tuan's real command (29 Nov): "langunge" typo — the "with Russian" part still matches.
        assertEquals(
            "Russian",
            PromptBuilder.requestedLanguage("reply last message in this page with Russian langunge")
        )
    }

    @Test fun frenchEnglish() {
        assertEquals("French", PromptBuilder.requestedLanguage("summarize in French"))
    }

    @Test fun spanishEnglish() {
        assertEquals("Spanish", PromptBuilder.requestedLanguage("reply in Spanish please"))
    }

    @Test fun italianEnglish() {
        assertEquals("Italian", PromptBuilder.requestedLanguage("summarize this page in Italian"))
    }

    @Test fun japaneseTo() {
        assertEquals("Japanese", PromptBuilder.requestedLanguage("translate to Japanese"))
    }

    // -- requestedLanguage: no language named -> null (caller falls back to app language) --

    @Test fun noLanguagePlainSummarize() {
        assertNull(PromptBuilder.requestedLanguage("summarize this page"))
    }

    @Test fun noLanguagePlainIndonesian() {
        assertNull(PromptBuilder.requestedLanguage("ringkas halaman ini"))
    }

    @Test fun noLanguageGreeting() {
        assertNull(PromptBuilder.requestedLanguage("apa kabar?"))
    }

    @Test fun bareMentionDoesNotCount() {
        // A page ABOUT Japan is not a request for Japanese output.
        assertNull(PromptBuilder.requestedLanguage("ringkas halaman tentang Jepang"))
    }

    // -- replyPrompt: explicit language beats the "same language" rule -----------

    private fun ctx(userText: String) = TaskContext(
        taskId = "t1",
        userText = userText,
        foregroundApp = "com.whatsapp",
        recentNotifications = emptyList(),
        time = "Mon 2026-11-30 10:00",
        recentTasks = emptyList(),
    )

    private fun msg() = CapturedNotification(
        key = "k1",
        packageName = "com.whatsapp",
        sender = "Muse",
        text = "Halo, apa kabar?",
        postTime = 0L,
        contentIntent = null,
    )

    @Test fun replyPromptUsesRequestedLanguage() {
        val prompt = PromptBuilder.replyPrompt("reply with Russian language", msg(), ctx("reply with Russian language"))
        assertTrue(prompt.contains("reply in Russian"))
    }

    @Test fun replyPromptKeepsSameLanguageRuleWhenNoLanguageNamed() {
        val prompt = PromptBuilder.replyPrompt("balas pesan ini", msg(), ctx("balas pesan ini"))
        assertTrue(prompt.contains("reply in the same language as the message"))
    }

    // -- summarizePrompt / skillSummaryPrompt carry the language -----------------

    @Test fun summarizePromptCarriesLanguage() {
        val prompt = PromptBuilder.summarizePrompt("Isi halaman...", "Japanese", ctx("x"))
        assertTrue(prompt.contains("in Japanese"))
    }

    @Test fun skillSummaryPromptUsesGivenLanguage() {
        val skill = Skill(
            id = "s1", name = "Test", description = "d",
            triggers = emptyList(), params = emptyList(), steps = emptyList(),
        )
        val outcome = SkillOutcome(true, false, "ok", emptyList(), mapOf("price" to "100"))
        val prompt = PromptBuilder.skillSummaryPrompt(skill, outcome, "Korean")
        assertTrue(prompt.contains("in Korean"))
    }

    @Test fun skillSummaryPromptDefaultKeepsOldWording() {
        val skill = Skill(
            id = "s1", name = "Test", description = "d",
            triggers = emptyList(), params = emptyList(), steps = emptyList(),
        )
        val outcome = SkillOutcome(true, false, "ok", emptyList(), emptyMap())
        val prompt = PromptBuilder.skillSummaryPrompt(skill, outcome)
        assertTrue(prompt.contains("in the user's language"))
    }
}
