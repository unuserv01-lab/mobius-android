package com.mobius.agent

import com.mobius.accessibility.ActionExecutor
import com.mobius.accessibility.ScreenReader
import com.mobius.ai.AIRouter
import com.mobius.ai.PromptBuilder
import com.mobius.core.ToolResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for v9.2.4 Fitur 3 (DynamicAgent): behaviour from DATA, not code.
 *
 * Covered here (pure JVM, no Android): definition parsing/validation, the
 * store (register / lookup / trigger match / export-import), the two new
 * prompts, the action parser, and the generic loop driven with fakes
 * (stops when done, stops at the step cap, stops after 3 failures, rejects
 * tools outside the definition's allowed list).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.DynamicAgentTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * What these tests can and cannot prove: they prove the definition format,
 * the store, the prompts, and the loop's control flow. Whether the LLM
 * actually writes a good definition, and whether the loop behaves on Tuan's
 * real phone (AccessibilityService + real apps), still needs a live test.
 */
class DynamicAgentTest {

    @Before
    fun setUp() {
        AgentDefinitionStore.clear()
    }

    private fun validJson() = """
        {
          "name": "price-hunter",
          "description": "Finds the cheapest price on the open shopping page.",
          "systemPrompt": "Read the prices on screen, compare them, and report the cheapest one.",
          "allowedTools": ["readScreen", "extract", "scroll"],
          "maxSteps": 8,
          "triggers": ["cari harga", "bandingkan harga"]
        }
    """.trimIndent()

    private fun ctx(userText: String) = TaskContext(
        taskId = "t1",
        userText = userText,
        foregroundApp = "com.example.shop",
        recentNotifications = emptyList(),
        time = "Mon 2026-11-30 10:00",
        recentTasks = emptyList(),
    )

    /** AgentTools fake: the loop tests never touch ai/reader/executor (all injected). */
    private class FakeTools : AgentTools {
        override val ai: AIRouter get() = error("AIRouter not used in loop tests")
        override val reader: ScreenReader? = null
        override val executor: ActionExecutor? = null
        override fun status(message: String) {}
        override suspend fun confirmSend(sender: String, draft: String): Boolean = false
    }

    private fun def(maxSteps: Int = 3) = AgentDefinition(
        name = "price-hunter",
        description = "Finds the cheapest price.",
        systemPrompt = "Read prices and report the cheapest.",
        allowedTools = listOf("readScreen", "extract", "scroll"),
        maxSteps = maxSteps,
        triggers = listOf("cari harga", "bandingkan harga"),
    )

    // --- Definition parsing -------------------------------------------------

    @Test
    fun parseValidDefinition() {
        val def = AgentDefinition.parseDefinitionJson(validJson())
        assertNotNull(def)
        def!!
        assertEquals("price-hunter", def.name)
        assertEquals("Finds the cheapest price on the open shopping page.", def.description)
        assertEquals(listOf("readScreen", "extract", "scroll"), def.allowedTools)
        assertEquals(8, def.maxSteps)
        assertEquals(listOf("cari harga", "bandingkan harga"), def.triggers)
        assertTrue(def.validate().isEmpty())
    }

    @Test
    fun parseDefinitionRejectsGarbage() {
        assertNull(AgentDefinition.parseDefinitionJson("not json at all"))
        assertNull(AgentDefinition.parseDefinitionJson("{\"name\": \"x\"}"))
        assertNull(
            AgentDefinition.parseDefinitionJson(
                """{"name": "x", "description": "d", "systemPrompt": ""}""",
            ),
        )
    }

    @Test
    fun unknownToolRejected() {
        val def = def().copy(allowedTools = listOf("readScreen", "flyToMoon"))
        val problems = def.validate()
        assertTrue(problems.any { "flyToMoon" in it })
        assertTrue(AgentDefinitionStore.register(def).isNotEmpty())
        assertNull(AgentDefinitionStore.byName("price-hunter"))
    }

    @Test
    fun badNameRejected() {
        val def = def().copy(name = "Price Hunter")
        assertTrue(def.validate().any { "name" in it })
        assertTrue(AgentDefinitionStore.register(def).isNotEmpty())
    }

    @Test
    fun maxStepsClamped() {
        assertEquals(15, def(maxSteps = 99).effectiveMaxSteps())
        assertEquals(1, def(maxSteps = 0).effectiveMaxSteps())
        assertTrue(def(maxSteps = 99).validate().any { "maxSteps" in it })
        assertTrue(def(maxSteps = 0).validate().any { "maxSteps" in it })
        assertTrue(AgentDefinitionStore.register(def(maxSteps = 99)).isNotEmpty())
        assertNull(AgentDefinitionStore.byName("price-hunter"))
    }

    // --- Store ---------------------------------------------------------------

    @Test
    fun storeRoundTrip() {
        assertTrue(AgentDefinitionStore.register(def()).isEmpty())
        val loaded = AgentDefinitionStore.byName("price-hunter")
        assertNotNull(loaded)
        assertEquals(def(), loaded)
        assertEquals("PRICE-HUNTER", AgentDefinitionStore.byName("PRICE-HUNTER")?.name?.uppercase())
        assertTrue(AgentDefinitionStore.all().any { it.name == "price-hunter" })
        assertTrue(AgentDefinitionStore.remove("price-hunter"))
        assertNull(AgentDefinitionStore.byName("price-hunter"))
    }

    @Test
    fun storeMatchByTrigger() {
        AgentDefinitionStore.register(def())
        assertEquals("price-hunter", AgentDefinitionStore.match("tolong bandingkan harga sepatu di shopee")?.name)
        assertEquals("price-hunter", AgentDefinitionStore.match("pakai agen price-hunter")?.name)
        assertNull(AgentDefinitionStore.match("buka youtube"))
        assertNull(AgentDefinitionStore.match("harga saham hari ini"))
    }

    @Test
    fun storeExportImport() {
        AgentDefinitionStore.register(def())
        AgentDefinitionStore.register(def().copy(name = "deal-watcher", triggers = listOf("pantau diskon")))
        val exported = AgentDefinitionStore.exportAllJson()
        AgentDefinitionStore.clear()
        assertNull(AgentDefinitionStore.byName("price-hunter"))
        assertEquals(2, AgentDefinitionStore.importJson(exported))
        assertNotNull(AgentDefinitionStore.byName("price-hunter"))
        assertNotNull(AgentDefinitionStore.byName("deal-watcher"))
        assertEquals(0, AgentDefinitionStore.importJson("not json"))
    }

    // --- Prompts ---------------------------------------------------------------

    @Test
    fun definitionPromptContent() {
        val prompt = PromptBuilder.definitionPrompt("buatkan agen pencari harga termurah")
        assertTrue(prompt.contains("ONE line of JSON"))
        assertTrue(prompt.contains("\"name\""))
        assertTrue(prompt.contains("systemPrompt"))
        assertTrue(prompt.contains("allowedTools"))
        assertTrue(prompt.contains("launchApp"))
        assertTrue(prompt.contains("extract"))
        assertTrue(prompt.contains("buatkan agen pencari harga termurah"))
    }

    @Test
    fun dynamicStepPromptContent() {
        val prompt = PromptBuilder.dynamicStepPrompt(def(), "cari harga sepatu", "App — Rp10.000", "", 2, 5)
        assertTrue(prompt.contains("Read prices and report the cheapest."))
        assertTrue(prompt.contains("readScreen"))
        assertTrue(prompt.contains("Step 2 of 5"))
        assertTrue(prompt.contains("cari harga sepatu"))
        // "code" is deliberately NOT offered to dynamic agents.
        assertFalse(prompt.contains("code(task)"))
    }

    // --- Action parser -----------------------------------------------------------

    @Test
    fun parseActionValidAndGarbage() {
        val agent = DynamicAgent("t1", FakeTools())
        val done = agent.parseAction("""{"done": true, "summary": "Harga termurah Rp10.000."}""")
        assertNotNull(done)
        assertTrue(done!!.done)
        assertEquals("Harga termurah Rp10.000.", done.summary)
        val step = agent.parseAction(
            """{"done": false, "tool": "extract", "args": {"package": "com.x", "pattern": "Rp[0-9.,]+"}, "note": "cari harga"}""",
        )
        assertNotNull(step)
        assertFalse(step!!.done)
        assertEquals("extract", step.tool)
        assertEquals("Rp[0-9.,]+", step.args["pattern"])
        assertNull(agent.parseAction("this is not json"))
        assertNull(agent.parseAction(""))
    }

    // --- Loop (fakes, runBlocking) ------------------------------------------------

    private fun readScreenStep() =
        """{"done": false, "tool": "readScreen", "args": {"package": "com.example.shop"}, "note": "observe"}"""

    @Test
    fun loopStopsWhenDone() = runBlocking {
        val agent = DynamicAgent("t1", FakeTools())
        var generateCalls = 0
        var toolCalls = 0
        val result = agent.runLoop(
            def = def(),
            ctx = ctx("cari harga sepatu"),
            observe = { "App com.example.shop — Sepatu Rp10.000, Rp15.000" },
            generate = {
                generateCalls++
                """{"done": true, "summary": "Harga termurah Rp10.000."}"""
            },
            executeTool = { _, _, _ ->
                toolCalls++
                ToolResult(true, "ok")
            },
        )
        assertTrue(result.success)
        assertEquals("Harga termurah Rp10.000.", result.message)
        assertEquals(1, generateCalls)
        assertEquals(0, toolCalls)
    }

    @Test
    fun loopStopsAtMaxSteps() = runBlocking {
        val agent = DynamicAgent("t1", FakeTools())
        var generateCalls = 0
        val result = agent.runLoop(
            def = def(maxSteps = 3),
            ctx = ctx("cari harga sepatu"),
            observe = { "App com.example.shop — Sepatu Rp10.000" },
            generate = {
                generateCalls++
                readScreenStep()
            },
            executeTool = { _, _, _ -> ToolResult(true, "read ok") },
        )
        assertFalse(result.success)
        assertTrue("cap message expected, got: ${result.message}", "3-step cap" in result.message)
        assertEquals(3, generateCalls)
    }

    @Test
    fun loopStopsAfterThreeFailures() = runBlocking {
        val agent = DynamicAgent("t1", FakeTools())
        var generateCalls = 0
        val result = agent.runLoop(
            def = def(),
            ctx = ctx("cari harga sepatu"),
            observe = { "App com.example.shop — Sepatu Rp10.000" },
            generate = {
                generateCalls++
                readScreenStep()
            },
            executeTool = { _, _, _ -> ToolResult(false, "boom") },
        )
        assertFalse(result.success)
        assertTrue("3-strike message expected, got: ${result.message}", "3 failed steps" in result.message)
        assertEquals(3, generateCalls)
    }

    @Test
    fun loopRejectsToolOutsideAllowedList() = runBlocking {
        val agent = DynamicAgent("t1", FakeTools())
        var toolCalls = 0
        val result = agent.runLoop(
            def = def(),
            ctx = ctx("cari harga sepatu"),
            observe = { "App com.example.shop — Sepatu Rp10.000" },
            generate = {
                """{"done": false, "tool": "tapText", "args": {"package": "com.example.shop", "text": "Beli"}, "note": "tap"}"""
            },
            executeTool = { _, _, _ ->
                toolCalls++
                ToolResult(true, "ok")
            },
        )
        assertFalse(result.success)
        assertTrue("allowed-list message expected, got: ${result.message}", "outside its allowed list" in result.message)
        assertEquals(0, toolCalls)
    }
}
