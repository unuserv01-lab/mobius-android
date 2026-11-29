package com.mobius.agent

import android.view.accessibility.AccessibilityNodeInfo
import com.mobius.accessibility.ActionExecutor
import com.mobius.accessibility.ScreenReader
import com.mobius.ai.PromptBuilder
import com.mobius.core.AgentType
import com.mobius.core.AppConfig
import com.mobius.core.FileExtractor
import com.mobius.core.MemoryType
import com.mobius.core.RoutedIntent
import com.mobius.notification.CapturedNotification
import com.mobius.ui.AppLanguage
import com.mobius.ui.stringsFor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Creates ONE subagent per task. Nothing is cached or reused (P2). */
class AgentFactory {
    fun create(type: AgentType, taskId: String, tools: AgentTools): SubAgent = when (type) {
        AgentType.REPLY_WHATSAPP -> ReplyWhatsAppAgent(taskId, tools)
        AgentType.CHAT -> ChatAgent(taskId, tools)
        AgentType.SUMMARIZE_PAGE -> SummarizePageAgent(taskId, tools)
        // v9.2.4 — dynamic agent: behaviour from an AgentDefinition (data),
        // resolved from the RoutedIntent at run time (see DynamicAgent).
        AgentType.DYNAMIC -> DynamicAgent(taskId, tools)
        // Skills never reach the factory: the Orchestrator runs them via SkillRunner.
        AgentType.SKILL -> throw IllegalArgumentException("Skills run via SkillRunner, not AgentFactory")
    }
}

/** Plain AI answer. Works with no cross-app permission at all. */
class ChatAgent(taskId: String, tools: AgentTools) : SubAgent(taskId, tools) {
    override val name = "ChatTask"

    override suspend fun execute(ctx: TaskContext, intent: RoutedIntent): AgentResult {
        tools.status("Thinking...")
        val heavy = ctx.userText.length > 400
        val answer = tools.ai.generate(taskId, PromptBuilder.chatPrompt(ctx.userText, ctx), heavy)
        return AgentResult(success = true, message = answer.text)
    }
}

/**
 * v7.4 — 3rd agent type: summarize the page currently on screen ("ringkas halaman ini").
 * 1) Reads the visible screen text of the foreground app through the
 *    reading-optimized [DocumentText] path (NO taps, NO typing — read-only,
 *    so no screen lock and no ActionGate involvement). 2) Truncates to
 *    FileExtractor.MAX_CHARS (8000, the same convention as attached files).
 * 3) Asks the AI through the SAME fallback chain as chat (AIRouter.generate:
 *    Nano -> Gemini cloud 30s -> OpenRouter if a key is stored), with
 *    heavy=true — an 8000-char summary is heavy reasoning, never a Nano job.
 * 4) Returns the summary as the outcome.
 *
 * (v8.7) Step 1 used to call plain readScreen (first 200 texts in tree
 * order, 500-node walk cap): on a real web page that returns browser chrome
 * + site nav, not the article — the AI "summarized" navigation labels.
 * readDocument selects long-form body copy instead; see [DocumentText].
 *
 * Honest failure (never an invented summary): no accessibility reader, no foreground
 * app, or too little readable text (canvas-drawn apps, games, video players) all
 * return a plain-language failure in the user's language.
 */
class SummarizePageAgent(taskId: String, tools: AgentTools) : SubAgent(taskId, tools) {
    override val name = "SummarizePageTask"

