package com.mobius.agent

import com.mobius.core.KnownApps

/**
 * v8.6 — EARLY-STOP / DONE-GATE (pure Kotlin, no Android, unit-tested in GoalCheckerTest).
 *
 * Bug 26 Nov 2026 (v8.5): "buka WhatsApp" — WA sudah terbuka, tapi bubble
 * tetap "Planning step 2/15..." dan loop terus muter. Penyebab: loop
 * PlanningAgent hanya berhenti bila LLM mengembalikan done == true (atau
 * cap 15 langkah / timeout 5 menit / 3 kegagalan / guard v8.1). Tidak ada
 * pengecekan independen "tujuan sudah tercapai?" setelah sebuah tool
 * berhasil, jadi setelah launchApp sukses loop tetap bertanya ke LLM —
 * dan tiap step = 1 panggilan AI (mahal; kuota Gemini habis -> OpenRouter).
 *
 * Gate ini menjawab pertanyaan itu TANPA LLM, hanya untuk bukti yang KUAT:
 * tugasnya memang HANYA membuka satu aplikasi (pure open-app request),
 * dan aplikasi itu sudah terverifikasi menjadi foreground. Bila ragu —
 * tugas multi-langkah, aplikasi lain, verifikasi gagal — kembalikan false
 * dan loop berjalan seperti biasa. Fail-closed by design.
 */
object GoalChecker {

    /** Kata kerja "buka aplikasi", terpanjang dulu supaya "buka aplikasi" menang atas "buka". */
    private val OPEN_VERBS = setOf(
        "buka aplikasi",
        "buka app",
        "masuk ke",
        "bukakan",
        "bukain",
        "buka",
        "open",
        "launch",
        "jalankan",
        "tampilkan",
    )

    /** Kata pembuka yang boleh mendahului kata kerja ("tolong buka WA"). */
    private val LEADING_FILLERS = setOf("tolong", "please", "coba", "mohon", "ayo")

    /** Kata pengisi yang boleh tersisa setelah nama aplikasi ("buka WA dong"). */
    private val TRAILING_FILLERS = setOf(
        "dong", "ya", "please", "aja", "saja", "deh", "nih", "dulu",
        "sekarang", "lagi", "kembali", "tolong",
    )

    /** Alias yang sama seperti KnownApps (private di sana, diduplikasi di sini). */
    private val ALIASES = mapOf(
        "wa" to "whatsapp",
        "yt" to "youtube",
        "ig" to "instagram",
    )

    /**
     * Package target bila [userText] adalah permintaan MURNI membuka satu
     * aplikasi ("buka WhatsApp", "tolong buka wa dong") — atau null bila
     * bukan (multi-langkah, bukan perintah buka, aplikasi tak dikenal).
     * Null = jangan early-stop, loop biasa.
     */
    fun pureOpenAppTarget(userText: String): String? {
        val words = normalize(userText).split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        var i = 0
        while (i < words.size && words[i] in LEADING_FILLERS) i++
        // Kata kerja: coba frasa 2 kata dulu ("buka aplikasi", "masuk ke"), lalu 1 kata.
        val verbLen = when {
            i + 1 < words.size && "${words[i]} ${words[i + 1]}" in OPEN_VERBS -> 2
            i < words.size && words[i] in OPEN_VERBS -> 1
            else -> return null
        }
        i += verbLen
        if (i >= words.size) return null
        // Nama aplikasi: coba nama 2 kata dulu ("google calendar"), lalu 1 kata / alias.
        val rest = words.subList(i, words.size)
        val (pkg, consumed) = matchApp(rest) ?: return null
        // Sisa kata setelah nama aplikasi hanya boleh kata pengisi.
        val leftover = rest.subList(consumed, rest.size)
        if (leftover.any { it !in TRAILING_FILLERS }) return null
        return pkg
    }

    /**
     * True hanya bila SEMUA bukti kuat terpenuhi — dipakai setelah sebuah
     * tool step BERHASIL, tanpa bertanya ke LLM:
     *  1. tugasnya murni membuka satu aplikasi ([pureOpenAppTarget] != null),
     *  2. step yang baru sukses adalah launchApp untuk paket target itu
     *     (launchApp sendiri sudah memverifikasi paket jadi foreground
     *     dalam 3 detik, fail-closed — v7.8),
     *  3. paket target MASIH foreground sekarang, bila foreground bisa
     *     dibaca ([foregroundPackage] != null). Bila foreground tidak bisa
     *     dibaca (null), verifikasi launchApp sendiri yang dipakai.
     */
    fun isOpenAppGoalAchieved(
        userText: String,
        toolName: String,
        args: Map<String, String>,
        stepSucceeded: Boolean,
        foregroundPackage: String?,
    ): Boolean {
        if (!stepSucceeded || toolName != "launchApp") return false
        val target = pureOpenAppTarget(userText) ?: return false
        val launched = args["package"]?.takeIf { it.isNotBlank() } ?: return false
        if (launched != target) return false
        if (foregroundPackage != null && foregroundPackage != target) return false
        return true
    }

    /** Cocokkan awal [words] dengan nama aplikasi yang dikenal; null bila tidak ada yang cocok. */
    private fun matchApp(words: List<String>): Pair<String, Int>? {
        // Nama 2 kata dulu ("google calendar" harus menang atas "calendar").
        if (words.size >= 2) {
            val two = "${words[0]} ${words[1]}"
            KnownApps.PACKAGES[two]?.let { return it to 2 }
        }
        val one = words[0]
        KnownApps.PACKAGES[one]?.let { return it to 1 }
        ALIASES[one]?.let { alias -> KnownApps.PACKAGES[alias]?.let { return it to 1 } }
        return null
    }

    /** Huruf kecil, tanda baca jadi spasi, spasi ganda diratakan. */
    private fun normalize(text: String): String =
        text.lowercase()
            .map { c -> if (c.isLetterOrDigit() || c == ' ') c else ' ' }
            .joinToString("")
            .split(" ").filter { it.isNotEmpty() }.joinToString(" ")
}
