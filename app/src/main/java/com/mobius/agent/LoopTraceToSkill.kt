package com.mobius.agent

import com.mobius.core.Skill
import com.mobius.core.SkillParam
import com.mobius.core.SkillStep

/**
 * One executed Layer-1 tool call from a planning-loop run, with its outcome.
 *
 * The PlanningAgent records every tool it actually executes (success AND
 * failure) into [PlanningAgent.loopTrace]; this is the raw material the
 * converter below turns into a Skill. Steps that only failed, observations
 * (readScreen) and the "code" seam never become skill steps — see
 * [LoopTraceToSkill.traceToSkill].
 */
data class LoopTraceStep(
    val tool: String,
    val args: Map<String, String>,
    val success: Boolean,
)

/**
 * v9.2.4 (Fitur 1) — ubah jejak loop planning yang BERHASIL menjadi definisi
 * Skill, supaya MOBIUS bertambah pintar setiap dipakai.
 *
 * Alur: PlanningAgent menangkap jejak eksekusi tool-nya ([PlanningAgent.loopTrace]).
 * Kalau loop selesai sukses, Orchestrator menawarkan jejak itu ke Tuan; kalau
 * Tuan menyetujui, jejak ini diubah jadi Skill dan disimpan lewat
 * [com.mobius.core.SkillRegistry.saveCustomSkill]. Skill yang dihasilkan
 * adalah DATA biasa (format JSON yang sama dengan skill buatan pengguna) —
 * tidak ada kode baru yang dijalankan, dan [com.mobius.core.SkillRunner]
 * yang mengeksekusinya sama persis seperti skill lain.
 *
 * Aturan konversi (fail-closed, tidak pernah mengarang):
 *  - Hanya langkah tool yang SUKSES dan bisa dijalankan sebagai langkah
 *    skill yang masuk. Langkah gagal dibuang (jejak yang semuanya gagal
 *    -> null, tidak ada skill). "readScreen" (observasi murni) dan "code"
 *    (bukan tool skill) dibuang.
 *  - Argumen "package" yang dicatat adalah paket EFEKTIF saat eksekusi
 *    (PlanningAgent menyuntikkan paket foreground bila LLM tidak
 *    menyebutkannya) — jadi langkah skill bisa diputar ulang apa adanya.
 *  - Nilai yang diketik (`type`) dan muncul verbatim di perintah asli
 *    dijadikan PARAMETER (default = nilai asli), supaya skill bisa dipakai
 *    ulang untuk perintah sejenis dengan nilai berbeda. Label UI
 *    (tapText/findText/dll.) TIDAK dijadikan parameter — itu elemen
 *    antarmuka yang tetap, bukan isi dari Tuan.
 *  - Trigger = frasa perintah asli (dinormalisasi) + kata-kata isi
 *    perintah. Deskripsi memuat perintah asli verbatim, jadi kata pemicu
 *    selalu ada di deskripsi.
 *  - Langkah yang mengirim sesuatu (submit, atau tapText pada tombol
 *    Kirim/Send) ditandai risk="irreversible" — saat skill diputar ulang,
 *    ActionGate tetap meminta persetujuan Tuan sebelum langkah itu jalan.
 *
 * Pure Kotlin (tanpa Android): bisa dites di JVM. Daftar tool di sini
 * HARUS tetap sinkron dengan [com.mobius.core.SkillRunner.KNOWN_TOOLS]
 * (converter sengaja tidak mengimpor SkillRunner — kelas itu memakai
 * Android dan tidak bisa dimuat di unit test JVM).
 */
object LoopTraceToSkill {

    /**
     * Tool loop yang bisa menjadi langkah skill. Sama dengan
     * PlanningAgent.KNOWN_TOOLS minus "readScreen" (observasi murni, tidak
     * mengubah apa-apa) — "code" memang tidak ada di KNOWN_TOOLS loop.
     */
    val CONVERTIBLE_TOOLS: Set<String> = setOf(
        "launchApp", "tapText", "type", "submit", "findText", "extract",
        "scroll", "swipe", "back", "home", "wait", "waitForText",
    )

    /** Label tombol kirim (salinan PlanningAgent.SEND_LABELS — jaga tetap sinkron). */
    private val SEND_LABELS = setOf("send", "kirim", "enviar", "envoyer", "senden", "invia")

    /** Kata generik yang tidak boleh menjadi trigger sendirian (lihat SkillRegistry). */
    private val STOPWORDS = setOf(
        "buka", "tolong", "cari", "yang", "di", "ke", "dan", "ini", "itu", "aku",
        "saya", "kamu", "untuk", "dengan", "dari", "atau", "juga", "sudah",
        "belum", "mau", "bisa", "lagi", "saja", "dong", "ya", "nggak", "gak",
        "please", "the", "and", "for", "with", "from", "open", "send", "reply",
        "show", "find", "get", "please",
    )

    private const val MAX_ID_LENGTH = 48
    private const val MAX_NAME_LENGTH = 60