    override suspend fun execute(ctx: TaskContext, intent: RoutedIntent): AgentResult {
        val s = stringsFor(tools.language)
        val reader = tools.reader
            ?: return AgentResult(false, s.summarize.sumNoAccess)

        // Foreground app from UsageStats (already excludes MOBIUS itself); fall back to
        // the active window. Never read our own bubble window: its text is our UI, not
        // the page the user asked about.
        val pkg = ctx.foregroundApp ?: reader.currentPackage()
        if (pkg.isNullOrBlank() || pkg == MOBIUS_PACKAGE) {
            return AgentResult(false, s.summarize.sumNoApp)
        }

        tools.status(s.summarize.sumReading)
        // v8.7 — readDocument, not readScreen: long-form body copy wins over
        // browser chrome / site nav, so the AI summarizes the article, not
        // the navigation (see DocumentText for the root cause).
        val pageText = reader.readDocument(pkg, FileExtractor.MAX_CHARS)
        if (pageText.length < MIN_READABLE_CHARS) {
            return AgentResult(false, s.summarize.sumNoText)
        }

        tools.status(s.summarize.sumSummarizing)
        // v9.2.2 — multi-language: the language the user asked for in the command wins
        // ("ringkas ... bahasa jepang" -> Japanese); only when the command names no
        // language do we fall back to the app language (EN/ID). The old code took the
        // language ONLY from the app setting, so an explicit request was ignored.
        val languageName = PromptBuilder.requestedLanguage(ctx.userText)
            ?: if (tools.language == AppLanguage.EN) "English" else "Bahasa Indonesia"
        val answer = tools.ai.generate(
            taskId,
            PromptBuilder.summarizePrompt(pageText, languageName, ctx),
            needsHeavyReasoning = true,
        )
        val summary = answer.text.trim()
        if (summary.isBlank()) return AgentResult(false, s.summarize.sumFailed)
        return AgentResult(success = true, message = summary)
    }

    private companion object {
        /** Below this the screen holds only nav labels/buttons — not a summarizable page. */
        const val MIN_READABLE_CHARS = 50
        /** Our own package (aapt2: com.mobius) — never summarize our own bubble. */
        const val MOBIUS_PACKAGE = "com.mobius"
    }
}

/**
 * End-to-end cross-app task: read the last WhatsApp notification, draft/confirm a reply, then
 * open the chat, type and send it through the AccessibilityService.
 */
class ReplyWhatsAppAgent(taskId: String, tools: AgentTools) : SubAgent(taskId, tools) {
    override val name = "ReplyTask"

