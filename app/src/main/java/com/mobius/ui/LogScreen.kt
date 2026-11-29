package com.mobius.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mobius.MobiusApp
import com.mobius.ai.AIRouter
import com.mobius.core.ChatExport
import com.mobius.core.CrashReporter
import com.mobius.core.ProcessExitInfo
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.Intent
import android.widget.Toast

private val timeFormat = SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault())
private fun fmt(ms: Long) = timeFormat.format(Date(ms))

/**
 * v8 — moved verbatim from HistoryScreen (deleted): past tasks + stored
 * memory (with delete) and the AI routing log. Every cloud call and every
 * blocked cloud call shows up here.
 */
@Composable
fun LogScreen(app: MobiusApp, onBack: () -> Unit) {
    val strings = LocalStrings.current
    val memory by app.memoryStore.observeMemory().collectAsState(initial = emptyList())
    val routing by app.memoryStore.observeRoutingLog().collectAsState(initial = emptyList())
    val trail by app.memoryStore.observeTaskTrail().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    // v9.0 — export trail + routing log to a file.
    var showExportDialog by remember { mutableStateOf(false) }

    // v8.3 item 3 — alasan kematian proses terakhir, dibaca sekali saat
    // startup (MainActivity) dan disimpan di memori ProcessExitInfo. Bila
    // null (mis. MainActivity belum sempat membaca), baca ulang di sini.
    val lang by remember { LanguageManager(app.applicationContext) }
        .language.collectAsState(initial = AppLanguage.EN)
    val lastExit = remember {
        ProcessExitInfo.lastExit ?: ProcessExitInfo.readLastExit(app.applicationContext)
    }

    // v8.4 — isi filesDir/crash-last.txt, dibaca sekali saat layar dibuka.
    // CrashReporter.readLastCrash mengembalikan null bila file tidak ada /
    // kosong / gagal dibaca; runCatching sebagai lapis kedua supaya layar
    // Log tidak pernah crash karena pembacaan ini.
    val lastCrash = remember {
        runCatching { CrashReporter.readLastCrash(app.applicationContext) }.getOrNull()
    }

    // Show only live data: purge anything that expired while this screen was closed.
    LaunchedEffect(Unit) { app.memoryStore.purgeExpired() }

    // v8.1-hotfix bug 2 — the back arrow stays fixed at the top; the log
    // list scrolls below it.
    Column(Modifier.fillMaxSize()) {
        BackTopBar(title = strings.drawer.drawerLog, onBack = onBack)
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        // v8.3 item 3 — kartu TERATAS: kenapa proses MOBIUS mati terakhir
        // kali (crash vs low-memory killer vs dihentikan pengguna). Kartu
        // selalu tampil; bila tidak ada data, teksnya netral — itu sendiri
        // info bahwa pemeriksaan sudah jalan dan tidak ada catatan kematian.
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (lang == AppLanguage.EN) "Last process death" else "Kematian proses terakhir",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (lastExit == null) {
                        Text(
                            if (lang == AppLanguage.EN) "No previous process death recorded."
                            else "Tidak ada catatan kematian proses sebelumnya.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            if (lang == AppLanguage.EN) lastExit.reasonEn else lastExit.reasonId,
                            color = if (lastExit.reasonCode == android.app.ApplicationExitInfo.REASON_CRASH ||
                                lastExit.reasonCode == android.app.ApplicationExitInfo.REASON_LOW_MEMORY
                            ) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            lastExit.formattedTime,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        if (lastExit.processName != null) {
                            Text(
                                if (lang == AppLanguage.EN) "Process: ${lastExit.processName}"
                                else "Proses: ${lastExit.processName}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (lastExit.description != null) {
                            Text(
                                lastExit.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        // v8.4 — kartu DI BAWAH ExitInfo: isi filesDir/crash-last.txt
        // (ditulis CrashReporter saat uncaught exception). Teks tampil
        // LENGKAP — stack trace terpotong tidak berguna — dalam blok
        // monospace yang bisa di-scroll vertikal di dalam kartu.
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (lang == AppLanguage.EN) "Last crash trace (crash-last.txt)"
                        else "Jejak crash terakhir (crash-last.txt)",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (lastCrash == null) {
                        Text(
                            if (lang == AppLanguage.EN) "No crash trace saved — if the process died without this file, the cause was a native crash or a system kill."
                            else "Tidak ada jejak crash tersimpan — bila proses mati tanpa file ini, penyebabnya native crash atau dibunuh sistem.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        // v8.5 — teks bisa disalin: SelectionContainer DI DALAM
                        // Box scroll (bukan sebaliknya) supaya gesture scroll
                        // vertikal tetap jalan dan tekan-lama tetap memunculkan
                        // seleksi standar Android.
                        val context = LocalContext.current
                        val clipboardManager = LocalClipboardManager.current
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(onClick = {
                                clipboardManager.setText(AnnotatedString(lastCrash))
                                Toast.makeText(
                                    context,
                                    if (lang == AppLanguage.EN) "Crash trace copied"
                                    else "Jejak crash disalin",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }) {
                                Text(if (lang == AppLanguage.EN) "Copy" else "Salin")
                            }
                            TextButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, lastCrash)
                                }
                                context.startActivity(
                                    Intent.createChooser(
                                        send,
                                        if (lang == AppLanguage.EN) "Share crash trace"
                                        else "Bagikan jejak crash",
                                    ),
                                )
                            }) {
                                Text(if (lang == AppLanguage.EN) "Share" else "Bagikan")
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            SelectionContainer {
                                Text(
                                    lastCrash,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
        }
        // (v5) Skill task step trail: latest tasks first, steps marked ✓/✗ + duration,
        // plus the plan decision and every ActionGate decision.
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    strings.history.histTrailTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f),
                )
                // v9.0 — export trail + routing log (CSV/MD/TXT/PDF).
                TextButton(onClick = { showExportDialog = true }) {
                    Text(strings.v9.chatMenu.chatMenuExport)
                }
            }
        }
        val trailGroups = trail.groupBy { it.taskId }.entries.take(5)
        if (trailGroups.isEmpty()) {
            item { Text(strings.history.histTrailEmpty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        for ((taskId, rows) in trailGroups) {
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    // v8.9 — isi kartu bisa diseleksi/di-copy.
                    SelectionContainer {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val head = rows.first()
                        Text(
                            "${head.skillName} — \"${head.userText.take(40)}\"",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "task $taskId - ${fmt(head.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        for (row in rows.sortedBy { it.id }) {
                            when (row.tool) {
                                "plan" -> Text(
                                    if (row.success) strings.history.histPlanApproved else strings.history.histPlanCancelled,
                                    color = if (row.success) MobiusSuccess
                                        else MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                "gate" -> Text(
                                    "GATE ${row.gateDecision}: ${row.message}",
                                    color = if (row.success) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                else -> Text(
                                    "${if (row.success) "✓" else "✗"} ${row.stepIndex + 1}. ${row.tool} — " +
                                        "${row.message.take(120)} (${row.durationMs}ms)",
                                    color = if (row.success) MobiusSuccess
                                        else MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    }
                }
            }
        }

        item {
            Text(
                strings.history.histRoutingTitle,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        if (routing.isEmpty()) {
            item { Text(strings.history.histRoutingEmpty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(routing, key = { "log-${it.id}" }) { entry ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                // v8.9 — isi kartu bisa diseleksi/di-copy.
                SelectionContainer {
                Column(Modifier.padding(16.dp)) {
                    val color = when (entry.model) {
                        AIRouter.MODEL_CLOUD -> MaterialTheme.colorScheme.secondary
                        AIRouter.MODEL_BLOCKED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Text(entry.model, color = color, style = MaterialTheme.typography.titleSmall)
                    Text(entry.reason, style = MaterialTheme.typography.bodyMedium)
                    Text("task ${entry.taskId} - ${fmt(entry.createdAt)}", style = MaterialTheme.typography.labelSmall)
                }
                }
            }
        }

        item {
            Text(
                strings.history.histMemoryTitle,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        if (memory.isEmpty()) {
            item { Text(strings.history.histMemoryEmpty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(memory, key = { "mem-${it.id}" }) { entry ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // v8.9 — isi entri bisa diseleksi/di-copy (tombol Hapus di luar seleksi).
                    SelectionContainer {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        Text(entry.content, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${entry.type} - ${fmt(entry.createdAt)} - expires ${fmt(entry.expiresAt)}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    }
                    TextButton(onClick = { scope.launch { app.memoryStore.delete(entry.id) } }) {
                        Text(strings.history.histDelete)
                    }
                }
            }
        }
        }
    }

    // v9.0 — export dialog (trail + routing log rows).
    if (showExportDialog) {
        ExportFormatDialog(
            title = strings.drawer.drawerLog,
            rows = ChatExport.rowsFromTrail(trail) + ChatExport.rowsFromRoutingLog(routing),
            onDismiss = { showExportDialog = false },
        )
    }
}
