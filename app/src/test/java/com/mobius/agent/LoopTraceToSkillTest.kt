package com.mobius.agent

import com.mobius.core.SkillValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v9.2.4 (Fitur 1) — LoopTraceToSkill: jejak loop planning
 * yang berhasil diubah jadi definisi Skill.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.agent.LoopTraceToSkillTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * What these tests can and cannot prove: they prove the converter only
 * converts successful, convertible steps; parameterizes typed text that
 * came from the command; produces ids/triggers/descriptions the router
 * can match; and produces skills SkillValidator accepts (i.e. actually
 * saveable via SkillRegistry.saveCustomSkill). Whether Tuan approves the
 * save dialog, and whether the replayed skill works on the live screen,
 * still needs a test on his phone.
 */
class LoopTraceToSkillTest {

    private fun step(tool: String, success: Boolean, vararg args: Pair<String, String>) =
        LoopTraceStep(tool, mapOf(*args), success)

    private val youtubePkg = "package" to "com.google.android.youtube"

    @Test
    fun `simple trace becomes a skill`() {
        val trace = listOf(
            step("launchApp", true, youtubePkg),
            step("tapText", true, youtubePkg, "text" to "Videos"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "buka youtube channel ardhianzy")
        assertNotNull(skill)
        skill!!
        assertEquals("buka_youtube_channel_ardhianzy", skill.id)
        assertEquals(2, skill.steps.size)
        assertEquals("launchApp", skill.steps[0].tool)
        assertEquals("com.google.android.youtube", skill.steps[0].args["package"])
        assertEquals("tapText", skill.steps[1].tool)
        assertEquals("Videos", skill.steps[1].args["text"])
        assertTrue(skill.triggers.contains("buka youtube channel ardhianzy"))
        assertTrue(skill.params.isEmpty())
    }

    @Test
    fun `typed text from the command becomes a parameter`() {
        val trace = listOf(
            step("launchApp", true, youtubePkg),
            step("type", true, youtubePkg, "text" to "kucing"),
            step("submit", true, youtubePkg),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "cari kucing di youtube")
        assertNotNull(skill)
        skill!!
        assertEquals(1, skill.params.size)
        assertEquals("query", skill.params[0].name)
        assertEquals("kucing", skill.params[0].default)
        assertFalse(skill.params[0].required)
        assertEquals("\$query", skill.steps[1].args["text"])
        // Langkah lain tetap literal.
        assertEquals("com.google.android.youtube", skill.steps[0].args["package"])
    }

    @Test
    fun `empty trace produces no skill`() {
        assertNull(LoopTraceToSkill.traceToSkill(emptyList(), "buka youtube"))
    }

    @Test
    fun `all-failed trace produces no skill`() {
        val trace = listOf(
            step("launchApp", false, youtubePkg),
            step("tapText", false, youtubePkg, "text" to "Videos"),
        )
        assertNull(LoopTraceToSkill.traceToSkill(trace, "buka youtube"))
    }

    @Test
    fun `description contains the original command`() {
        val trace = listOf(step("launchApp", true, youtubePkg))
        val skill = LoopTraceToSkill.traceToSkill(trace, "buka youtube channel ardhianzy")
        assertNotNull(skill)
        assertTrue(skill!!.description.contains("buka youtube channel ardhianzy"))
        // Kata pemicu dari perintah ada di deskripsi DAN di triggers.
        assertTrue(skill.triggers.any { "ardhianzy" in it })
        assertTrue(skill.triggers.any { "youtube" in it })
    }

    @Test
    fun `mixed trace keeps only successful steps in order`() {
        val trace = listOf(
            step("tapText", false, youtubePkg, "text" to "Home"),
            step("launchApp", true, youtubePkg),
            step("tapText", true, youtubePkg, "text" to "Videos"),
            step("scroll", false, youtubePkg),
            step("wait", true, "ms" to "1000"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "buka youtube")
        assertNotNull(skill)
        skill!!
        assertEquals(listOf("launchApp", "tapText", "wait"), skill.steps.map { it.tool })
    }

    @Test
    fun `readScreen and code steps are dropped`() {
        val trace = listOf(
            step("readScreen", true, youtubePkg),
            step("launchApp", true, youtubePkg),
            step("code", true, "task" to "hitung sesuatu"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "buka youtube")
        assertNotNull(skill)
        skill!!
        assertEquals(listOf("launchApp"), skill.steps.map { it.tool })
    }

    @Test
    fun `id collision gets a numeric suffix`() {
        val trace = listOf(step("launchApp", true, youtubePkg))
        val first = LoopTraceToSkill.traceToSkill(trace, "buka youtube", setOf("buka_youtube"))
        assertEquals("buka_youtube_2", first!!.id)
        val second = LoopTraceToSkill.traceToSkill(
            trace, "buka youtube", setOf("buka_youtube", "buka_youtube_2"),
        )
        assertEquals("buka_youtube_3", second!!.id)
    }

    @Test
    fun `generated skill passes SkillValidator round-trip`() {
        val trace = listOf(
            step("launchApp", true, youtubePkg),
            step("tapText", true, youtubePkg, "text" to "Videos"),
            step("type", true, youtubePkg, "text" to "Ardhianzy"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "buka youtube channel ardhianzy")!!
        val jsonText = SkillValidator.skillToJson(skill).toString()
        val validation = SkillValidator.validateJsonText(jsonText)
        assertTrue(validation.errors.joinToString("; "), validation.valid)
        assertNotNull(validation.skill)
    }

    @Test
    fun `send steps are marked irreversible`() {
        val trace = listOf(
            step("submit", true, "package" to "com.whatsapp"),
            step("tapText", true, "package" to "com.whatsapp", "text" to "Kirim"),
            step("tapText", true, youtubePkg, "text" to "Videos"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "balas wa")!!
        assertEquals("irreversible", skill.steps[0].risk)
        assertEquals("irreversible", skill.steps[1].risk)
        assertNull(skill.steps[2].risk)
    }

    @Test
    fun `blank command produces no skill`() {
        val trace = listOf(step("launchApp", true, youtubePkg))
        assertNull(LoopTraceToSkill.traceToSkill(trace, "   "))
    }

    @Test
    fun `extract step keeps its result`() {
        val trace = listOf(
            step("launchApp", true, youtubePkg),
            step("extract", true, youtubePkg, "pattern" to "Rp[0-9.,]+", "max" to "5"),
        )
        val skill = LoopTraceToSkill.traceToSkill(trace, "cari harga di youtube")!!
        assertEquals("hasil", skill.steps[1].storeAs)
    }
}
