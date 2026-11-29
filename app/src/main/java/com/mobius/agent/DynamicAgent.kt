package com.mobius.agent

import com.mobius.ai.PromptBuilder
import com.mobius.core.ActionGate
import com.mobius.core.AppConfig
import com.mobius.core.GateDecision
import com.mobius.core.GateDecisionRecord
import com.mobius.core.KnownApps
import com.mobius.core.RoutedIntent
import com.mobius.core.StepResult
import com.mobius.core.ToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * v9.2.4 (Fitur 3) — GENERIC DYNAMIC AGENT.
 *
 * The behaviour of this agent comes from an [AgentDefinition] (DATA), not from
 * hardcoded Kotlin: the definition's system prompt is fed to the LLM every
 * step, and the loop may only call the tools the definition allows. That is
 * how MOBIUS "generates a subagent": the LLM writes a definition
 * ([PromptBuilder.definitionPrompt]), it is validated + stored in
 * [AgentDefinitionStore], and this class runs it — no new agent class and no
 * rebuild per capability.
 *
 * The loop mirrors [PlanningAgent] (observe → plan one JSON step → gate →
 * execute → observe again, cap + timeout + 3-strike abort + [ExecutionGuards]),
 * with two deliberate differences, both forced by how the agent is created:
 *  - [AgentFactory.create] hands an agent only [AgentTools] (ai, reader,
 *    executor) — the Layer-1 [com.mobius.core.Tool] and the screen lock live
 *    in the Orchestrator and are only passed to [PlanningAgent]. So this
 *    class implements the SAME 13-tool dispatch ([PlanningAgent.KNOWN_TOOLS])
 *    directly on [tools].reader / [tools].executor. Tool names and semantics
 *    match PlanningAgent's dispatch exactly.
 *  - The wall-clock deadline uses [System.currentTimeMillis] instead of
 *    [android.os.SystemClock.elapsedRealtime], so the loop is unit-testable
 *    on the JVM (a wall-clock jump could stretch/shrink the budget; the
 *    step cap still bounds the run).
 *
 * Safety (unchanged from PlanningAgent): EVERY tool call goes through
 * [ActionGate.check] first; a send step is confirmed via
 * [AgentTools.confirmSend] (confirm-before-send); a non-send step that
 * needs approval is DENIED (fail-closed — this agent has no approval hook,
 * unlike PlanningAgent which receives one from the Orchestrator); a
 * definition can never call a tool outside its allowedTools, and never the
 * "code" tool (there is no code executor on this path).
 */
