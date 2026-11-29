package com.mobius.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mobius.MobiusApp
import com.mobius.ai.ModelProvider
import kotlinx.coroutines.launch

/**
 * v8.8 — Settings section "Models". Replaces the v7.2 OpenRouter-only
 * section ([OpenRouterSection] is deleted): every provider is now an entry
 * with its own on/off toggle, and Tuan can add custom OpenAI-compatible
 * endpoints ("Add model").
 *
 * Order in the list IS the fallback order: Gemini (built-in cloud) is tried
 * first by AIRouter, then the entries below top-to-bottom. A provider that
 * is OFF or has no key is skipped by the router.
 *
 * Key fields are masked (PasswordVisualTransformation); keys are stored in
 * the app-private DataStore and never logged or shown in full anywhere.
 * The v7.2 bug-2 guard is kept: a Save never overwrites a stored key with
 * an empty draft.
 */
@Composable
fun ModelsSection(app: MobiusApp) {
    val strings = LocalStrings.current
    val pm = app.permissions
    val scope = rememberCoroutineScope()

    val providers by pm.modelProviders.collectAsState(initial = emptyList())
    // v7.7 bug 2 — null = "not loaded yet". The cloud gate decides whether
    // the fallback can run at all; read it the same safe way.
    val cloudAllowed by pm.cloudAiAllowed.collectAsState(initial = null)

    // Add-model form drafts.
    var addName by rememberSaveable { mutableStateOf("") }
    var addEndpoint by rememberSaveable { mutableStateOf("") }
    var addKey by rememberSaveable { mutableStateOf("") }
    var addModel by rememberSaveable { mutableStateOf("") }
    var addStatus by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            strings.models.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.tertiary,
        )
        Text(strings.models.note, style = MaterialTheme.typography.bodySmall)
        if (cloudAllowed == false) {
            Text(
                strings.models.gateOffWarn,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        providers.forEach { provider ->
            key(provider.id) { ModelProviderCard(provider, app) }
        }

        // ---- Add model ----
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.models.addTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
            OutlinedTextField(
                value = addName,
                onValueChange = { addName = it },
                label = { Text(strings.models.nameLabel) },
                placeholder = { Text(strings.models.nameHint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = addEndpoint,
                onValueChange = { addEndpoint = it },
                label = { Text(strings.models.endpointLabel) },
                placeholder = { Text("https://…/v1/chat/completions") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = addKey,
                onValueChange = { addKey = it },
                label = { Text(strings.models.keyLabel) },
                placeholder = { Text(strings.models.keyHint) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = addModel,
                onValueChange = { addModel = it },
                label = { Text(strings.models.modelLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            GradientButton(
                onClick = {
                    scope.launch {
                        val name = addName.trim()
                        val endpoint = addEndpoint.trim()
                        val key = addKey.trim()
                        val model = addModel.trim()
                        if (name.isBlank()) {
                            addStatus = strings.models.nameNeeded
                            return@launch
                        }
                        if (!isValidEndpoint(endpoint)) {
                            addStatus = strings.models.endpointInvalid
                            return@launch
                        }
                        if (model.isBlank()) {
                            addStatus = strings.models.modelNeeded
                            return@launch
                        }
                        pm.addModelProvider(
                            ModelProvider(
                                id = "custom-" + System.currentTimeMillis(),
                                displayName = name,
                                endpoint = endpoint,
                                apiKey = key,
                                model = model,
                                enabled = true,
                                builtin = false,
                            ),
                        )
                        addName = ""
                        addEndpoint = ""
                        addKey = ""
                        addModel = ""
                        addStatus = strings.models.saved
                    }
                },
            ) { Text(strings.models.addButton) }
            addStatus?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModelProviderCard(provider: ModelProvider, app: MobiusApp) {
    val strings = LocalStrings.current
    val pm = app.permissions
    val scope = rememberCoroutineScope()

    // Drafts are keyed by provider id: a new provider (or a re-added one)
    // starts from its stored values, never from a stale draft.
    var keyDraft by rememberSaveable(provider.id) { mutableStateOf<String?>(null) }
    var modelDraft by rememberSaveable(provider.id) { mutableStateOf<String?>(null) }
    var endpointDraft by rememberSaveable(provider.id) { mutableStateOf<String?>(null) }
    var nameDraft by rememberSaveable(provider.id) { mutableStateOf<String?>(null) }
    var savedStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(provider.id) {
        keyDraft = provider.apiKey
        modelDraft = provider.model
        endpointDraft = provider.endpoint
        nameDraft = provider.displayName
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                provider.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = provider.enabled,
                onCheckedChange = { v -> scope.launch { pm.setModelProviderEnabled(provider.id, v) } },
            )
        }

        if (provider.id == ModelProvider.ID_GEMINI) {
            // Gemini: built-in, Google account — no key, no endpoint, no model.
            Text(strings.models.geminiDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        if (provider.builtin) {
            Text(provider.endpoint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            if (provider.apiKey.isNotBlank()) strings.models.keySaved else strings.models.keyEmpty,
            style = MaterialTheme.typography.bodySmall,
            color = if (provider.apiKey.isNotBlank()) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.error
            },
        )

        if (!provider.builtin) {
            OutlinedTextField(
                value = nameDraft ?: "",
                onValueChange = { nameDraft = it },
                label = { Text(strings.models.nameLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = endpointDraft ?: "",
                onValueChange = { endpointDraft = it },
                label = { Text(strings.models.endpointLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = keyDraft ?: "",
            onValueChange = { keyDraft = it },
            label = { Text(strings.models.keyLabel) },
            placeholder = { Text(strings.models.keyHint) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = modelDraft ?: "",
            onValueChange = { modelDraft = it },
            label = { Text(strings.models.modelLabel) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GradientButton(
                onClick = {
                    scope.launch {
                        val newKey = (keyDraft ?: "").trim()
                        val newModel = (modelDraft ?: "").trim()
                        val newName = (nameDraft ?: "").trim()
                        val newEndpoint = (endpointDraft ?: "").trim()
                        if (!provider.builtin) {
                            if (newName.isBlank()) {
                                savedStatus = strings.models.nameNeeded
                                return@launch
                            }
                            if (!isValidEndpoint(newEndpoint)) {
                                savedStatus = strings.models.endpointInvalid
                                return@launch
                            }
                        }
                        // v7.7 bug 2 — NEVER overwrite a stored key with an
                        // empty draft (that is how the key was destroyed: field
                        // looked empty because of the load race, then Save
                        // wrote "").
                        if (newKey.isEmpty() && provider.apiKey.isBlank()) {
                            savedStatus = strings.models.keyNeeded
                            return@launch
                        }
                        pm.updateModelProvider(
                            provider.copy(
                                displayName = if (provider.builtin) provider.displayName else newName,
                                endpoint = if (provider.builtin) provider.endpoint else newEndpoint,
                                apiKey = if (newKey.isNotEmpty()) newKey else provider.apiKey,
                                model = newModel.ifBlank { provider.model },
                            ),
                        )
                        savedStatus = strings.models.saved
                    }
                },
            ) { Text(strings.gateway.gwSave) }
            if (!provider.builtin) {
                OutlinedButton(
                    onClick = { scope.launch { pm.removeModelProvider(provider.id) } },
                ) { Text(strings.models.deleteButton) }
            }
        }
        savedStatus?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A custom endpoint must be an https URL to a chat/completions endpoint. */
private fun isValidEndpoint(endpoint: String): Boolean =
    endpoint.startsWith("https://") && endpoint.endsWith("/chat/completions")
