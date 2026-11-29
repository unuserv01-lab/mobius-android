package com.mobius.core

/**
 * v9.0 — the builder agent's prompt + output extraction (pure Kotlin, no
 * Android: unit-tested).
 *
 * The "builder agent" is not a new model: it is the normal AI router
 * ([com.mobius.ai.AIRouter]) asked, with this prompt, to draft ONE skill
 * JSON from the user's plain-language description. The prompt carries the
 * whole contract (schema + the exact tool list + the rules), so the model
 * cannot invent a tool or a field the runner does not understand — and
 * whatever it returns is still checked by [SkillValidator] before it is
 * saved, so a bad draft can never reach the registry.
 *
 * The model is asked for JSON ONLY (no prose around it); [extractJson]
 * tolerates the usual wrappers anyway (```json fence, or prose before /
 * after the object) so a chatty model does not fail the whole flow.
 */
object SkillBuilder {

    /**
     * Prompt that turns a user's description into a skill JSON draft.
     * Written in English (the app's default language since v9.0); the skill
     * name/description/triggers themselves may stay in the user's language.
     */
    fun buildDraftPrompt(description: String, triggersHint: String = ""): String {
        val tools = SkillRunner.KNOWN_TOOLS.sorted().joinToString(", ")
        return buildString {
            appendLine("You are the MOBIUS skill builder. Write ONE skill as a JSON object.")
            appendLine("A skill is a declarative recipe: the deterministic runner executes its")
            appendLine("steps in order using only the tools below. It never calls the LLM itself.")
            appendLine()
            appendLine("The user wants this skill:")
            appendLine(description.trim())
            if (triggersHint.isNotBlank()) {
                appendLine()
                appendLine("Suggested trigger phrases from the user: $triggersHint")
            }
            appendLine()
            appendLine("Rules (all mandatory):")
            appendLine("1. Output ONLY the JSON object, no explanation, no markdown fences.")
            appendLine("2. \"id\": lowercase_snake, unique, starting with a letter.")
            appendLine("3. \"triggers\": at least 2 trigger phrases the user would actually say,")
            appendLine("   in the user's language. Multi-word phrases beat single generic words.")
            appendLine("4. \"steps\": each step has \"tool\" and \"args\". Use ONLY these tools:")
            appendLine("   $tools")
            appendLine("   Never invent a tool. If the request needs a tool that is not listed,")
            appendLine("   use the closest listed tool and say so in \"description\".")
            appendLine("5. Refer to parameters as \$name in args; declare them in \"params\"")
            appendLine("   with \"required\" true/false and a \"default\" when sensible.")
            appendLine("6. Keep \"maxSteps\" <= 20 and \"timeoutMs\" <= 60000 unless the task")
            appendLine("   clearly needs more. Set \"summarize\" true only when the skill's")
            appendLine("   result needs a written summary for the user.")
            appendLine()
            appendLine("JSON schema (exact keys):")
            appendLine("{")
            appendLine("  \"id\": \"...\", \"name\": \"...\", \"description\": \"...\",")
            appendLine("  \"triggers\": [\"...\"],")
            appendLine("  \"params\": [{\"name\": \"...\", \"required\": true, \"default\": \"...\"}],")
            appendLine("  \"steps\": [{\"tool\": \"...\", \"args\": {\"...\": \"...\"}, \"maxRetries\": 0}],")
            appendLine("  \"maxSteps\": 20, \"timeoutMs\": 60000, \"summarize\": false")
            appendLine("}")
        }
    }

    /**
     * Pulls the skill JSON out of model output. Accepts: a ```json fenced
     * block, a bare {...} object, or an object with prose around it.
     * Returns null when no balanced JSON object is found.
     */
    fun extractJson(text: String): String? {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!fenced.isNullOrBlank()) {
            val fromFence = extractBalancedObject(fenced)
            if (fromFence != null) return fromFence
        }
        return extractBalancedObject(text)
    }

    /** First balanced {...} object in the text (string-aware: braces inside quotes don't count). */
    private fun extractBalancedObject(text: String): String? {
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (start < 0) start = i
                    depth++
                }
                '}' -> {
                    if (start < 0) continue
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