    override suspend fun execute(ctx: TaskContext, intent: RoutedIntent): AgentResult {
        // 0) The WA watcher gates ALL notification-based WhatsApp replies: with it
        // OFF, MOBIUS must not read or act on WhatsApp notifications at all.
        if (!ctx.waWatcherOn) {
            return AgentResult(
                false,
                "WA watcher is off. Turn it on in Settings (WA watcher) to reply from " +
                    "WhatsApp notifications, or reply from the open chat instead."
            )
        }

        // 1) Read the last WhatsApp notification (NotificationListenerService).
        // 1b) No notification? Fall back to the open WhatsApp chat ("this page"):
        // read the last message from the screen the user is looking at. The
        // confirm-send step (4) still shows the draft + sender before sending,
        // so a best-effort read can never send to the wrong person silently.
        tools.status("Reading last WhatsApp message...")
        val msg = ctx.recentNotifications.lastOrNull { it.packageName in AppConfig.WHATSAPP_PACKAGES }
            ?: when (val open = readOpenChatMessage()) {
                is OpenChatResult.Found -> open.msg
                is OpenChatResult.Failed -> return AgentResult(
                    false,
                    "I couldn't find a recent WhatsApp notification, and the open-chat fallback failed (${open.step}). " +
                        "Check that Notification access is enabled and that a message arrived in the last " +
                        "${AppConfig.NOTIFICATION_TTL_MS / 60_000} minutes, or open the chat you want to reply to first."
                )
            }

        // 2) Cross-app capability check BEFORE spending any AI call (P8: degrade, don't crash).
        val reader = tools.reader
        val executor = tools.executor
        if (reader == null || executor == null) {
            return AgentResult(
                false,
                "Accessibility access is off, so I can't operate WhatsApp. Enable it in " +
                    "Settings > Accessibility > ${AppConfig.APP_NAME}."
            )
        }

        // 3) Draft the reply (user-dictated text wins; otherwise the AI layer drafts it).
        // v9.2.3 — echo guard: a small model given a long message as context tends to
        // reproduce/paraphrase it instead of writing a short reply, so a draft that
        // heavily overlaps the message is never shown in the confirm dialog. Retry once
        // with a strengthened prompt; if it still echoes, fall back to a generic short
        // reply in the requested language. User-dictated text skips the guard entirely
        // (exact words are the user's choice, even if they repeat the message).
        val draft = (intent.replyText ?: run {
            tools.status("Drafting a reply...")
            var candidate = tools.ai.generate(taskId, PromptBuilder.replyPrompt(ctx.userText, msg, ctx)).text
                .trim().trim('"')
            if (isEchoDraft(candidate, msg.text)) {
                tools.status("Drafting a reply...")
                candidate = tools.ai.generate(
                    taskId,
                    PromptBuilder.replyPrompt(ctx.userText, msg, ctx, emphasizeNewReply = true),
                ).text.trim().trim('"')
                if (isEchoDraft(candidate, msg.text)) {
                    candidate = PromptBuilder.genericReply(
                        PromptBuilder.requestedLanguage(ctx.userText)
                            ?: if (tools.language == AppLanguage.EN) "English" else "Bahasa Indonesia",
                    )
                }
            }
            candidate
        }).trim().trim('"').take(500)
        if (draft.isBlank()) return AgentResult(false, "I couldn't draft a reply.")

        // 4) Human-in-the-loop (setting, default ON): never message someone without approval.
        if (!tools.confirmSend(msg.sender, draft)) {
            return AgentResult(false, "Cancelled. Nothing was sent.")
        }

        // 5) Open the exact chat. With a notification PendingIntent, fire it — it opens
        // the exact chat. WITHOUT one (open-chat fallback) the chat is ALREADY open
        // underneath the bubble: confirmSend closed the panel on approval, so do NOT
        // launchApp — its launcher intent drops the user to the chat LIST, i.e. out of
        // the chat they were in (v9.2.3). Wait for the input first; only as a last
        // resort relaunch WhatsApp and tap the sender's row.
        tools.status("Opening WhatsApp...")
        val pkg = msg.packageName
        val hasIntent = msg.contentIntent != null
        if (hasIntent && !executor.firePendingIntent(msg.contentIntent!!)) {
            return AgentResult(false, "I couldn't open WhatsApp.")
        }

        val input = if (hasIntent) {
            executor.waitFor(8_000) { reader.findChatInput(pkg) }
        } else {
            executor.waitFor(12_000) { reader.findChatInput(pkg) }
                ?: reopenAndOpenChat(pkg, msg.sender, reader, executor)
        } ?: return AgentResult(false, "WhatsApp's chat did not open in time.")

        // 6) Type, then find the Send button (only matches a button literally labelled Send).
        tools.status("Typing reply...")
        if (!executor.setText(input, draft)) {
            return AgentResult(false, "WhatsApp did not accept the text.")
        }
        val send = executor.waitFor(3_000) { reader.findSendButton(pkg) }
            ?: return AgentResult(false, "I typed the reply but couldn't find WhatsApp's Send button. It was NOT sent.")

        tools.status("Sending...")
        if (!executor.click(send)) return AgentResult(false, "I couldn't press Send. The reply was NOT sent.")

        // 7) Verify: the input box should no longer contain our draft.
        val cleared = executor.waitFor(3_000) {
            reader.findChatInput(pkg)?.let { if (it.text?.toString() != draft) true else null }
        }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        return if (cleared == true) {
            AgentResult(
                success = true,
                message = "Done. Replied to ${msg.sender} at $time.",
                // Outcome only: the message text itself is not proposed for storage.
                proposals = listOf(MemoryProposal(MemoryType.TASK_RESULT, "Replied to ${msg.sender} at $time")),
            )
        } else {
            AgentResult(false, "I pressed Send but couldn't confirm delivery on screen. Please check WhatsApp.")
        }
    }

