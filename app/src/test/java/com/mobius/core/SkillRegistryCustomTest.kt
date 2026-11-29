package com.mobius.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v9.0 — Skill Registry "slot kosong": validator, builder prompt,
 * file loader (filesDir/skills/) and the pure custom-over-builtin merge.
 *
 * All pure JVM (JUnit + real org.json on the test classpath): nothing
 * here needs Android, a Context, or a device. The registry's Android
 * half (SkillRegistry.loadCustomDir wiring, save/delete + reload on the
 * phone) is covered by the merge tests + manual device verification.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.core.SkillRegistryCustomTest"`
 * (Gradle 8.9 cache binary, never ./gradlew — see AGENTS.md.)
 */
class SkillRegistryCustomTest {

    private val validJson = """
        {
          "id": "test_reminder",
          "name": "Test reminder",
          "description": "Sets a reminder.",
          "triggers": ["remind me", "ingatkan saya"],
          "params": [{"name": "text", "required": true}],
          "steps": [{"tool": "setAlarmUi", "args": {"hour": "7", "minute": "0", "package": "com.android.deskclock"}, "maxRetries": 0}],
          "maxSteps": 5,
          "timeoutMs": 30000,
          "summarize": false
        }
    """.trimIndent()

    // ----- SkillValidator -----

    @Test
    fun `valid skill passes validation`() {
        val result = SkillValidator.validateJsonText(validJson)
        assertTrue(result.valid)
        assertTrue(result.errors.isEmpty())
        assertEquals("test_reminder", result.skill?.id)
    }

    @Test
    fun `unknown tool is rejected and named`() {
        val json = validJson.replace("setAlarmUi", "teleportApp")
        val result = SkillValidator.validateJsonText(json)
        assertFalse(result.valid)
        assertTrue(result.errors.any { "teleportApp" in it })
        assertNull(result.skill)
    }

    @Test
    fun `empty triggers are rejected`() {
        val json = validJson.replace(
            "\"triggers\": [\"remind me\", \"ingatkan saya\"]",
            "\"triggers\": []",
        )
        val result = SkillValidator.validateJsonText(json)
        assertFalse(result.valid)
        assertTrue(result.errors.any { "trigger" in it.lowercase() })
    }

    @Test
    fun `bad id is rejected`() {
        val json = validJson.replace("\"id\": \"test_reminder\"", "\"id\": \"Test Reminder!\"")
        val result = SkillValidator.validateJsonText(json)
        assertFalse(result.valid)
    }

    @Test
    fun `maxSteps out of bounds is rejected`() {
        val json = validJson.replace("\"maxSteps\": 5", "\"maxSteps\": 0")
        assertFalse(SkillValidator.validateJsonText(json).valid)
        val json2 = validJson.replace("\"maxSteps\": 5", "\"maxSteps\": 101")
        assertFalse(SkillValidator.validateJsonText(json2).valid)
    }

    @Test
    fun `not JSON is rejected with a readable error`() {
        val result = SkillValidator.validateJsonText("this is not json {")
        assertFalse(result.valid)
        assertTrue(result.errors.isNotEmpty())
    }

    @Test
    fun `skillToJson round-trips through validation`() {
        val first = SkillValidator.validateJsonText(validJson)
        assertTrue(first.valid)
        val serialized = SkillValidator.skillToJson(first.skill!!).toString()
        val second = SkillValidator.validateJsonText(serialized)
        assertTrue(second.valid)
        assertEquals(first.skill!!.id, second.skill!!.id)
        assertEquals(first.skill!!.triggers, second.skill!!.triggers)
    }

    @Test
    fun `buildSkillMd embeds the same JSON`() {
        val skill = SkillValidator.validateJsonText(validJson).skill!!
        val md = SkillValidator.buildSkillMd(skill)
        assertTrue(md.contains("name: test_reminder"))
        assertTrue(md.contains("```json"))
        val extracted = SkillBuilder.extractJson(md)
        assertNotNull(extracted)
        assertTrue(SkillValidator.validateJsonText(extracted!!).valid)
    }

