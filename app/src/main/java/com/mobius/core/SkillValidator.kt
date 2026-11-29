package com.mobius.core

import org.json.JSONObject

/**
 * v9.0 — validation for user-added skills (pure Kotlin, no Android: unit-tested).
 *
 * A skill is DATA the user (or the builder agent) writes, so it must be
 * checked BEFORE it is saved and before the registry ever loads it:
 *   - id present, lowercase_snake, unique per file (the registry enforces
 *     uniqueness across files by priority);
 *   - name non-blank, triggers non-empty (a skill with no trigger can never
 *     be matched — it would be dead weight);
 *   - at least one step, every step.tool in [SkillRunner.KNOWN_TOOLS] (a
 *     typo'd tool must fail HERE, with a readable error, not at runtime in
 *     front of the user);
 *   - maxSteps (1..100) and timeoutMs (1_000..300_000) inside sane bounds
 *     (checked on the raw JSON — parseSkill() clamps them silently).
 *
 * Validation is fail-closed: anything unparseable or out of bounds returns
 * valid=false with every problem listed (not just the first), so the
 * builder UI can show all of them at once.
 */
data class SkillValidation(
    val valid: Boolean,
    val errors: List<String>,
    /** The parsed skill when valid (null otherwise). */
    val skill: Skill?,
)

object SkillValidator {

    private val ID_PATTERN = Regex("^[a-z][a-z0-9_]*$")

    /** Validates one skill JSON object (already parsed). */
    fun validateJson(json: JSONObject): SkillValidation {
        val errors = mutableListOf<String>()
        val skill = try {
            parseSkill(json)
        } catch (e: Exception) {
            null
        }
        if (skill == null) {
            // parseSkill already returns null for missing id/steps; give the
            // specific reason instead of a generic "malformed".
            if (json.optString("id").isBlank()) errors += "Missing skill id."
            if (json.optJSONArray("steps") == null) errors += "Missing steps array."
            if (errors.isEmpty()) errors += "Skill JSON is malformed."
            return SkillValidation(false, errors, null)
        }
        if (!ID_PATTERN.matches(skill.id)) {
            errors += "Skill id '${skill.id}' must be lowercase_snake (letters, digits, underscore, starting with a letter)."
        }
        if (skill.name.isBlank()) errors += "Skill name must not be empty."
        if (skill.triggers.isEmpty()) {
            errors += "Skill needs at least one trigger phrase, otherwise it can never be matched."
        }
        if (skill.steps.isEmpty()) errors += "Skill needs at least one step."
        val unknownTools = skill.steps.map { it.tool }.distinct().filter { it !in SkillRunner.KNOWN_TOOLS }
        for (tool in unknownTools) {
            errors += "Unknown tool '$tool' — a skill may only use tools MOBIUS already has."
        }
        // Bounds are checked on the RAW JSON values, not on skill.maxSteps /
        // skill.timeoutMs: parseSkill() silently clamps them (maxSteps 1..100,
        // timeoutMs 1000..300000), so checking the parsed values could never
        // fail. A draft that asks for more is REJECTED here (honest), not
        // silently clamped.
        if (json.has("maxSteps")) {
            val raw = json.optInt("maxSteps", 20)
            if (raw !in 1..100) errors += "maxSteps must be between 1 and 100 (got $raw)."
        }
        if (json.has("timeoutMs")) {
            val raw = json.optLong("timeoutMs", 60_000)
            if (raw !in 1_000..300_000) errors += "timeoutMs must be between 1000 and 300000 (got $raw)."
        }
        return SkillValidation(errors.isEmpty(), errors, if (errors.isEmpty()) skill else null)
    }

    /** Validates skill JSON from raw text (the builder's draft output). */
    fun validateJsonText(text: String): SkillValidation {
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            return SkillValidation(false, listOf("Not valid JSON: ${e.message}"), null)
        }
        return validateJson(json)
    }

    /**
     * Serializes a [Skill] back to its JSON file form (the exact schema the
     * registry loads). Used to save a builder draft after approval.
     */
    fun skillToJson(skill: Skill): JSONObject {
        val json = JSONObject()
        json.put("id", skill.id)
        json.put("name", skill.name)
        json.put("description", skill.description)
        json.put("triggers", org.json.JSONArray(skill.triggers))
        val params = org.json.JSONArray()
        for (p in skill.params) {
            val pj = JSONObject()
            pj.put("name", p.name)
            pj.put("required", p.required)
            if (p.default != null) pj.put("default", p.default)
            params.put(pj)
        }
        json.put("params", params)
        val steps = org.json.JSONArray()
        for (s in skill.steps) {
            val sj = JSONObject()
            sj.put("tool", s.tool)
            val args = JSONObject()
            for ((k, v) in s.args) args.put(k, v)
            sj.put("args", args)
            if (s.storeAs != null) sj.put("storeAs", s.storeAs)
            if (s.whenExpr != null) sj.put("when", s.whenExpr)
            sj.put("onFail", s.onFail)
            sj.put("maxRetries", s.maxRetries)
            if (s.risk != null) sj.put("risk", s.risk)
            steps.put(sj)
        }
        json.put("steps", steps)
        json.put("maxSteps", skill.maxSteps)
        json.put("timeoutMs", skill.timeoutMs)
        json.put("summarize", skill.summarize)
        return json
    }

    /**
     * Builds the SKILL.md companion file for a skill (same dual format as
     * the built-in skills): frontmatter + Markdown body + the embedded
     * ```json block. The body is the human-readable half — what the skill
     * does, in words.
     */
    fun buildSkillMd(skill: Skill): String {
        val triggers = skill.triggers.joinToString(", ")
        return buildString {
            appendLine("---")
            appendLine("name: ${skill.id}")
            appendLine("description: ${skill.description}")
            appendLine("version: ${skill.version}")
            appendLine("triggers: $triggers")
            appendLine("title: ${skill.name}")
            appendLine("---")
            appendLine("# ${skill.name}")
            appendLine()
            appendLine(skill.description.ifBlank { "Custom skill added from the Skills screen." })
            appendLine()
            appendLine("Triggers: $triggers")
            appendLine()
            appendLine("```json")
            appendLine(skillToJson(skill).toString(2))
            appendLine("```")
        }
    }
}
