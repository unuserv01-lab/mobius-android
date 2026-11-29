package com.mobius.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mobius.core.ChatExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v9.0 — shared export dialog (chat screen ⋮ menu, History screen,
 * Log screen). One dialog, three callers: the caller supplies the
 * title + the rows; the dialog renders the chosen format, saves it to
 * Downloads, and opens the Android share sheet.
 *
 * Formats: CSV, Markdown (.md), TXT, PDF (built-in PdfDocument).
 * DOCX is NOT offered: no lightweight writer exists without heavy new
 * dependencies — the dialog says so honestly instead of pretending.
 */
@Composable
fun ExportFormatDialog(
    title: String,
    rows: List<ChatExport.ExportRow>,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current.v9.export
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.exportTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.exportChooseFormat, style = MaterialTheme.typography.bodyMedium)
                if (rows.isEmpty()) {
                    Text(strings.exportEmpty, style = MaterialTheme.typography.bodyMedium)
                } else {
                    for (format in ChatExport.Format.values()) {
                        Button(
                            onClick = {
                                if (busy) return@Button
                                busy = true
                                scope.launch {
                                    val result = runCatching {
                                        withContext(Dispatchers.IO) {
                                            val base = ChatExport.baseName("export")
                                            if (format == ChatExport.Format.PDF) {
                                                val doc = ChatExport.renderPdf(title, rows)
                                                try {
                                                    ChatExport.writePdfToDownloads(context, base, doc)
                                                } finally {
                                                    doc.close()
                                                }
                                            } else {
                                                val content = when (format) {
                                                    ChatExport.Format.CSV -> ChatExport.renderCsv(rows)
                                                    ChatExport.Format.MARKDOWN -> ChatExport.renderMarkdown(title, rows)
                                                    ChatExport.Format.TXT -> ChatExport.renderTxt(title, rows)
                                                    ChatExport.Format.PDF -> error("unreachable")
                                                }
                                                ChatExport.writeToDownloads(context, base, format, content)
                                            }
                                        }
                                    }
                                    busy = false
                                    result.onSuccess { file ->
                                        Toast.makeText(context, strings.exportSaved, Toast.LENGTH_SHORT).show()
                                        val share = ChatExport.shareIntent(context, file, format.mime)
                                        context.startActivity(
                                            Intent.createChooser(share, strings.exportShare)
                                        )
                                        onDismiss()
                                    }.onFailure {
                                        error = strings.exportFailed
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when (format) {
                                    ChatExport.Format.CSV -> strings.exportCsv
                                    ChatExport.Format.MARKDOWN -> strings.exportMarkdown
                                    ChatExport.Format.TXT -> strings.exportTxt
                                    ChatExport.Format.PDF -> strings.exportPdf
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        strings.exportDocxUnavailable,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(LocalStrings.current.dialogs.dlgPlanCancel)
            }
        },
    )
}
