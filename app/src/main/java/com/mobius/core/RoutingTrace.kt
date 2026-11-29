package com.mobius.core

import android.util.Log

/**
 * Workstream 4 (repair round, 26 Nov 2026) — routing trace untuk perintah
 * "buka ...".
 *
 * Keluhan Tuan no. 2: "buka YouTube" malah ke laptop. Hotfix-4 (v8.1) sudah
 * menangani perintah itu di jalur lokal — TAPI tanpa jejak yang bisa
 * dibuktikan. Trace ini yang dipakai untuk membuktikan, dari Logcat, apakah
 * APK dari SHA e5671560 benar menangani "buka YouTube" secara lokal:
 *
 *   adb logcat -s MobiusRouting
 *
 * Setiap perintah buka mencatat DUA baris:
 *   1. [logOpenCommand] — hasil parseLocalLaunch (LOCAL / AMBIGUOUS /
 *      NOT_LOCAL + nama yang diparse), skill yang cocok + skornya
 *      (SkillRegistry.match), package hasil resolusi.
 *   2. [logOpenDispatch] — agent yang dipilih (LocalLaunch / Skill:<id> /
 *      PlanningLoop / ChatAgent / ...), package yang dibuka, dan apakah
 *      laptop bridge dipanggil (true hanya bila skill laptop_browser_open
 *      yang jalan).
 *
 * Privasi: yang dicatat HANYA nama aplikasi yang diparse + package +
 * nama skill/agent — TIDAK PERNAH teks perintah mentah pengguna.
 */
object RoutingTrace {

    /** Tag Logcat untuk semua baris trace routing perintah buka. */
    const val TAG = "MobiusRouting"

    /** Skill laptop bridge — satu-satunya jalur yang boleh memanggil bridge. */
    const val LAPTOP_BRIDGE_SKILL_ID = "laptop_browser_open"

    /** Apakah teks ini perintah buka (dipakai untuk memutuskan apa yang di-trace). */
    fun isOpenCommand(text: String): Boolean {
        var t = text.trim().lowercase()
        // v8.3 — kata pengisi di awal ("coba"/"tolong"/"bantu") dihapus dulu,
        // supaya "coba buka ..." juga tercatat di trace (sama seperti parseLocalLaunch).
        var stripped: Boolean
        do {
            stripped = false
            for (filler in listOf("coba", "tolong", "bantu")) {
                if (t.startsWith("$filler ")) {
                    t = t.removePrefix("$filler ").trim()
                    stripped = true
                }
            }
        } while (stripped)
        return t.startsWith("buka") || t.startsWith("bukakan") || t.startsWith("bukain") ||
            t.startsWith("tolong buka") || t.startsWith("tolong bukakan") ||
            t.startsWith("tolong bukain") || t.startsWith("open ")
    }

    /**
     * Baris 1 — hasil parse + skill match, dicatat SEBELUM dispatch.
     * [parseResult]: "LOCAL:<package>", "AMBIGUOUS:<label1>|<label2>" atau "NOT_LOCAL".
     * [skillId]/[skillScore]: hasil SkillRegistry.match (null bila tidak ada yang cocok).
     */
    fun logOpenCommand(
        taskId: String,
        parseResult: String,
        parsedName: String?,
        skillId: String?,
        skillScore: Int?,
        packageName: String?,
    ) {
        Log.d(
            TAG,
            "task=$taskId open parse=$parseResult name=${parsedName ?: "-"} " +
                "skill=${skillId ?: "-"} score=${skillScore ?: "-"} package=${packageName ?: "-"}",
        )
    }

    /**
     * Baris 2 — hasil dispatch, dicatat di finish(). [agent]: nama agent yang
     * dipilih ("LocalLaunch", "Skill:<id>", "PlanningLoop", ...).
     * [bridgeCalled]: true hanya bila skill laptop bridge yang jalan.
     */
    fun logOpenDispatch(
        taskId: String,
        agent: String,
        packageName: String?,
        bridgeCalled: Boolean,
    ) {
        Log.d(
            TAG,
            "task=$taskId open dispatch agent=$agent package=${packageName ?: "-"} " +
                "laptopBridgeCalled=$bridgeCalled",
        )
    }
}