    // ----- SkillBuilder -----

    @Test
    fun `builder prompt lists every known tool and the description`() {
        val prompt = SkillBuilder.buildDraftPrompt("remind me to drink water", "remind me")
        assertTrue(prompt.contains("remind me to drink water"))
        for (tool in SkillRunner.KNOWN_TOOLS) {
            assertTrue("prompt must list tool $tool", prompt.contains(tool))
        }
        assertTrue(prompt.contains("JSON ONLY") || prompt.contains("ONLY the JSON"))
    }

    @Test
    fun `extractJson handles fenced bare and prose-wrapped output`() {
        val fenced = "```json\n{\"id\": \"x\"}\n```"
        assertEquals("{\"id\": \"x\"}", SkillBuilder.extractJson(fenced))
        val bare = "{\"id\": \"y\", \"steps\": []}"
        assertEquals(bare, SkillBuilder.extractJson(bare))
        val prose = "Here is your skill:\n{\"id\": \"z\"}\nHope that helps."
        assertEquals("{\"id\": \"z\"}", SkillBuilder.extractJson(prose))
        assertNull(SkillBuilder.extractJson("no json here at all"))
    }

    @Test
    fun `KNOWN_TOOLS covers every tool the runner dispatches`() {
        // Guard against drift: the validator trusts this set, so a tool
        // the runner knows but the set forgets would be wrongly rejected.
        val expected = setOf(
            "launchApp", "tapText", "type", "submit", "readScreen",
            "findText", "extract", "scroll", "swipe", "back", "home",
            "wait", "waitForText", "setAlarm", "setAlarmUi",
            "readFileScoped", "writeFileScoped", "runCommand",
            "gmailSearch", "gmailRead", "gmailSend",
            "calendarList", "calendarCreate",
            "driveSearch", "docsRead", "browserNavigate", "fetch_page",
        )
        assertEquals(expected, SkillRunner.KNOWN_TOOLS)
    }

    // ----- SkillFileLoader -----