    /**
     * v9.2.3 — last resort when the open chat's input is not visible after the bubble
     * closed (e.g. the user was on the chat list, not in a chat): reopen WhatsApp
     * (launcher intent → chat list) and tap the sender's row, scrolling the list
     * once so an off-screen sender can be found. Returns the chat input, or null.
     */
    private suspend fun reopenAndOpenChat(
        pkg: String,
        sender: String,
        reader: ScreenReader,
        executor: ActionExecutor,
    ): AccessibilityNodeInfo? {
        if (!executor.launchApp(pkg)) return null
        var scrolled = false
        return executor.waitFor(12_000) {
            reader.findChatInput(pkg) ?: run {
                val row = reader.findByText(pkg, sender)
                if (row != null) {
                    executor.click(row)
                } else if (!scrolled) {
                    scrolled = true
                    executor.scrollForwardOnScreen(pkg)
                    reader.findByText(pkg, sender)?.let { executor.click(it) }
                }
                null
            }
        }
    }

    /**
     * Fallback for "reply in this page": when no recent notification exists, read the
     * last message from the open WhatsApp chat on screen. Best-effort only: the sender
     * is the chat title when it can be read, otherwise "WhatsApp chat" — the confirm-send
     * step (4) shows it before anything is sent.
     *
     * v9.2.3 — the sender is only ever a SHORT title-like text (see [pickChatSender]):
     * one WhatsApp bubble is a single text node, so the 29 Nov failure took Tuan's
     * ~2000-char announcement itself as the "sender" — the confirm dialog then showed
     * that announcement as the recipient AND the draft echoed it. A chat title
     * ("Muse", a contact/group name) is short; anything longer is message content,
     * never a title.
     *
     * v9.2.2 — the old version trusted the FOREGROUND app (ctx.foregroundApp, or
     * reader.currentPackage() = the active window). But the MOBIUS bubble IS the active
     * window while the user issues the command, so it reported com.mobius and the
     * fallback bailed out before ever looking for WhatsApp — even with the user staring
     * at an open chat. Now we scan ALL windows for a WhatsApp root instead, whatever
     * the foreground is. The chat input is also no longer a hard requirement: a chat
     * can be open while its input id differs on this WhatsApp version, so a missing
     * input only lowers confidence — we fail only when no readable message exists.
     * (Without the input we cannot be sure a chat, rather than the chat list, is open;
     * the confirm-send step still shows the sender + draft before anything is sent.)
     * Failures name the step that failed, so the cause is visible in the bubble.
     */
    private fun readOpenChatMessage(): OpenChatResult {
        val reader = tools.reader ?: return OpenChatResult.Failed("accessibility reader unavailable")
        val pkg = AppConfig.WHATSAPP_PACKAGES.firstOrNull { reader.rootFor(it) != null }
            ?: return OpenChatResult.Failed("no WhatsApp window found")
        val hasInput = reader.findChatInput(pkg) != null
        val texts = reader.readScreen(pkg, limit = 200)
        val message = texts.lastOrNull { isMessageLike(it) }
            ?: return OpenChatResult.Failed(
                if (hasInput) "no readable message in the open chat"
                else "no readable message in the open chat (chat input not found either)"
            )
        val sender = pickChatSender(texts)
        return OpenChatResult.Found(
            CapturedNotification(
                key = "open-chat-${System.currentTimeMillis()}",
                packageName = pkg,
                sender = sender,
                text = message,
                postTime = System.currentTimeMillis(),
                contentIntent = null,
            )
        )
    }

    /** Outcome of the open-chat fallback: a message, or the exact step that failed. */
    private sealed interface OpenChatResult {
        data class Found(val msg: CapturedNotification) : OpenChatResult
        data class Failed(val step: String) : OpenChatResult
    }

