package com.mobius.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * v9.2.4 (Fitur 3) — DEFINISI AGEN DINAMIS.
 *
 * A dynamic agent's behaviour lives in DATA, not in Kotlin code: a definition
 * (name, description, instructions, allowed tools, step cap, trigger phrases)
 * is written by the LLM from the user's request ([PromptBuilder.definitionPrompt]),
 * validated, stored in [AgentDefinitionStore], and executed by [DynamicAgent]'s
 * generic loop. No new agent class + rebuild is needed to add a capability —
 * that is what "generate a subagent" means here.
 *
 * A definition can only compose tools that already exist
 * ([PlanningAgent.KNOWN_TOOLS]); it can never invent a new tool. Every tool
 * call the loop makes still goes through [com.mobius.core.ActionGate] and
 * confirm-before-send, exactly like [PlanningAgent].
 */
data class AgentDefinition(
    /** Unique id, lowercase slug, e.g. "price-hunter". */
    val name: String,
    /** One line: what this agent does. */
    val description: String,
    /** The agent's instructions — the "brain" in data, fed to the LLM each step. */
    val systemPrompt: String,
    /** Subset of [PlanningAgent.KNOWN_TOOLS] this agent may call. */
    val allowedTools: List<String>,
    /** Step cap for one run, clamped to 1..[MAX_ALLOWED_STEPS] at runtime. */
    val maxSteps: Int = DEFAULT_MAX_STEPS,
    /** Phrases the user says to invoke this agent ("cari harga", "bandingkan harga"). */
    val triggers: List<String> = emptyList(),
) {
    /** Problems that must be fixed before this definition may run or be stored. */
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (!NAME_REGEX.matches(name)) {
            problems += "name '$name' must be a lowercase slug (letters, digits, hyphens; must start with a letter or digit)"
        }
        if (description.isBlank()) problems += "description is blank"
        if (systemPrompt.isBlank()) problems += "systemPrompt is blank"
        if (allowedTools.isEmpty()) {
            problems += "allowedTools is empty — an agent that may call no tool cannot do anything"
        }
        val unknown = allowedTools.filter { it !in PlanningAgent.KNOWN_TOOLS }
        if (unknown.isNotEmpty()) {
            problems += "unknown tools: ${unknown.joinToString(", ")} (known tools: ${PlanningAgent.KNOWN_TOOLS.sorted().joinToString(", ")})"
        }
        if (maxSteps !in 1..MAX_ALLOWED_STEPS) {
            problems += "maxSteps $maxSteps is out of range (1..$MAX_ALLOWED_STEPS)"
        }
        return problems
    }

    /** The step cap actually enforced at runtime (defensive clamp). */
    fun effectiveMaxSteps(): Int = maxSteps.coerceIn(1, MAX_ALLOWED_STEPS)

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description)
        put("systemPrompt", systemPrompt)
        put("allowedTools", JSONArray(allowedTools))
        put("maxSteps", maxSteps)
        put("triggers", JSONArray(triggers))
    }

    companion object {
        /** Hard cap: a dynamic run never exceeds the planning loop's cap. */
        const val MAX_ALLOWED_STEPS = 15

        /** Default cap for a generated definition. */
        const val DEFAULT_MAX_STEPS = 10

        private val NAME_REGEX = Regex("^[a-z0-9][a-z0-9-]*$")

        /** Null when the JSON is malformed or a required field is missing/blank. */
        fun fromJson(json: JSONObject): AgentDefinition? = try {
            val name = json.optString("name").trim().lowercase()
            val description = json.optString("description").trim()
            val systemPrompt = json.optString("systemPrompt").trim()
            val allowedTools = json.optJSONArray("allowedTools")?.let { arr ->
                List(arr.length()) { i -> arr.optString(i).trim() }.filter { it.isNotEmpty() }
            } ?: emptyList()
            val maxSteps = if (json.has("maxSteps")) json.optInt("maxSteps", DEFAULT_MAX_STEPS) else DEFAULT_MAX_STEPS
            val triggers = json.optJSONArray("triggers")?.let { arr ->
                List(arr.length()) { i -> arr.optString(i).trim() }.filter { it.isNotEmpty() }
            } ?: emptyList()
            if (name.isEmpty() || description.isEmpty() || systemPrompt.isEmpty()) return null
            AgentDefinition(name, description, systemPrompt, allowedTools, maxSteps, triggers)
        } catch (e: Exception) {
            null
        }

        /**
         * Extracts the first {...} block from raw LLM output and parses it.
         * Null when there is no JSON object or it is not a valid definition.
         */
        fun parseDefinitionJson(raw: String): AgentDefinition? = try {
            val json = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            fromJson(json)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * In-memory registry of dynamic agent definitions, keyed by (lowercased) name.
 *
 * Why in-memory, not the SkillRegistry store: definitions are not skills
 * (different schema), and neither [AgentFactory] nor [TaskRouter] receives a
 * Context or a registry — a singleton is the only store both can reach
 * without changing the Orchestrator's wiring. Persistence across restarts is
 * a one-line integration step later: [exportAllJson] / [importJson] round-trip
 * the whole registry through a file the caller (which has a Context) supplies.
 * Definitions created in one session are usable in that session.
 */
object AgentDefinitionStore {

    private val definitions = LinkedHashMap<String, AgentDefinition>()

    /**
     * v9.2.4 — file persistence. The store itself has no Context, so the
     * Orchestrator supplies the file once at startup via [setPersistenceFile];
     * [register] / [remove] then auto-save. Without a file, the store stays
     * in-memory only (definitions are lost when the app dies).
     */
    private var persistenceFile: File? = null

    /** Sets the persistence file and loads any definitions already saved there. */
    fun setPersistenceFile(file: File) {
        persistenceFile = file
        runCatching {
            if (file.exists()) importJson(file.readText())
        }
    }

    /** Writes the whole registry to the persistence file, best-effort. */
    private fun persist() {
        val file = persistenceFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(exportAllJson())
        }
    }

    /**
     * Validates and stores [def] (upsert by name). Returns the validation
     * problems; empty means stored. An invalid definition is never stored.
     */
    fun register(def: AgentDefinition): List<String> {
        val problems = def.validate()
        if (problems.isNotEmpty()) return problems
        definitions[def.name.lowercase()] = def
        persist()
        return emptyList()
    }

    fun byName(name: String): AgentDefinition? = definitions[name.trim().lowercase()]

    fun all(): List<AgentDefinition> = definitions.values.toList()

    fun remove(name: String): Boolean {
        val removed = definitions.remove(name.trim().lowercase()) != null
        if (removed) persist()
        return removed
    }

    fun clear() = definitions.clear()

    /**
     * Keyword match on trigger phrases, mirroring [com.mobius.core.SkillRegistry]:
     * a multi-word trigger phrase contained in the request scores +3, a
     * single-word trigger scores +2, any word of a trigger present scores +1
     * (deduped per definition). A match needs score >= 3 AND to strictly beat
     * the runner-up; anything else is "no clear match" (null).
     */
    fun match(userText: String): AgentDefinition? {
        val t = userText.lowercase()
        var best: AgentDefinition? = null
        var bestScore = 0
        var secondScore = 0
        for (def in definitions.values) {
            val score = score(def, t)
            if (score > bestScore) {
                secondScore = bestScore
                bestScore = score
                best = def
            } else if (score > secondScore) {
                secondScore = score
            }
        }
        return if (best != null && bestScore >= MATCH_THRESHOLD && bestScore > secondScore) best else null
    }

    private fun score(def: AgentDefinition, text: String): Int {
        var score = 0
        val countedWords = mutableSetOf<String>()
        for (trigger in def.triggers) {
            val tr = trigger.trim().lowercase()
            if (tr.isEmpty()) continue
            if (' ' in tr) {
                if (tr in text) score += 3
            } else {
                if (tr in text) score += 2
            }
            for (word in tr.split(Regex("\\s+"))) {
                if (word.length >= 3 && word in text && countedWords.add(word)) score += 1
            }
        }
        // The definition's own name is also an invocation ("pakai agen price-hunter").
        if (def.name in text) score += 3
        return score
    }

    /** Whole registry as one JSON array string (for file persistence). */
    fun exportAllJson(): String {
        val arr = JSONArray()
        for (def in definitions.values) arr.put(def.toJson())
        return arr.toString()
    }

    /**
     * Imports definitions from [exportAllJson] output. Invalid entries are
     * skipped. Returns how many were stored.
     */
    fun importJson(jsonText: String): Int {
        var stored = 0
        try {
            val arr = JSONArray(jsonText)
            for (i in 0 until arr.length()) {
                val def = arr.optJSONObject(i)?.let { AgentDefinition.fromJson(it) } ?: continue
                if (register(def).isEmpty()) stored++
            }
        } catch (e: Exception) {
            // Malformed export: nothing more to import.
        }
        return stored
    }

    private const val MATCH_THRESHOLD = 3
}
