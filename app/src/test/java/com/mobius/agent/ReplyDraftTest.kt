package com.mobius.agent

import com.mobius.ai.PromptBuilder
import com.mobius.notification.CapturedNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v9.2.3 Bug A (WA reply draft echo): the quoted message in the
 * reply prompt is cut to ~200 chars, the prompt carries an explicit anti-echo
 * rule, and the echo guard rejects drafts that reproduce the message instead of
 * answering it.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.ReplyDraftTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * What these tests can and cannot prove: they prove the prompt carries a short
 * quote + the anti-echo rule, and that the guard flags echo drafts. Whether the
 * small model (Lebrel DeepSeek Flash) actually obeys the rule on Tuan's phone
 * still needs a live test — the fallback generic reply exists for exactly that.
 */
class ReplyDraftTest {

    private fun ctx(userText: String) = TaskContext(
        taskId = "t1",
        userText = userText,
        foregroundApp = "com.whatsapp",
        recentNotifications = emptyList(),
        time = "Mon 2026-11-30 10:00",
        recentTasks = emptyList(),
    )

    /** Tuan's real 29 Nov case: a long announcement (>500 chars) as the message. */
    private fun longMsg() = CapturedNotification(
        key = "k1",
        packageName = "com.whatsapp",
        sender = "Muse",
        text = "Selesai, Tuan — v9.2.2 sudah jadi dan terverifikasi. Dua bug diperbaiki dalam satu build. " +
            "Yang diperbaiki: multi-bahasa, ada pendeteksi bahasa baru. Kalau perintah Tuan menyebut bahasa, " +
            "output AI memakai bahasa itu. 17 bahasa didukung. Kalau tidak disebut, baru pakai bahasa pengaturan " +
            "aplikasi. Berlaku untuk ringkas halaman, balas WA, dan ringkasan skill. Verifikasi: 21 tes bahasa " +
            "baru lolos, 0 gagal. Suite penuh 124/125. Build sukses. Tanda tangan 46a5 sama persis dengan v9.2.1, " +
            "jadi ini update biasa, tidak perlu uninstall. Link berlaku sampai 1 Des 22:36 WIB. " +
            "Install di atas v9.2.1 saja, data aplikasi tidak perlu dimasukkan ulang karena ini update.",
        postTime = 0L,
        contentIntent = null,
    )

    // -- replyPrompt: short quote + anti-echo rule --------------------------------

    @Test fun longMessageQuoteIsCutToAbout200Chars() {
        val prompt = PromptBuilder.replyPrompt(
            "balas pesan terakhir di halaman ini menggunakan bahasa jepang",
            longMsg(), ctx("balas pesan terakhir di halaman ini menggunakan bahasa jepang"),
        )
        // Start of the message is quoted (the model sees what to answer)...
        assertTrue(prompt.contains("Selesai, Tuan"))
        // ...but the tail of the long message is NOT in the prompt any more.
        assertFalse(prompt.contains("tidak perlu dimasukkan ulang"))
        assertFalse(prompt.contains("Link berlaku sampai 1 Des"))
    }

    @Test fun replyPromptCarriesAntiEchoRule() {
        val prompt = PromptBuilder.replyPrompt(
            "balas pesan terakhir di halaman ini menggunakan bahasa jepang",
            longMsg(), ctx("balas pesan terakhir di halaman ini menggunakan bahasa jepang"),
        )
        assertTrue(prompt.contains("Do NOT repeat, quote, or paraphrase the message above"))
        assertTrue(prompt.contains("reply in Japanese"))
    }

    @Test fun replyPromptRetryEmphasizesNewReply() {
        val prompt = PromptBuilder.replyPrompt(
            "balas pesan terakhir di halaman ini menggunakan bahasa jepang",
            longMsg(), ctx("balas pesan terakhir di halaman ini menggunakan bahasa jepang"),
            emphasizeNewReply = true,
        )
        assertTrue(prompt.contains("only repeated the message"))
        assertTrue(prompt.contains("Write a completely NEW reply"))
    }

    @Test fun shortMessageIsQuotedWhole() {
        val short = CapturedNotification(
            key = "k2", packageName = "com.whatsapp", sender = "Muse",
            text = "Halo, apa kabar?", postTime = 0L, contentIntent = null,
        )
        val prompt = PromptBuilder.replyPrompt("balas pesan ini", short, ctx("balas pesan ini"))
        assertTrue(prompt.contains("Halo, apa kabar?"))
    }

    // -- echo guard: prefix echo ---------------------------------------------------

    @Test fun prefixEchoIsRejected() {
        val message = longMsg().text
        // Draft that starts with the message's beginning (the 29 Nov failure mode).
        val draft = message.take(150)
        assertTrue(ReplyWhatsAppAgent.isEchoDraft(draft, message))
    }

    @Test fun shortPrefixIsNotEcho() {
        // A short draft that merely starts with a common word is not an echo.
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("Baik, terima kasih!", longMsg().text))
    }

    // -- echo guard: word-overlap paraphrase ---------------------------------------

    @Test fun paraphraseEchoIsRejected() {
        val message = "v9.2.2 sudah jadi dan terverifikasi, dua bug diperbaiki dalam satu build"
        val draft = "v9.2.2 sudah jadi dan terverifikasi, dua bug diperbaiki"
        assertTrue(ReplyWhatsAppAgent.isEchoDraft(draft, message))
    }

    @Test fun genuineReplyWithFewSharedWordsIsNotEcho() {
        val message = longMsg().text
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("Baik, saya setuju dengan rencana itu.", message))
    }

    @Test fun oneWordReplySkipsWordTest() {
        // 1–3 word replies cannot be judged by word overlap — and are real replies.
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("OK", longMsg().text))
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("ありがとう", longMsg().text))
    }

    @Test fun emptyDraftIsNotEcho() {
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("", longMsg().text))
        assertFalse(ReplyWhatsAppAgent.isEchoDraft("   ", longMsg().text))
    }

    // -- generic fallback reply -----------------------------------------------------

    @Test fun genericReplyJapanese() {
        assertEquals("ありがとうございます、承知しました。", PromptBuilder.genericReply("Japanese"))
    }

    @Test fun genericReplyIndonesian() {
        assertEquals("Baik, terima kasih!", PromptBuilder.genericReply("Bahasa Indonesia"))
    }

    @Test fun genericReplyUnknownFallsBackToEnglish() {
        assertEquals("Got it, thanks!", PromptBuilder.genericReply("Klingon"))
    }
}
