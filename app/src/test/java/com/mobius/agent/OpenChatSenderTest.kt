package com.mobius.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for v9.2.3 Bug B (WA reply sender detection): the open-chat fallback
 * used to take the FIRST title-like screen text as the chat sender, with no length
 * limit — and one WhatsApp bubble is a single text node. On 29 Nov Tuan's ~2000-char
 * announcement itself became the "sender", so the confirm dialog showed that
 * announcement as the recipient (and the draft echoed it). Now only a SHORT
 * title-like text (<= 40 chars) can be the sender.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.OpenChatSenderTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 */
class OpenChatSenderTest {

    /** Tuan's real 29 Nov case: a ~2000-char message bubble listed before the title. */
    @Test fun longBubbleIsNotTheSender() {
        val bubble = "Selesai, Tuan — v9.2.2 sudah jadi dan terverifikasi. ".repeat(40)
        assertEquals(2120, bubble.length)
        val texts = listOf(bubble, "Muse", "22:36", "Selesai, Tuan — v9.2.2 sudah jadi.")
        assertEquals("Muse", ReplyWhatsAppAgent.pickChatSender(texts))
    }

    @Test fun titleFirstStillWins() {
        val texts = listOf("Muse", "Selesai, Tuan — v9.2.2 sudah jadi dan terverifikasi. ".repeat(40))
        assertEquals("Muse", ReplyWhatsAppAgent.pickChatSender(texts))
    }

    @Test fun noShortTitleFallsBackToWhatsAppChat() {
        val texts = listOf(
            "Selesai, Tuan — v9.2.2 sudah jadi dan terverifikasi. ".repeat(40),
            "Yang diperbaiki: multi-bahasa, ada pendeteksi bahasa baru.",
        )
        assertEquals("WhatsApp chat", ReplyWhatsAppAgent.pickChatSender(texts))
    }

    @Test fun emptyListFallsBackToWhatsAppChat() {
        assertEquals("WhatsApp chat", ReplyWhatsAppAgent.pickChatSender(emptyList()))
    }

    @Test fun fortyCharTitleIsAcceptedFortyOneIsNot() {
        val forty = "A".repeat(40)
        val fortyOne = "B".repeat(41)
        assertEquals(forty, ReplyWhatsAppAgent.pickChatSender(listOf(fortyOne, forty)))
        assertEquals("WhatsApp chat", ReplyWhatsAppAgent.pickChatSender(listOf(fortyOne)))
    }

    @Test fun uiChromeTimeAndDateAreNotTitles() {
        val texts = listOf("WhatsApp", "12:34", "29 November 2026", "Muse")
        assertEquals("Muse", ReplyWhatsAppAgent.pickChatSender(texts))
    }

    @Test fun groupNameWithSpacesIsAccepted() {
        assertEquals("Keluarga Besar", ReplyWhatsAppAgent.pickChatSender(listOf("Keluarga Besar")))
    }

    @Test fun senderIsTrimmed() {
        assertEquals("Muse", ReplyWhatsAppAgent.pickChatSender(listOf("  Muse  ")))
    }
}