    /** True when a visible text looks like a chat message (not UI chrome, a time, or a date header). */
    private fun isMessageLike(text: String): Boolean {
        val t = text.trim()
        if (t.length < 2) return false
        if (t in UI_CHROME) return false
        if (t.startsWith("Type a message", ignoreCase = true)) return false
        if (t.startsWith("Messages are end-to-end encrypted", ignoreCase = true)) return false
        if (t.startsWith("This message was deleted", ignoreCase = true)) return false
        if (TIME_ONLY.matches(t)) return false
        if (DATE_ONLY.matches(t)) return false
        return true
    }

    companion object {
        /** A chat title ("Muse", a contact/group name) is short; message content is not. */
        internal const val MAX_CHAT_TITLE_CHARS = 40

        /**
         * v9.2.3 — the chat title out of the screen texts: the FIRST title-like text
         * that is at most [MAX_CHAT_TITLE_CHARS] long. A WhatsApp message bubble is a
         * single text node, so without the cap a long message is picked as the
         * "sender" (29 Nov: Tuan's ~2000-char announcement became the recipient in
         * the confirm dialog). Falls back to "WhatsApp chat" when no short title
         * exists. (The message itself is picked separately by [ReplyWhatsAppAgent]
         * via isMessageLike — this only ever names the sender.)
         */
        internal fun pickChatSender(texts: List<String>): String =
            texts.firstOrNull { it.trim().length <= MAX_CHAT_TITLE_CHARS && isTitleLike(it) }
                ?.trim() ?: "WhatsApp chat"

        /** True when a visible text looks like the chat title in the toolbar. */
        internal fun isTitleLike(text: String): Boolean {
            val t = text.trim()
            if (t.length < 2) return false
            if (t in UI_CHROME) return false
            if (TIME_ONLY.matches(t)) return false
            if (DATE_ONLY.matches(t)) return false
            return true
        }

        /**
         * v9.2.3 — echo guard (used by execute step 3). True when [draft] heavily
         * overlaps [message]: the draft starts with a long run of the message's
         * start, or most of the draft's words appear in the message. A small model
         * fed a long message tends to reproduce it instead of answering it; such a
         * draft must never reach the confirm dialog. The word test needs a few words
         * to be meaningful, so 1–3 word replies skip it (a short "OK" / "ありがとう"
         * is a real reply, not an echo).
         */
        internal fun isEchoDraft(draft: String, message: String): Boolean {
            val d = draft.trim().lowercase(Locale.ROOT)
            val m = message.trim().lowercase(Locale.ROOT)
            if (d.isEmpty() || m.isEmpty()) return false
            if (d.length >= 40 && m.startsWith(d.take(40))) return true
            val draftWords = d.split(Regex("\\s+")).filter { it.length > 1 }.toSet()
            if (draftWords.size < 4) return false
            val messageWords = m.split(Regex("\\s+")).toSet()
            return draftWords.count { it in messageWords }.toDouble() / draftWords.size > 0.6
        }

        /** WhatsApp UI labels and system lines — never a message and never a chat title. */
        private val UI_CHROME = setOf(
            "WhatsApp", "Search", "Chats", "Calls", "Status", "Camera",
            "Type a message", "Message", "online", "typing…", "typing...",
            "Today", "Yesterday", "Call", "Video call", "Mute", "Unmute",
            "Info", "Media", "More", "Reply", "Forward", "Delete", "Copy",
            "Star", "React", "Gallery", "Document", "Location", "Contact", "Audio", "GIF", "Stickers",
        )
        /** A bare time ("12:34", "12:34 PM") — a message timestamp, not a message. */
        private val TIME_ONLY = Regex("""^\d{1,2}:\d{2}(\s?[AP]M)?$""")
        /** A bare date header ("29 November 2026", "November 29, 2026", "29/11/2026"). */
        private val DATE_ONLY = Regex("""^\d{1,2}\s+\w+\s+\d{4}$|^\w+\s+\d{1,2},?\s+\d{4}$|^\d{1,2}/\d{1,2}/\d{2,4}$""")
    }
}