    @Test
    fun `loadFromDir reads json and md, skips bad files`() {
        val dir = kotlin.io.path.createTempDirectory("skills-test").toFile()
        try {
            File(dir, "good.json").writeText(validJson)
            File(dir, "bad.json").writeText("{ not json")
            File(dir, "notes.txt").writeText("ignored")
            File(dir, "good.md").writeText(
                """
                ---
                name: good_md
                title: Good MD
                description: A markdown skill.
                version: 1
                triggers: hello md, test md
                ---
                # Good MD
                Body text.
                ```json
                $validJson
                ```
                """.trimIndent()
            )
            val loaded = SkillFileLoader.loadFromDir(dir)
            assertEquals(3, loaded.size)
            val byName = loaded.associateBy { it.file.name }
            assertNotNull(byName["good.json"]?.skill)
            assertEquals("test_reminder", byName["good.json"]?.skill?.id)
            assertNotNull(byName["good.md"]?.meta)
            assertEquals("good_md", byName["good.md"]?.meta?.id)
            assertNull(byName["bad.json"]?.skill)
            assertNotNull(byName["bad.json"]?.error)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `loadFromDir on a missing dir returns empty`() {
        assertTrue(SkillFileLoader.loadFromDir(File("/tmp/mobius-no-such-dir-xyz")).isEmpty())
    }

    // ----- mergeCustomInto -----

    private fun builtinMeta(
        id: String,
        enabled: Boolean = true,
        useCount: Int = 0,
    ) = SkillMeta(
        id = id, name = id, description = "built-in", version = 1,
        source = SkillSource.JSON, triggers = listOf(id), assetPath = "$id.json",
        enabled = enabled, useCount = useCount,
    )

    private fun customLoaded(file: File, skill: Skill?, meta: SkillMeta?, error: String? = null) =
        SkillFileLoader.LoadedCustomSkill(file, "json", skill, meta, error)

    @Test
    fun `custom skill shadows builtin keeping toggle and useCount`() {
        val builtin = builtinMeta("alarm_set", enabled = false, useCount = 7)
        val builtinSkill = SkillValidator.validateJsonText(validJson).skill!!.copy(id = "alarm_set")
        val customSkill = builtinSkill.copy(name = "My alarm")
        val customMeta = SkillMeta(
            id = "alarm_set", name = "My alarm", description = "custom", version = 1,
            source = SkillSource.JSON, triggers = listOf("my alarm"), assetPath = "alarm_set.json",
            custom = true, filePath = "/tmp/alarm_set.json",
        )
        val (metas, full, fallbacks) = mergeCustomInto(
            listOf(builtin),
            mapOf("alarm_set" to builtinSkill),
            listOf(customLoaded(File("/tmp/alarm_set.json"), customSkill, customMeta)),
        )
        assertEquals(1, metas.size)
        assertEquals("My alarm", metas[0].name)
        assertTrue(metas[0].custom)
        assertFalse(metas[0].enabled) // stored toggle survives the shadow
        assertEquals(7, metas[0].useCount)
        assertEquals("My alarm", full["alarm_set"]?.name)
        assertEquals(builtinSkill, fallbacks["alarm_set"]) // builtin kept as fallback
    }

    @Test
    fun `brand-new custom skill is appended`() {
        val builtin = builtinMeta("alarm_set")
        val customSkill = SkillValidator.validateJsonText(validJson).skill!!
        val customMeta = SkillMeta(
            id = "test_reminder", name = "Test reminder", description = "custom", version = 1,
            source = SkillSource.JSON, triggers = listOf("remind me"), assetPath = "test_reminder.json",
            custom = true, filePath = "/tmp/test_reminder.json",
        )
        val (metas, full, fallbacks) = mergeCustomInto(
            listOf(builtin),
            emptyMap(),
            listOf(customLoaded(File("/tmp/test_reminder.json"), customSkill, customMeta)),
        )
        assertEquals(2, metas.size)
        assertEquals("test_reminder", metas[1].id)
        assertTrue(full.containsKey("test_reminder"))
        assertTrue(fallbacks.isEmpty())
    }

    @Test
    fun `custom md shadows custom json of the same id`() {
        val customJsonSkill = SkillValidator.validateJsonText(validJson).skill!!
        val jsonMeta = SkillMeta(
            id = "test_reminder", name = "Test reminder", description = "json", version = 1,
            source = SkillSource.JSON, triggers = listOf("remind me"), assetPath = "test_reminder.json",
            custom = true, filePath = "/tmp/test_reminder.json",
        )
        val mdMeta = jsonMeta.copy(source = SkillSource.MARKDOWN, assetPath = "test_reminder.md", filePath = "/tmp/test_reminder.md")
        val (metas, full, _) = mergeCustomInto(
            emptyList(),
            emptyMap(),
            listOf(
                customLoaded(File("/tmp/test_reminder.json"), customJsonSkill, jsonMeta),
                // .md entry: no parsed skill (lazy load) — must win over the .json.
                SkillFileLoader.LoadedCustomSkill(File("/tmp/test_reminder.md"), "markdown", null, mdMeta, null),
            ),
        )
        assertEquals(1, metas.size)
        assertEquals(SkillSource.MARKDOWN, metas[0].source)
        assertFalse(full.containsKey("test_reminder")) // lazy-loaded from .md on demand
    }

    @Test
    fun `unparseable custom file is skipped, others still load`() {
        val (metas, full, _) = mergeCustomInto(
            listOf(builtinMeta("alarm_set")),
            emptyMap(),
            listOf(
                SkillFileLoader.LoadedCustomSkill(File("/tmp/bad.json"), "json", null, null, "Malformed skill JSON."),
            ),
        )
        assertEquals(1, metas.size)
        assertEquals("alarm_set", metas[0].id)
        assertTrue(full.isEmpty())
    }
}
