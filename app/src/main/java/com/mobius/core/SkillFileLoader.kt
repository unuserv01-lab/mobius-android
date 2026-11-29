package com.mobius.core

import org.json.JSONObject
import java.io.File

/**
 * v9.0 — reads user-added skills from a plain directory
 * (filesDir/skills/) with plain java.io only, so the whole path is
 * unit-testable on the JVM without Android.
 *
 * Layout: flat files, `<id>.json` and/or `<id>.md` (same dual format as
 * the APK assets). Sub-folders are ignored — a custom skill is one file,
 * written by the builder after the user's approval.
 *
 * The registry ([SkillRegistry]) owns priority/merging: a custom file
 * with the same id as a built-in skill SHADOWS the built-in one (the
 * user's version wins); the built-in file stays on disk untouched.
 */
object SkillFileLoader {

    /** One file found in the custom dir, with its parsed contents. */
    data class LoadedCustomSkill(
        val file: File,
        /** "json" or "markdown". */
        val kind: String,
        val skill: Skill?,
        val meta: SkillMeta?,
        /** Why this file was skipped (null when loaded). */
        val error: String?,
    )

    /** Lists + parses every .json/.md file in [dir] (empty list when the dir is absent). */
    fun loadFromDir(dir: File): List<LoadedCustomSkill> {
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles()?.filter { it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".md")) }
            ?.sortedBy { it.name } ?: return emptyList()
        return files.map { file -> loadFile(file) }
    }

    /** Parses one file; never throws (a bad file becomes an error entry). */
    fun loadFile(file: File): LoadedCustomSkill {
        return try {
            val text = file.readText()
            when {
                file.name.endsWith(".json") -> {
                    val skill = parseSkill(JSONObject(text))
                    if (skill == null) {
                        LoadedCustomSkill(file, "json", null, null, "Malformed skill JSON.")
                    } else {
                        LoadedCustomSkill(
                            file, "json", skill,
                            SkillMeta(
                                id = skill.id, name = skill.name, description = skill.description,
                                version = skill.version, source = SkillSource.JSON,
                                triggers = skill.triggers, assetPath = file.name,
                                custom = true, filePath = file.absolutePath,
                            ),
                            null,
                        )
                    }
                }
                file.name.endsWith(".md") -> {
                    val meta = SkillMdParser.parseSkillMdMeta(text, file.name)
                    if (meta == null) {
                        LoadedCustomSkill(file, "markdown", null, null, "SKILL.md without usable frontmatter.")
                    } else {
                        LoadedCustomSkill(
                            file, "markdown", null,
                            meta.copy(custom = true, filePath = file.absolutePath),
                            null,
                        )
                    }
                }
                else -> LoadedCustomSkill(file, "?", null, null, "Not a skill file.")
            }
        } catch (e: Exception) {
            LoadedCustomSkill(file, "?", null, null, "Could not read file: ${e.message}")
        }
    }

    /** Reads the full SKILL.md body + steps for a custom .md file (null when unparseable). */
    fun loadMarkdownSkill(file: File): Skill? {
        return try {
            val text = file.readText()
            val parsed = SkillMdParser.parseSkillMd(text, file.name) ?: return null
            SkillMdParser.skillFromMd(parsed)
        } catch (e: Exception) {
            null
        }
    }
}
