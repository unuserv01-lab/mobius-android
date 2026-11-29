package com.mobius.core

// ChatMessage / TaskTrailEntry / RoutingLogEntry need no import: this
// test lives in the same package (com.mobius.core, MemoryStore.kt).
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v9.0 — export rendering (CSV / Markdown / TXT / wrap).
 *
 * Pure JVM: renderCsv/renderMarkdown/renderTxt/wrap take plain rows, no
 * Android objects. renderPdf (android.graphics.pdf.PdfDocument) is NOT
 * unit-testable on the JVM — it is verified on the device (export a chat
 * to PDF and open it).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.core.ChatExportTest"`
 * (Gradle 8.9 cache binary, never ./gradlew — see AGENTS.md.)
 */
class ChatExportTest {

    private val rows = listOf(
        ChatExport.ExportRow("2026-11-27 10:00", "User", "Hello, MOBIUS"),
        ChatExport.ExportRow("2026-11-27 10:01", "MOBIUS", "Hi! How can I help?"),
        ChatExport.ExportRow("2026-11-27 10:02", "User", "Price with, comma and \"quote\"\nand newline"),
    )

    @Test
    fun `csv has header and quotes commas quotes and newlines`() {
        val csv = ChatExport.renderCsv(rows)
        val lines = csv.lines()
        assertEquals("time,role,text", lines[0])
        assertTrue(lines[1].contains("Hello, MOBIUS"))
        // Third row: comma + quote + newline must be quoted + escaped.
        assertTrue(csv.contains("\"Price with, comma and \"\"quote\"\"\nand newline\""))
    }

    @Test
    fun `markdown keeps every row and the title`() {
        val md = ChatExport.renderMarkdown("My chat", rows)
        assertTrue(md.startsWith("# My chat"))
        assertTrue(md.contains("Hello, MOBIUS"))
        assertTrue(md.contains("Hi! How can I help?"))
        assertTrue(md.contains("**2026-11-27 10:00 — User:**"))
    }

    @Test
    fun `txt is one line per row`() {
        val txt = ChatExport.renderTxt("My chat", rows)
        assertTrue(txt.startsWith("My chat"))
        assertTrue(txt.contains("[2026-11-27 10:01] MOBIUS: Hi! How can I help?"))
    }

    @Test
    fun `rowsFromMessages maps roles and keeps text`() {
        val messages = listOf(
            ChatMessage(role = "user", text = "hi", sessionId = "s", createdAt = 1_000L, expiresAt = Long.MAX_VALUE),
            ChatMessage(role = "assistant", text = "hello", sessionId = "s", createdAt = 2_000L, expiresAt = Long.MAX_VALUE),
        )
        val out = ChatExport.rowsFromMessages(messages)
        assertEquals(2, out.size)
        assertEquals("User", out[0].role)
        assertEquals("hi", out[0].text)
        assertEquals("MOBIUS", out[1].role)
    }

    @Test
    fun `rowsFromTrail marks failures`() {
        val trail = listOf(
            TaskTrailEntry(taskId = "t1", skillName = "alarm_set", userText = "set alarm", stepIndex = 0, tool = "setAlarmUi", success = true, message = "ok", durationMs = 100, gateDecision = null, createdAt = 1_000L, expiresAt = Long.MAX_VALUE),
            TaskTrailEntry(taskId = "t1", skillName = "alarm_set", userText = "set alarm", stepIndex = 1, tool = "readScreen", success = false, message = "not found", durationMs = 50, gateDecision = null, createdAt = 2_000L, expiresAt = Long.MAX_VALUE),
        )
        val out = ChatExport.rowsFromTrail(trail)
        assertEquals(2, out.size)
        assertTrue(out[0].role.contains("alarm_set"))
        assertTrue(out[1].text.startsWith("FAILED:"))
    }

    @Test
    fun `rowsFromRoutingLog keeps model and reason`() {
        val log = listOf(
            RoutingLogEntry(taskId = "t1", model = "cloud", reason = "Gemini used", createdAt = 1_000L, expiresAt = Long.MAX_VALUE),
        )
        val out = ChatExport.rowsFromRoutingLog(log)
        assertEquals(1, out.size)
        assertTrue(out[0].role.contains("cloud"))
        assertEquals("Gemini used", out[0].text)
    }

    @Test
    fun `wrap breaks long lines and keeps short ones whole`() {
        assertEquals(listOf("short"), ChatExport.wrap("short", 20))
        val wrapped = ChatExport.wrap("one two three four five six", 10)
        assertTrue(wrapped.size > 1)
        for (line in wrapped) assertTrue(line.length <= 10)
        assertEquals("one two three four five six", wrapped.joinToString(" "))
    }
}
