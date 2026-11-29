package com.mobius.bubble

import android.os.SystemClock
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.mobius.core.ApprovalDecision
import com.mobius.core.ApprovalRequest
import com.mobius.ui.ApprovalInlineCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import com.mobius.core.AppConfig
import com.mobius.core.ChatMessage
import com.mobius.ui.ChatHistoryView
import com.mobius.ui.GradientButton
import com.mobius.ui.LocalStrings
import com.mobius.ui.MobiusGradientBrush

/** What the floating panel is currently showing. */
sealed interface PanelState {
    data object Hidden : PanelState
    data object Input : PanelState
    data class Confirm(val sender: String, val draft: String, val decide: (Boolean) -> Unit) : PanelState
    data class Result(val text: String) : PanelState
    /** (v5) Plan card: the skill's resolved steps, shown before anything runs. */
    data class Plan(val skillName: String, val steps: List<String>, val decide: (Boolean) -> Unit) : PanelState
    /** (v5) Irreversible-step approval (ActionGate). */
    data class StepConfirm(val description: String, val decide: (Boolean) -> Unit) : PanelState
    /**
     * (v8.1) Approval bertier + grant (ActionGate): badge tier + pilihan ingat
     * (sekali / chat ini / selamanya); SENSITIVE tidak menawarkan FOREVER.
     */
    data class StepConfirmGrant(val request: ApprovalRequest, val decide: (ApprovalDecision) -> Unit) : PanelState
}

/**
 * Text input sheet opened by tapping the bubble. Voice input is available through the Mic
 * button: press and hold to talk (WhatsApp voice-note style, Android SpeechRecognizer,
 * free); release to send — if it hears nothing it falls back to typing.
 * The same panel also shows the send-confirmation step and long results.
 *
 * v6: the Input state also shows the shared chat history (M-UI, same list as
 * Home), the file/photo attach button (N-UI) and the auto-scroll toggle (G).
 * All three are hidden when their feature flag is OFF (v5 behavior).
 */
@Composable
fun BubblePanel(
    state: PanelState,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
    /** v6 (M-UI): conversation from observeChatMessages(); shown only when [chatHistoryOn]. */
    messages: List<ChatMessage> = emptyList(),
    chatHistoryOn: Boolean = false,
    /** v6 (N-UI): shown only when LOCAL_FILES is ON; opens the picker via MainActivity. */
    localFilesOn: Boolean = false,
    onAttach: () -> Unit = {},
    /** v6 (G): shown only when AUTO_SCROLL is ON. */
    autoScrollOn: Boolean = false,
    autoScrolling: Boolean = false,
    onToggleAutoScroll: () -> Unit = {},
) {
    val strings = LocalStrings.current
    // v7.6 — the panel sheet is MORE TRANSPARENT than before so the app
    // behind shows through, but the sheet keeps a firm 1 dp outline and
    // the chat bubbles inside keep their own opaque fills + strokes
    // (ChatHistoryView) — transparency never costs bubble contrast.
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outline,
        ),
        tonalElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        // v8.7 — black-text bug (27 Nov 2026): this Surface uses
        // surface.copy(alpha = 0.75f), and contentColorFor returns
        // Color.Unspecified for any color that is not exactly a scheme color
        // (verified from the Material3 1.3.1 AAR) — so without this provider
        // every bare Text() in the panel rendered BLACK on the dark sheet.
        // The provider covers every state below, including ApprovalInlineCard
        // and ChatHistoryView. The reply Texts ALSO carry an explicit color
        // (defense in depth: they stay light even if this panel is
        // restructured later).
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = AppConfig.APP_NAME,
                    style = MaterialTheme.typography.titleMedium.copy(brush = MobiusGradientBrush),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onClose,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) { Text(if (state is PanelState.Confirm) strings.panel.panelCancel else strings.panel.panelClose) }
            }
            when (state) {
                is PanelState.Input -> InputBody(
                    onSubmit, messages, chatHistoryOn,
                    localFilesOn, onAttach, autoScrollOn, autoScrolling, onToggleAutoScroll,
                )
                is PanelState.Confirm -> ConfirmBody(state)
                is PanelState.Plan -> PlanBody(state)
                is PanelState.StepConfirm -> StepConfirmBody(state)
                // v8.5 — kartu INLINE, bukan Dialog: panel di-host
                // BubbleService (Service, bukan Activity) sehingga Dialog
                // apa pun di sini crash BadTokenException (token null).
                is PanelState.StepConfirmGrant -> ApprovalInlineCard(
                    request = state.request,
                    onDecision = state.decide,
                )
                // v8.9 — teks hasil bisa diseleksi/di-copy (SelectionContainer).
                is PanelState.Result -> SelectionContainer {
                    Text(
                        text = state.text,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                PanelState.Hidden -> Unit
            }
        }
        }
    }
}

