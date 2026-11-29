package com.mobius.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit test untuk v8.7 alarm UI — skill alarm_set.json.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.core.AlarmSkillJsonTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji: file skill yang dibundel ke APK benar-benar memakai primitif
 * UI (setAlarmUi), bukan intent (setAlarm) yang diblokir MIUI, dan tidak
 * pernah retry (alarm ganda). Ini penjaga regresi: kalau seseorang
 * mengembalikan tool-nya ke setAlarm, tes ini yang menangkapnya sebelum
 * APK dikirim. Alur UI-nya sendiri butuh aplikasi Jam sungguhan di HP.
 */
class AlarmSkillJsonTest {

    private fun skillFile(): File {
        val candidates = listOf(
            File("src/main/assets/skills/alarm_set.json"),
            File("app/src/main/assets/skills/alarm_set.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "alarm_set.json tidak ditemukan — jalankan tes dari module dir " +
                    "(./gradlew testDebugUnitTest). Dicari: ${candidates.joinToString()}",
            )
    }

    private fun loadSkill(): Skill {
        val skill = parseSkill(JSONObject(skillFile().readText()))
        assertNotNull("alarm_set.json harus bisa di-parse", skill)
        return skill!!
    }

    @Test
    fun `alarm skill uses the UI primitive, not the intent`() {
        val skill = loadSkill()
        assertEquals("alarm_set", skill.id)
        assertEquals(1, skill.steps.size)
        assertEquals(
            "skill alarm harus memakai setAlarmUi (UI Jam), bukan setAlarm (intent, diblokir MIUI)",
            "setAlarmUi",
            skill.steps[0].tool,
        )
        assertEquals("com.android.deskclock", skill.steps[0].args["package"])
    }

    @Test
    fun `alarm skill never retries (no duplicate alarms)`() {
        val skill = loadSkill()
        assertEquals(0, skill.steps[0].maxRetries)
    }

    @Test
    fun `alarm skill keeps its triggers and params`() {
        val skill = loadSkill()
        assertTrue("pasang alarm" in skill.triggers)
        assertTrue("set alarm" in skill.triggers)
        assertTrue(skill.params.any { it.name == "hour" && it.required })
        assertTrue(skill.params.any { it.name == "minute" })
    }

    @Test
    fun `setAlarmUi is a mutating tool for the done-gate`() {
        assertTrue(
            "setAlarmUi harus masuk MUTATING_TOOLS supaya done-gate menuntut VERIFIED",
            "setAlarmUi" in Verification.MUTATING_TOOLS,
        )
    }
}
