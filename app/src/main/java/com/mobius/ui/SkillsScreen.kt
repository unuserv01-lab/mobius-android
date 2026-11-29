package com.mobius.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobius.MobiusApp
import com.mobius.core.SkillBuilder
import com.mobius.core.SkillMeta
import com.mobius.core.SkillValidation
import com.mobius.core.SkillValidator
import kotlinx.coroutines.launch

/**
 * v9.0 — Skills screen (drawer "Skills", between Settings and the
 * floating bubble toggle).
 *
 * Lists every skill (built-in + user-added) with its description,
 * trigger phrases and an on/off toggle. "Tambah Skill" opens the
 * builder: Tuan describes the skill in plain words, the builder agent
 * (the normal AI router, Gemini first) drafts the JSON + SKILL.md,
 * the draft is VALIDATED (unknown tool / empty triggers = rejected
 * with readable errors), Tuan approves it in a dialog, and only then
 * is it saved to filesDir/skills/ and the registry reloads — live
 * immediately, no rebuild, no APK update.
 *
 * A new skill may only compose tools MOBIUS already has (the validator
 * enforces it against SkillRunner.KNOWN_TOOLS). A genuinely new tool
 * still needs Kotlin + a build — that is out of scope for v9.0.
 *
 * Every skill run is verified and logged: Orchestrator.runSkill
 * persists a trail row (skill name, trigger text, per-step result,
 * final result) for every execution — including cancelled and failed
 * runs — and the Log screen shows it.
 */
