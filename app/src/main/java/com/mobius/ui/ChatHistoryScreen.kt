package com.mobius.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.mobius.MobiusApp
import com.mobius.core.ChatExport
import com.mobius.core.SessionSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private val sessionDateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())

/** Display title: the session title, or "Percakapan <tanggal>" while untitled. */
// v8.9 — internal (bukan private) supaya MobiusDrawer bisa memakai judul
// yang sama untuk entri riwayat inline-nya.
internal fun sessionDisplayTitle(strings: MobiusStrings, summary: SessionSummary): String {
    val title = summary.session.title
    if (title.isNotEmpty()) return title
    return strings.panel.chatSessionFallback.format(
        sessionDateFormat.format(Date(summary.session.createdAt))
    )
}

/**
 * v8 — fullscreen chat history. v9 (chat persistence redesign): the screen
 * lists SESSIONS (title, message count, time, newest first) instead of one
 * global timeline. Tapping a session opens its messages; "Percakapan baru"
 * creates a NEW session and never deletes anything (the old clearChat()
 * behaviour that wiped all history is gone).
 */
@Composable
fun ChatHistoryScreen(app: MobiusApp, onBack: () -> Unit) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    val summaries by app.memoryStore.observeSessionSummaries().collectAsState(initial = emptyList())
    var selectedSessionId by remember { mutableStateOf<String?>(null) }
    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    // v9.0 — export the open session to a file.
    var showExportDialog by remember { mutableStateOf(false) }

    // Drop a selection whose session no longer exists (deleted meanwhile).
    LaunchedEffect(summaries) {
        if (selectedSessionId != null && summaries.none { it.session.id == selectedSessionId }) {
            selectedSessionId = null
        }
    }

    val selectedSummary = summaries.firstOrNull { it.session.id == selectedSessionId }
    val selectedMessages by remember(selectedSessionId) {
        selectedSessionId?.let { app.memoryStore.observeChatMessages(it) }
            ?: flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // v8.1-hotfix bug 2 — back arrow at the top (replaces the old title:
        // the bar already shows it, so it is not repeated below).
        // In detail view the back arrow returns to the session list.
        BackTopBar(
            title = strings.homeModel.chatHistoryTitle,
            onBack = { if (selectedSummary != null) selectedSessionId = null else onBack() },
        )
        if (selectedSummary != null) {
            // ----- detail: messages of one session -----
            ChatHistoryView(
                messages = selectedMessages,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { sessionToDelete = selectedSummary }) {
                    Text(strings.history.histDelete)
                }
                // v9.0 — export this session to a file (CSV/MD/TXT/PDF).
                TextButton(onClick = { showExportDialog = true }) {
                    Text(strings.v9.chatMenu.chatMenuExport)
                }
                GradientButton(
                    onClick = {
                        scope.launch {
                            selectedSessionId = app.memoryStore.newChatSession()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(strings.drawer.drawerNewChat)
                }
            }
        } else {
            // ----- list: sessions, newest first -----
            if (summaries.isEmpty()) {
                Text(
                    strings.panel.chatEmpty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(summaries, key = { it.session.id }) { summary ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        app.memoryStore.openSession(summary.session.id)
                                        selectedSessionId = summary.session.id
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    sessionDisplayTitle(strings, summary),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    strings.history.histMessageCount.format(summary.messageCount) +
                                        " • " + sessionDateFormat.format(
                                            Date(summary.session.updatedAt)
                                        ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { sessionToDelete = summary }) {
                                Text(strings.history.histDelete)
                            }
                        }
                    }
                }
            }
            GradientButton(
                onClick = {
                    scope.launch {
                        selectedSessionId = app.memoryStore.newChatSession()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(strings.drawer.drawerNewChat)
            }
        }
    }

    // ----- delete confirmation (one session + its messages only) -----
    sessionToDelete?.let { summary ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text(sessionDisplayTitle(strings, summary)) },
            text = { Text(strings.panel.chatDeleteSessionConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { app.memoryStore.deleteSession(summary.session.id) }
                    if (selectedSessionId == summary.session.id) selectedSessionId = null
                    sessionToDelete = null
                }) {
                    Text(strings.history.histDelete)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) {
                    Text(strings.panel.panelCancel)
                }
            },
        )
    }

    // v9.0 — export dialog for the open session.
    if (showExportDialog && selectedSummary != null) {
        ExportFormatDialog(
            title = sessionDisplayTitle(strings, selectedSummary),
            rows = ChatExport.rowsFromMessages(selectedMessages),
            onDismiss = { showExportDialog = false },
        )
    }
}