    /**
     * Ubah jejak loop menjadi Skill, atau null bila tidak ada skill yang
     * bisa dibuat (jejak kosong, semua langkah gagal, atau tidak ada satu
     * pun langkah yang bisa dikonversi). [existingIds] adalah id skill yang
     * sudah ada — id hasil konversi dibuat unik terhadapnya (akhiran _2,
     * _3, ...) supaya skill hasil loop tidak pernah membayangi skill lain.
     */
    fun traceToSkill(
        trace: List<LoopTraceStep>,
        userText: String,
        existingIds: Set<String> = emptySet(),
    ): Skill? {
        if (userText.isBlank()) return null
        val usable = trace.filter { it.success && it.tool in CONVERTIBLE_TOOLS }
        if (usable.isEmpty()) return null

        val params = mutableListOf<SkillParam>()
        val paramNames = mutableSetOf<String>()
        val steps = usable.mapIndexed { index, step ->
            toSkillStep(step, index, usable, userText, params, paramNames)
        }
        val id = uniqueId(slugifyId(userText), existingIds)
        val normalized = normalizeText(userText)
        val triggers = buildTriggers(normalized)
        val description = "Dibuat otomatis dari perintah: \"$userText\". " +
            "Langkah: ${steps.joinToString(", ") { it.tool }}."
        return Skill(
            id = id,
            name = displayName(userText),
            description = description,
            triggers = triggers,
            params = params,
            steps = steps,
            maxSteps = (steps.size + 2).coerceIn(5, 20),
            timeoutMs = 60_000,
            summarize = false,
            version = 1,
        )
    }

    /** Satu langkah jejak -> satu langkah skill (argumen sudah disubstitusi param bila ada). */
    private fun toSkillStep(
        step: LoopTraceStep,
        index: Int,
        usable: List<LoopTraceStep>,
        userText: String,
        params: MutableList<SkillParam>,
        paramNames: MutableSet<String>,
    ): SkillStep {
        val args = step.args.toMutableMap()
        if (step.tool == "type") {
            val typed = args["text"].orEmpty()
            if (typed.isNotBlank() && valueFromCommand(typed, userText)) {
                val baseName = if (SEARCH_WORDS.any { it in userText.lowercase() }) "query" else "text"
                var name = baseName
                var n = 2
                while (name in paramNames) {
                    name = "$baseName$n"
                    n++
                }
                paramNames += name
                params += SkillParam(name, required = false, default = typed)
                args["text"] = "\$$name"
            }
        }
        // extract menghasilkan data — simpan supaya hasil skill bisa dipakai
        // (langkah berikutnya / ringkasan). Penamaan berurut bila ada >1.
        val storeAs = if (step.tool == "extract") {
            val extractIndex = usable.subList(0, index + 1).count { it.tool == "extract" }
            if (extractIndex <= 1) "hasil" else "hasil$extractIndex"
        } else {
            null
        }
        val risk = when {
            step.tool == "submit" -> "irreversible"
            step.tool == "tapText" &&
                step.args["text"]?.trim()?.lowercase() in SEND_LABELS -> "irreversible"
            else -> null
        }
        return SkillStep(
            tool = step.tool,
            args = args,
            storeAs = storeAs,
            whenExpr = null,
            onFail = "fail",
            maxRetries = 0,
            risk = risk,
        )
    }

    /** True bila nilai yang diketik muncul di perintah (verbatim atau satu kata >= 3 huruf). */
    private fun valueFromCommand(value: String, userText: String): Boolean {
        val command = userText.lowercase()
        val v = value.lowercase().trim()
        if (v.isEmpty()) return false
        if (v in command) return true
        return v.split(Regex("\\s+")).any { it.length >= 3 && it in command }
    }

    /** Frasa perintah asli + kata-kata isi (panjang > 2, bukan stopword), maks. 6 kata. */
    private fun buildTriggers(normalized: String): List<String> {
        val out = mutableListOf(normalized)
        val words = normalized.split(" ")
            .filter { it.length > 2 && it !in STOPWORDS }
            .distinct()
            .take(6)
        out += words
        return out
    }

    /** Huruf kecil, non-alfanumerik -> spasi, spasi berlebih diringkas. */
    private fun normalizeText(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Id lowercase_snake dari perintah; awalan "skill_" bila tidak diawali huruf. */
    private fun slugifyId(userText: String): String {
        var slug = normalizeText(userText).replace(" ", "_").trim('_').take(MAX_ID_LENGTH).trimEnd('_')
        if (slug.isEmpty() || !slug.first().isLetter()) slug = "skill_$slug".trimEnd('_')
        if (slug.isEmpty()) slug = "skill_dari_loop"
        return slug
    }

    /** Id unik terhadap [existingIds] (akhiran _2, _3, ... bila bentrok). */
    private fun uniqueId(base: String, existingIds: Set<String>): String {
        if (base !in existingIds) return base
        var n = 2
        while ("${base}_$n" in existingIds) n++
        return "${base}_$n"
    }

    /** Nama tampil: perintah asli, huruf pertama kapital, maks. 60 karakter. */
    private fun displayName(userText: String): String {
        val t = userText.trim().take(MAX_NAME_LENGTH)
        if (t.isEmpty()) return "Skill dari loop"
        return t.replaceFirstChar { it.uppercaseChar() }
    }

    private val SEARCH_WORDS = setOf("cari", "search", "telusuri", "find")
}