@Composable
fun SkillsScreen(app: MobiusApp, onBack: () -> Unit) {
    val strings = LocalStrings.current.v9.skills
    val scope = rememberCoroutineScope()
    // Registry metadata is a snapshot (not a Flow): re-read it whenever
    // this tick changes (after save / delete / toggle).
    var refreshTick by remember { mutableStateOf(0) }
    val metas = remember(refreshTick) { app.skillRegistry.metadata() }
    var showAddForm by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<SkillValidation?>(null) }
    var draftJson by remember { mutableStateOf<String?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var drafting by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<SkillMeta?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        BackTopBar(title = strings.skillsTitle, onBack = onBack)
        Text(
            strings.skillsSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { showAddForm = !showAddForm },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(strings.skillsAddButton)
        }
        if (showAddForm) {
            Spacer(Modifier.height(12.dp))
            AddSkillForm(
                strings = strings,
                drafting = drafting,
                onDraft = { description, triggersHint ->
                    drafting = true
                    draft = null
                    draftJson = null
                    draftError = null
                    saveMessage = null
                    scope.launch {
                        val result = runCatching {
                            val prompt = SkillBuilder.buildDraftPrompt(description, triggersHint)
                            val response = app.aiRouter.generate(
                                taskId = "skill-builder",
                                prompt = prompt,
                                needsHeavyReasoning = true,
                            )
                            val json = SkillBuilder.extractJson(response.text)
                                ?: throw IllegalStateException("The builder did not return a JSON skill.")
                            json
                        }
                        drafting = false
                        result.onSuccess { json ->
                            draftJson = json
                            draft = SkillValidator.validateJsonText(json)
                            if (draft?.valid != true) draftError = null
                        }.onFailure { e ->
                            draftError = e.message ?: "Builder failed."
                        }
                    }
                },
            )
        }
        draftError?.let { err ->
            Spacer(Modifier.height(8.dp))
            Text(err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        draft?.let { validation ->
            Spacer(Modifier.height(8.dp))
            if (!validation.valid) {
                Text(
                    strings.skillsInvalid,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                validation.errors.forEach { err ->
                    Text("• $err", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        saveMessage?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(msg, style = MaterialTheme.typography.bodyMedium, color = MobiusSuccess)
        }
        Spacer(Modifier.height(12.dp))
        if (metas.isEmpty()) {
            Text(strings.skillsEmpty, style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(metas, key = { it.id }) { meta ->
                    SkillRow(
                        meta = meta,
                        strings = strings,
                        onToggle = { enabled ->
                            scope.launch {
                                app.skillRegistry.setEnabled(meta.id, enabled)
                                refreshTick++
                            }
                        },
                        onDelete = { deleteTarget = meta },
                    )
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        strings.skillsRunLogged,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    // Approval dialog for a VALID draft: Tuan sees what the builder
    // made (name, description, triggers, step count) and approves
    // before anything is saved. Invalid drafts never reach this dialog.
    val validDraft = draft?.takeIf { it.valid }?.skill
    if (validDraft != null && draftJson != null) {
        AlertDialog(
            onDismissRequest = { draft = null; draftJson = null },
            title = { Text(strings.skillsApproveTitle) },
            text = {
                Column {
                    Text(validDraft.name, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(validDraft.description, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${strings.skillsTriggersLabel}: ${validDraft.triggers.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "${validDraft.steps.size} steps • tools: ${
                            validDraft.steps.map { it.tool }.distinct().joinToString(", ")
                        }",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(strings.skillsDraftReady, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val json = draftJson!!
                    draft = null
                    draftJson = null
                    scope.launch {
                        val result = app.skillRegistry.saveCustomSkill(json)
                        result.onSuccess {
                            saveMessage = strings.skillsSaved
                            refreshTick++
                        }.onFailure {
                            saveMessage = strings.skillsSaveFailed
                        }
                    }
                }) { Text(LocalStrings.current.approval.apvApprove) }
            },
            dismissButton = {
                TextButton(onClick = { draft = null; draftJson = null }) {
                    Text(LocalStrings.current.dialogs.dlgPlanCancel)
                }
            },
        )
    }

    // Delete confirmation for a CUSTOM skill only (built-ins have no delete button).
    deleteTarget?.let { meta ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(strings.skillsDeleteTitle) },
            text = {
                Column {
                    Text(meta.name, style = MaterialTheme.typography.titleMedium)
                    Text(strings.skillsDeleteConfirm, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = meta.id
                    deleteTarget = null
                    scope.launch {
                        app.skillRegistry.deleteCustomSkill(id)
                        refreshTick++
                    }
                }) { Text(LocalStrings.current.history.histDelete) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(LocalStrings.current.dialogs.dlgPlanCancel)
                }
            },
        )
    }
}

@Composable
private fun AddSkillForm(
    strings: com.mobius.ui.SkillsStrings,
    drafting: Boolean,
    onDraft: (description: String, triggersHint: String) -> Unit,
) {
    var description by remember { mutableStateOf("") }
    var triggersHint by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.skillsAddHint, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            placeholder = { Text(strings.skillsDescPlaceholder) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        OutlinedTextField(
            value = triggersHint,
            onValueChange = { triggersHint = it },
            placeholder = { Text(strings.skillsTriggersPlaceholder) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = { onDraft(description, triggersHint) },
            enabled = !drafting && description.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (drafting) strings.skillsDrafting else strings.skillsAddButton)
        }
    }
}

@Composable
private fun SkillRow(
    meta: SkillMeta,
    strings: com.mobius.ui.SkillsStrings,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(meta.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (meta.custom) strings.skillsCustomBadge else strings.skillsBuiltinBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Switch(checked = meta.enabled, onCheckedChange = onToggle)
                if (meta.custom) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = SkillsDeleteIcon,
                            contentDescription = strings.skillsDeleteTitle,
                        )
                    }
                }
            }
            if (meta.description.isNotBlank()) {
                Text(
                    meta.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (meta.triggers.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "${strings.skillsTriggersLabel}: ${meta.triggers.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (meta.useCount > 0) {
                Text(
                    "×${meta.useCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// v9.0 — delete (X) icon for custom skills. Same no-new-dependency
// pattern as the other screens (canonical Material close path); the
// drawer's MobiusCloseIcon is file-private, so this screen has its own.
private val SkillsDeleteIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Close",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = PathParser().parsePathString(
                "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"
            ).toNodes(),
            fill = SolidColor(androidx.compose.ui.graphics.Color.Black),
        )
    }.build()
}