@Composable
private fun InputBody(
    onSubmit: (String) -> Unit,
    messages: List<ChatMessage> = emptyList(),
    chatHistoryOn: Boolean = false,
    localFilesOn: Boolean = false,
    onAttach: () -> Unit = {},
    autoScrollOn: Boolean = false,
    autoScrolling: Boolean = false,
    onToggleAutoScroll: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val context = LocalContext.current
    // v9.2 — press-and-hold mic: the result callback must survive the
    // pointerInput block's creation (it never restarts), so it is read
    // through updated state.
    val currentOnSubmit = rememberUpdatedState(onSubmit)
    val currentStrings = rememberUpdatedState(strings)
    var text by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var voiceHint by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // v8.0 — the field clears SYNCHRONOUSLY the moment Send is hit: the
    // text is captured in a local first, then the state is emptied, then
    // onSubmit runs. The message still reaches the history through
    // onSubmit exactly as before; only the timing of the clear changed —
    // the field no longer waits for the agent's reply to empty.
    fun submitNow() {
        if (text.isBlank()) return
        val sent = text
        text = ""
        onSubmit(sent)
    }

    // v6 (M-UI): same conversation as Home (oldest first).
    if (chatHistoryOn) {
        ChatHistoryView(messages = messages)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus),
            placeholder = { Text(strings.panel.inputPlaceholder) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submitNow() }),
            // v8.0 — WhatsApp-style pill input to match the new bubbles.
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                cursorColor = MaterialTheme.colorScheme.primary,
            ),
        )
        // v9.2 — press-and-hold mic (WhatsApp voice-note style): press down
        // to talk, release to send. A plain Box, NOT a Button: there is no
        // onClick, so the press can never fire a click alongside it — the
        // command is sent exactly once per press. While pressed the button
        // shows "..." and the listening hint below; on release, heard text
        // is submitted (same as the old tap), nothing heard / too-short
        // press shows the "type instead" hint and submits nothing.
        Box(
            modifier = Modifier
                .padding(start = 8.dp)
                .heightIn(min = 40.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            if (!listening) {
                                listening = true
                                voiceHint = null
                                val downAt = SystemClock.uptimeMillis()
                                val session = VoiceInput.VoicePressSession(context) { heard ->
                                    listening = false
                                    if (heard.isNullOrBlank()) {
                                        voiceHint = currentStrings.value.panel.inputVoiceHint
                                    } else {
                                        currentOnSubmit.value(heard)
                                    }
                                }
                                if (session.start()) {
                                    var send = true
                                    try {
                                        awaitRelease()
                                    } catch (e: CancellationException) {
                                        // Dragged off / gesture cancelled: discard.
                                        send = false
                                    }
                                    // A very short tap is a tap, not a voice note.
                                    if (SystemClock.uptimeMillis() - downAt < VoiceInput.VoicePressSession.MIN_PRESS_MS) {
                                        send = false
                                    }
                                    session.stop(send)
                                }
                                // (session.start() false: the result callback
                                // already ran — hint shown. Nothing more.)
                            }
                        },
                    )
                }
                .padding(horizontal = 24.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (listening) "..." else strings.panel.inputMic)
        }
    }
    if (listening) {
        Text(strings.panel.inputListening, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
    voiceHint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
    // v6 (N-UI): attach goes through MainActivity's picker (a Service cannot
    // receive ACTION_OPEN_DOCUMENT results); the file still flows through
    // extract -> scan -> alert -> submit in Home.
    if (localFilesOn) {
        OutlinedButton(
            onClick = onAttach,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(strings.panel.inputAttach) }
    }
    // v6 (G): starts the deterministic swipe loop; the panel closes so the
    // underlying app is visible, and Stop lives on the bubble itself.
    if (autoScrollOn) {
        OutlinedButton(
            onClick = onToggleAutoScroll,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (autoScrolling) strings.panel.inputAutoStop else strings.panel.inputAutoStart) }
    }
    GradientButton(
        onClick = { submitNow() },
        enabled = text.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(strings.panel.inputRun) }
}

@Composable
private fun ConfirmBody(state: PanelState.Confirm) {
    val strings = LocalStrings.current
    Text(strings.panel.confirmTitle.format(state.sender), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        // v8.9 — draft bisa diseleksi/di-copy.
        SelectionContainer {
            Text(
                text = state.draft,
                // v8.7 — explicit color: the draft is the text the user must
                // read before approving; it must never fall back to black.
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(12.dp)
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { state.decide(false) }, modifier = Modifier.weight(1f)) { Text(strings.panel.confirmDontSend) }
        GradientButton(onClick = { state.decide(true) }, modifier = Modifier.weight(1f)) { Text(strings.panel.confirmSend) }
    }
}

/** (v5) Plan card: skill name + resolved steps, Jalankan / Batal. Nothing runs until Jalankan. */
@Composable
private fun PlanBody(state: PanelState.Plan) {
    val strings = LocalStrings.current
    // v8.7 — explicit colors: the plan is the approval card the user reads
    // before anything runs; it must never fall back to black.
    Text(strings.panel.planTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    Text(state.skillName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    // v8.9 — langkah plan bisa diseleksi/di-copy.
    SelectionContainer {
        Column(
            modifier = Modifier
                .heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            state.steps.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { state.decide(false) }, modifier = Modifier.weight(1f)) { Text(strings.panel.planCancel) }
        GradientButton(onClick = { state.decide(true) }, modifier = Modifier.weight(1f)) { Text(strings.panel.planRun) }
    }
}

/** (v5) One irreversible step (ActionGate): approve it, or the skill aborts. */
@Composable
private fun StepConfirmBody(state: PanelState.StepConfirm) {
    val strings = LocalStrings.current
    // v8.7 — explicit colors (see PlanBody).
    Text(strings.panel.stepTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    // v8.9 — deskripsi langkah bisa diseleksi/di-copy.
    SelectionContainer {
        Text(state.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
    Text(strings.panel.stepQuestion, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { state.decide(false) }, modifier = Modifier.weight(1f)) { Text(strings.panel.stepCancel) }
        GradientButton(onClick = { state.decide(true) }, modifier = Modifier.weight(1f)) { Text(strings.panel.stepContinue) }
    }
}
