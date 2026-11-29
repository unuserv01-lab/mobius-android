package com.mobius.core

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
// ChatMessage / TaskTrailEntry / RoutingLogEntry need no import: they
// live in this same package (com.mobius.core, MemoryStore.kt).
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v9.0 — export a conversation, the history, or the log to a file.
 *
 * Formats: CSV, Markdown (.md), TXT, PDF (android.graphics.pdf.PdfDocument
 * — built into Android, NO new dependency). DOCX is deliberately NOT
 * included: writing .docx needs a heavy library (Apache POI ≈ MBs) or a
 * hand-rolled OOXML writer; the export screen says so honestly instead
 * of silently dropping the format.
 *
 * The file lands in Downloads (MediaStore on Android 10+, plain file
 * below that) and is handed to the Android share sheet, so the user
 * decides where it goes next. FileProvider is declared in the manifest
 * (authority "com.mobius.fileprovider", paths in res/xml/file_paths.xml).
 *
 * Rendering is pure and testable: [renderCsv]/[renderMarkdown]/
 * [renderTxt] take plain rows, no Android objects. [renderPdf] draws
 * the same lines onto PdfDocument pages.
 */
object ChatExport {

    /** One exportable line: who said it, when, and the text. */
    data class ExportRow(
        val time: String,
        val role: String,
        val text: String,
    )

    enum class Format(val extension: String, val mime: String) {
        CSV("csv", "text/csv"),
        MARKDOWN("md", "text/markdown"),
        TXT("txt", "text/plain"),
        PDF("pdf", "application/pdf"),
    }

    fun rowsFromMessages(messages: List<ChatMessage>): List<ExportRow> =
        messages.map { m ->
            ExportRow(
                time = formatTime(m.createdAt),
                role = if (m.role == "user") "User" else "MOBIUS",
                text = m.text,
            )
        }

    fun rowsFromTrail(trail: List<TaskTrailEntry>): List<ExportRow> =
        trail.map { e ->
            ExportRow(
                time = formatTime(e.createdAt),
                role = "Skill: ${e.skillName} (step ${e.stepIndex}, ${e.tool})",
                text = if (e.success) e.message else "FAILED: ${e.message}",
            )
        }

    fun rowsFromRoutingLog(log: List<RoutingLogEntry>): List<ExportRow> =
        log.map { e ->
            ExportRow(
                time = formatTime(e.createdAt),
                role = "Routing (${e.model})",
                text = e.reason,
            )
        }

    fun renderCsv(rows: List<ExportRow>): String {
        val sb = StringBuilder()
        sb.appendLine("time,role,text")
        for (r in rows) sb.appendLine("${csv(r.time)},${csv(r.role)},${csv(r.text)}")
        return sb.toString()
    }

    fun renderMarkdown(title: String, rows: List<ExportRow>): String {
        val sb = StringBuilder()
        sb.appendLine("# $title")
        sb.appendLine()
        for (r in rows) {
            sb.appendLine("**${r.time} — ${r.role}:**")
            sb.appendLine()
            sb.appendLine(r.text)
            sb.appendLine()
        }
        return sb.toString()
    }

    fun renderTxt(title: String, rows: List<ExportRow>): String {
        val sb = StringBuilder()
        sb.appendLine(title)
        sb.appendLine("=".repeat(title.length.coerceAtLeast(1)))
        sb.appendLine()
        for (r in rows) sb.appendLine("[${r.time}] ${r.role}: ${r.text}")
        return sb.toString()
    }

    /**
     * Renders the rows onto PDF pages (A4, 40pt margins, monospace,
     * word-wrapped). Returns the PdfDocument so callers can write it
     * wherever they like; the caller closes it.
     */
    fun renderPdf(title: String, rows: List<ExportRow>): PdfDocument {
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 40
        val lineHeight = 16f
        val titlePaint = Paint().apply {
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
        val maxChars = ((pageWidth - 2 * margin) / (bodyPaint.textSize * 0.6f)).toInt().coerceAtLeast(20)
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
        var canvas: Canvas = page.canvas
        var y = margin + 20f
        var pageNo = 1
        canvas.drawText(title, margin.toFloat(), y, titlePaint)
        y += lineHeight * 2
        fun newPage() {
            doc.finishPage(page)
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create())
            canvas = page.canvas
            y = margin + 20f
        }
        for (r in rows) {
            val lines = wrap("[${r.time}] ${r.role}: ${r.text}", maxChars)
            for (line in lines) {
                if (y > pageHeight - margin) newPage()
                canvas.drawText(line, margin.toFloat(), y, bodyPaint)
                y += lineHeight
            }
            y += lineHeight / 2
        }
        doc.finishPage(page)
        return doc
    }

    /** Writes [content] for [format] to Downloads and returns the file. */
    fun writeToDownloads(
        context: Context,
        baseName: String,
        format: Format,
        content: String,
    ): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "$baseName.${format.extension}")
        file.writeText(content)
        return file
    }

    /** Writes a rendered PDF to Downloads and returns the file. */
    fun writePdfToDownloads(context: Context, baseName: String, doc: PdfDocument): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "$baseName.pdf")
        file.outputStream().use { doc.writeTo(it) }
        return file
    }

    /** Share intent for an exported file (FileProvider URI, read-only grant). */
    fun shareIntent(context: Context, file: File, mime: String): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "com.mobius.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun baseName(prefix: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date())
        return "mobius-$prefix-$stamp"
    }

    private fun csv(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n')
        val escaped = value.replace("\"", "\"\"")
        return if (needsQuotes) "\"$escaped\"" else escaped
    }

    /** Word-wraps [text] at [maxChars] columns (hard break, keeps words whole when possible). */
    fun wrap(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > maxChars) {
            val cut = rest.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
            out += rest.substring(0, cut)
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    private fun formatTime(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMs))
}