class DynamicAgent(
    taskId: String,
    tools: AgentTools,
    private val definition: AgentDefinition? = null,
) : SubAgent(taskId, tools) {

    override val name: String get() = currentDefinition?.name ?: "DynamicAgent"

    /** The definition this run executes (resolved in [execute]). */
    private var currentDefinition: AgentDefinition? = definition

    /** Step results + gate decisions, in order — for the task trail (cf. PlanningAgent). */
    val steps = mutableListOf<StepResult>()
    val gateDecisions = mutableListOf<GateDecisionRecord>()

    /** Per-run anti-loop guards (repeat / no-effect / error), same as PlanningAgent. */
    private val guards = ExecutionGuards()

    override suspend fun execute(ctx: TaskContext, intent: RoutedIntent): AgentResult {
        if (intent.createDynamicAgent) return createDefinition(ctx)
        val def = intent.dynamicDefinition ?: definition
            ?: return AgentResult(
                false,
                "No dynamic agent definition for this task — ask me to create one first " +
                    "(e.g. \"buatkan agen pencari harga\").",
            )
        val problems = def.validate()
        if (problems.isNotEmpty()) {
            return AgentResult(
                false,
                "Agent definition '${def.name}' is invalid: ${problems.joinToString("; ")}",
            )
        }
        currentDefinition = def
        if (tools.reader == null) {
            return AgentResult(
                false,
                "Accessibility access is off, so a dynamic agent can't operate other apps. Enable it in " +
                    "Settings > Accessibility > ${AppConfig.APP_NAME}.",
            )
        }
        return runLoop(
            def = def,
            ctx = ctx,
            observe = { observeReal(ctx) },
            generate = { prompt -> tools.ai.generate(taskId, prompt, needsHeavyReasoning = true).text },
            executeTool = { name, args, pkg -> callToolReal(name, args, pkg) },
        )
    }

    /**
     * CREATE mode: the user asked for a new agent ("buatkan agen pencari
     * harga"). The LLM writes the definition, it is validated + stored, and
     * the outcome names the agent so the user can invoke it. The definition
     * is data only — it can only compose tools that already exist, and every
     * tool call it will ever make is still gated at run time.
     */
    private suspend fun createDefinition(ctx: TaskContext): AgentResult {
        val response = try {
            tools.ai.generate(taskId, PromptBuilder.definitionPrompt(ctx.userText), needsHeavyReasoning = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AgentResult(false, "Could not write an agent definition: ${e.message ?: e.javaClass.simpleName}")
        }
        val def = AgentDefinition.parseDefinitionJson(response.text)
            ?: return AgentResult(
                false,
                "I couldn't write a valid agent definition from that request. " +
                    "Try describing the job in one sentence, e.g. \"buatkan agen pencari harga termurah\".",
            )
        val problems = AgentDefinitionStore.register(def)
        if (problems.isNotEmpty()) {
            return AgentResult(
                false,
                "The agent definition I wrote is invalid: ${problems.joinToString("; ")}",
            )
        }
        val trigger = def.triggers.firstOrNull()
        val howToCall = if (trigger != null) "Say \"$trigger\" to use it." else "Ask me to use agent '${def.name}'."
        return AgentResult(
            true,
            "Agent '${def.name}' created: ${def.description} " +
                "It may use: ${def.allowedTools.joinToString(", ")}. $howToCall",
        )
    }

    /**
     * The generic ReAct loop. The three collaborators are parameters (not
     * direct field reads) so unit tests can drive the loop with fakes on the
     * JVM — see DynamicAgentTest. Production [execute] wires the real ones.
     */
    internal suspend fun runLoop(
        def: AgentDefinition,
        ctx: TaskContext,
        observe: suspend () -> String,
        generate: suspend (String) -> String,
        executeTool: suspend (String, Map<String, String>, String?) -> ToolResult,
    ): AgentResult {
        val maxSteps = def.effectiveMaxSteps()
        val deadline = System.currentTimeMillis() + DEFAULT_TIMEOUT_MS
        val history = mutableListOf<String>()
        var lastTypedText: String? = null
        var consecutiveFailures = 0
        var screenSummary = observe()
        for (index in 0 until maxSteps) {
            if (System.currentTimeMillis() > deadline) {
                return AgentResult(
                    false,
                    "Dynamic agent '${def.name}' timed out after ${DEFAULT_TIMEOUT_MS / 1000}s at step ${index + 1}. " +
                        "Last screen: ${screenSummary.take(200)}",
                )
            }
            tools.status("Agent '${def.name}' — step ${index + 1}/$maxSteps...")
            val prompt = PromptBuilder.dynamicStepPrompt(
                def, ctx.userText, screenSummary, history.takeLast(6).joinToString("\n"), index + 1, maxSteps,
            )
            val response = try {
                generate(prompt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return AgentResult(false, "Agent '${def.name}' failed at step ${index + 1}: ${e.message ?: e.javaClass.simpleName}")
            }
            val action = parseAction(response) ?: run {
                record(index, "llm", false, "LLM answer was not valid JSON, skipped.", 0)
                history += "Step ${index + 1}: LLM answer unparsable, no tool run."
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    return AgentResult(false, "Agent '${def.name}' stopped: the model kept answering in an unusable format.")
                }
                continue
            }
            if (action.done) {
                val summary = action.summary?.takeIf { it.isNotBlank() }
                    ?: "Done after ${index + 1} step(s)."
                return AgentResult(true, summary)
            }
            val toolName = action.tool ?: run {
                record(index, "llm", false, "LLM picked no tool and did not report done.", 0)
                history += "Step ${index + 1}: no tool chosen."
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    return AgentResult(false, "Agent '${def.name}' stopped: the model kept choosing no tool.")
                }
                continue
            }
            if (toolName == "code") {
                record(index, toolName, false, "Dynamic agents cannot run code steps.", 0)
                history += "Step ${index + 1}: code steps are not available for dynamic agents."
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    return AgentResult(false, "Agent '${def.name}' stopped: the model kept choosing code steps.")
                }
                continue
            }
            if (toolName !in def.allowedTools) {
                record(index, toolName, false, "Tool '$toolName' is not allowed for agent '${def.name}'.", 0)
                history += "Step ${index + 1}: tool \"$toolName\" is not in this agent's allowed tools (${def.allowedTools.joinToString(", ")})."
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    return AgentResult(false, "Agent '${def.name}' stopped: the model kept picking tools outside its allowed list.")
                }
                continue
            }
            if (toolName !in PlanningAgent.KNOWN_TOOLS) {
                record(index, toolName, false, "Unknown tool: $toolName", 0)
                history += "Step ${index + 1}: unknown tool \"$toolName\"."
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    return AgentResult(false, "Agent '${def.name}' stopped: the model kept picking unknown tools.")
                }
                continue
            }
            // Resolve app names to real packages BEFORE the gate and the call
            // (same as PlanningAgent v7.5).
            val args = if (toolName == "launchApp") {
                val raw = action.args["package"].orEmpty()
                val resolved = KnownApps.resolvePackage(raw, ctx.userText)
                if (resolved != null && resolved != raw) action.args + ("package" to resolved) else action.args
            } else {
                action.args
            }
            // --- ActionGate (v5 rule, same as SkillRunner/PlanningAgent). ---
            val pkg = args["package"]?.takeIf { it.isNotBlank() } ?: currentPackage(ctx)
            val isSend = isSendStep(toolName, args, pkg)
            val risk = if (isSend) ActionGate.RISK_IRREVERSIBLE else null
            val gate = ActionGate.check(toolName, pkg?.takeIf { it.isNotBlank() }, risk)
            when (gate.decision) {
                GateDecision.DENIED -> {
                    gateDecisions += GateDecisionRecord(index, toolName, pkg, GateDecision.DENIED, null, gate.reason)
                    record(index, toolName, false, "Ditolak ActionGate: ${gate.reason}", 0)
                    return AgentResult(false, "Ditolak ActionGate: ${gate.reason}")
                }
                GateDecision.NEEDS_APPROVAL -> {
                    // Sends go through confirm-before-send. Any other irreversible
                    // step has no approval hook on this path, so it is DENIED
                    // (fail-closed) — a future integration step may pass the
                    // Orchestrator's tiered hook here, as PlanningAgent does.
                    val ok = if (isSend) {
                        val draft = lastTypedText?.takeIf { it.isNotBlank() }
                            ?: "Kirim di ${pkg ?: "aplikasi ini"}"
                        tools.confirmSend(pkg ?: "app", draft)
                    } else {
                        false
                    }
                    gateDecisions += GateDecisionRecord(
                        index, toolName, pkg, GateDecision.NEEDS_APPROVAL,
                        if (ok) "approved" else "rejected", gate.reason,
                    )
                    if (!ok) {
                        record(index, toolName, false, "Dibatalkan pengguna: ${gate.reason}", 0)
                        return AgentResult(
                            false,
                            if (isSend) "Dibatalkan pengguna pada langkah ${index + 1} (${toolName})."
                            else "Langkah ${index + 1} (${toolName}) needs approval, but no approval hook is available — denied.",
                        )
                    }
                }
                GateDecision.ALLOW -> Unit
            }
            val screenBefore = screenSummary
            val started = System.currentTimeMillis()
            val result = try {
                executeTool(toolName, args, pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult(false, e.message ?: e.javaClass.simpleName)
            }
            val duration = System.currentTimeMillis() - started
            record(index, toolName, result.success, result.message, duration)
            history += "Step ${index + 1}: $toolName(${describeArgs(args)}) -> ${result.message.take(200)}"
            if (toolName == "type" && result.success) lastTypedText = args["text"]
            if (result.success) {
                consecutiveFailures = 0
            } else if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                return AgentResult(
                    false,
                    "Agent '${def.name}' stopped after $MAX_CONSECUTIVE_FAILURES failed steps. " +
                        "Last failure: ${result.message}",
                )
            }
            screenSummary = observe()
            when (val verdict = guards.record(toolName, args, result.success, screenBefore, screenSummary)) {
                is ExecutionGuards.GuardVerdict.Stop -> return AgentResult(false, verdict.reason)
                is ExecutionGuards.GuardVerdict.Nudge -> history += verdict.message
                ExecutionGuards.GuardVerdict.Allow -> Unit
            }
            delay(200) // let the screen settle before the next observation
        }
        return AgentResult(
            false,
            "Agent '${def.name}' reached the $maxSteps-step cap without finishing. " +
                "Last screen: ${screenSummary.take(200)}",
        )
    }

    /** Reads the current screen through the reader (never the raw tree). */
    private suspend fun observeReal(ctx: TaskContext): String {
        val reader = tools.reader ?: return "No app in foreground (screen unreadable)."
        // A showing keyboard owns the active window: dismiss it first, but
        // ONLY when an IME is actually detected (same rule as PlanningAgent).
        if (reader.isKeyboardVisible()) {
            tools.executor?.back()
            delay(300)
        }
        val pkg = currentPackage(ctx) ?: return "No app in foreground (screen unreadable)."
        return try {
            // Relevance-compressed snapshot, same shape as Tool.readScreen.
            val snap = reader.snapshotText(pkg, 500, 4000)
            "App $pkg — ${snap.text}"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Screen read failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Foreground app from the task snapshot, else whatever owns the active window now. */
    private fun currentPackage(ctx: TaskContext): String? =
        ctx.foregroundApp?.takeIf { it.isNotBlank() }
            ?: tools.reader?.currentPackage()?.takeIf { it.isNotBlank() }

    /** A step counts as "sending" when it presses a Send/Kirim button or submits in a chat app. */
    private fun isSendStep(toolName: String, args: Map<String, String>, pkg: String?): Boolean = when {
        toolName == "tapText" && args["text"]?.trim()?.lowercase() in PlanningAgent.SEND_LABELS -> true
        toolName == "submit" && pkg in AppConfig.WHATSAPP_PACKAGES -> true
        else -> false
    }

    private fun record(index: Int, toolName: String, success: Boolean, message: String, durationMs: Long) {
        steps += StepResult(index, toolName, success, message, durationMs)
    }

    /**
     * The SAME 13-tool dispatch as [PlanningAgent.callTool] (names match the
     * skill JSON schema), implemented directly on [tools].reader /
     * [tools].executor because this agent is created by [AgentFactory], which
     * never receives the Layer-1 [com.mobius.core.Tool]. A null executor
     * fails the action tools honestly; read-only tools only need the reader.
     */
    private suspend fun callToolReal(name: String, args: Map<String, String>, pkg: String?): ToolResult {
        val reader = tools.reader ?: return ToolResult(false, "No screen reader — accessibility service is not running.")
        return when (name) {
            "launchApp" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val ok = executor.launchApp(args.require("package"))
                ToolResult(ok, if (ok) "Launched ${args["package"]}" else "Could not launch ${args["package"]}")
            }
            "tapText" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val ok = executor.tapByText(p, args.require("text"), args["exact"]?.toBooleanStrictOrNull() ?: true)
                ToolResult(ok, if (ok) "Tapped \"${args["text"]}\"" else "Text \"${args["text"]}\" not found on screen.")
            }
            "type" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val node = reader.findEditable(p) ?: reader.findChatInput(p)
                    ?: return ToolResult(false, "No editable field on screen.")
                val ok = executor.setText(node, args.require("text"))
                ToolResult(ok, if (ok) "Typed text." else "Could not type into the field.")
            }
            "submit" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val ok = executor.pressEnter(p)
                ToolResult(ok, if (ok) "Submitted." else "Could not submit.")
            }
            "readScreen" -> {
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val lines = reader.readScreen(p, args["limit"]?.toIntOrNull() ?: 200)
                val text = lines.joinToString("\n").take(4000)
                val data = lines.take(20).mapIndexed { i, line -> i.toString() to line }.toMap() +
                    ("count" to lines.size.toString())
                ToolResult(true, text, data)
            }
            "findText" -> {
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val exact = args["exact"]?.toBooleanStrictOrNull() ?: true
                val found = if (exact) reader.findByText(p, args.require("text")) != null
                else reader.findByTextContains(p, args.require("text")) != null
                ToolResult(found, if (found) "Text \"${args["text"]}\" is visible." else "Text \"${args["text"]}\" not found.")
            }
            "extract" -> {
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val pattern = try {
                    Regex(args.require("pattern"))
                } catch (e: Exception) {
                    return ToolResult(false, "Invalid regex pattern: ${args["pattern"]}")
                }
                val text = reader.readScreen(p, 200).joinToString("\n")
                val matches = pattern.findAll(text).map { it.value }.distinct()
                    .take(args["max"]?.toIntOrNull() ?: 5).toList()
                val data = matches.mapIndexed { i, m -> i.toString() to m }.toMap() +
                    ("count" to matches.size.toString())
                ToolResult(true, matches.joinToString("; "), data)
            }
            "scroll" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val ok = executor.scrollForwardOnScreen(p)
                ToolResult(ok, if (ok) "Scrolled." else "Nothing to scroll.")
            }
            "swipe" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val ok = executor.swipeDirection(args.require("direction"), args["durationMs"]?.toLongOrNull() ?: 300)
                ToolResult(ok, if (ok) "Swiped ${args["direction"]}." else "Swipe failed.")
            }
            "back" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val ok = executor.back()
                ToolResult(ok, if (ok) "Back." else "Back failed.")
            }
            "home" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val ok = executor.home()
                ToolResult(ok, if (ok) "Home." else "Home failed.")
            }
            "wait" -> {
                delay(args["ms"]?.toLongOrNull() ?: 1_000)
                ToolResult(true, "Waited.")
            }
            "waitForText" -> {
                val executor = tools.executor ?: return ToolResult(false, "No executor — accessibility service is not running.")
                val p = pkg ?: return ToolResult(false, "No app in foreground.")
                val found = executor.waitFor(args["timeoutMs"]?.toLongOrNull() ?: 5_000) {
                    if (reader.findByText(p, args.require("text")) != null) true else null
                } != null
                ToolResult(found, if (found) "Text \"${args["text"]}\" appeared." else "Text \"${args["text"]}\" did not appear in time.")
            }
            else -> ToolResult(false, "Unknown tool: $name")
        }
    }

    private fun Map<String, String>.require(key: String): String =
        this[key] ?: throw IllegalArgumentException("missing argument '$key'")

    private fun describeArgs(args: Map<String, String>): String =
        args.entries.joinToString(", ") { (k, v) -> "$k=$v" }

    /** Parses one LLM step: {"done": bool, "summary"?, "tool"?, "args"?}. Null = unparsable. */
    internal fun parseAction(raw: String): DynamicAction? = try {
        val json = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        val done = json.optBoolean("done", false)
        val argsObj = json.optJSONObject("args")
        val args = LinkedHashMap<String, String>()
        argsObj?.keys()?.forEach { k -> args[k] = argsObj.optString(k) }
        DynamicAction(
            done = done,
            summary = json.optString("summary").takeIf { it.isNotBlank() },
            tool = json.optString("tool").takeIf { it.isNotBlank() },
            args = args,
        )
    } catch (e: Exception) {
        null
    }

    internal data class DynamicAction(
        val done: Boolean,
        val summary: String?,
        val tool: String?,
        val args: Map<String, String>,
    )

    companion object {
        /** Default wall-clock budget for one dynamic run (same as PlanningAgent). */
        const val DEFAULT_TIMEOUT_MS = 300_000L

        /** Consecutive failures (bad tool / failed tool / unparsable answer) before giving up. */
        const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
