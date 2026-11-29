package com.mobius.core

import android.content.Context
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v8.3 ITEM 4 — PENANGKAP CRASH.
 *
 * Konteks (26 Nov 2026): aplikasi mati total setelah satu perintah
 * aksesibilitas (bubble ikut hilang = seluruh proses mati). Penyebab belum
 * terbukti: crash kode vs MIUI/low-memory killer. Sebelum item ini TIDAK ADA
 * Thread.setDefaultUncaughtExceptionHandler dan TIDAK ADA
 * CoroutineExceptionHandler di seluruh aplikasi (grep nol hasil), jadi crash
 * yang membunuh proses tidak meninggalkan jejak apa pun di perangkat.
 *
 * Objek ini satu-satunya tempat yang menulis jejak crash: file app-private
 * `filesDir/crash-last.txt`. Isinya SELALU crash terbaru saja (timpa, bukan
 * append) supaya file tidak tumbuh tanpa batas di HP Tuan dan supaya isi file
 * = crash terakhir yang membunuh proses — yang paling relevan untuk diagnosis.
 *
 * Dua jalur masuk:
 *  - [installUncaughtHandler]: dipasang sekali dari [com.mobius.MobiusApp.onCreate].
 *    Menulis file lalu MENERUSKAN ke handler lama (default Android yang
 *    mematikan proses). Bila handler lama null, tidak ada yang diteruskan —
 *    proses tetap mati seperti biasa, hanya jejaknya yang tertinggal.
 *  - [coroutineHandler]: dipasang di `Orchestrator.workerScope` supaya
 *    exception yang lolos dari worker coroutine (yang TIDAK ditangkap
 *    try/catch di dalam launch) ikut tercatat, bukan hilang diam-diam.
 *
 * Semua fungsi tulis dibungkus runCatching: penangkap crash TIDAK BOLEH
 * melempar — handler yang crash saat menangani crash akan menutupi crash
 * aslinya. Gagal tulis = return false, tanpa exception.
 *
 * Desain untuk test: fungsi inti menerima [File] / lambda `report`
 * (bukan Context), jadi bisa diuji di unit test JVM biasa tanpa Robolectric
 * dan tanpa Application sungguhan. Overload yang menerima [Context] hanya
 * thin wrapper untuk pemakaian di aplikasi.
 */
object CrashReporter {

    /** Nama file jejak crash di filesDir (app-private, tidak butuh izin). */
    const val CRASH_FILE_NAME = "crash-last.txt"

    /** File jejak crash untuk [context]. */
    fun crashFile(context: Context): File = File(context.filesDir, CRASH_FILE_NAME)

    /**
     * Menulis laporan crash ke [file], MENIMPA isi sebelumnya (crash terbaru
     * saja). Tidak pernah melempar; return true bila tulis berhasil.
     * [source] membedakan jalur: "uncaught" (default handler) atau
     * "coroutine" (CoroutineExceptionHandler).
     */
    fun writeCrashReport(file: File, throwable: Throwable, source: String = "uncaught"): Boolean =
        runCatching {
            val report = buildString {
                appendLine("=== MOBIUS CRASH ===")
                appendLine("timestamp: ${FORMAT.format(Date())}")
                appendLine("source: $source")
                appendLine("thread: ${Thread.currentThread().name}")
                appendLine("exception: ${throwable::class.java.name}: ${throwable.message}")
                appendLine("--- stacktrace ---")
                appendLine(throwable.stackTraceToString())
                var cause = throwable.cause
                while (cause != null) {
                    appendLine("Caused by: ${cause::class.java.name}: ${cause.message}")
                    appendLine(cause.stackTraceToString())
                    cause = cause.cause
                }
            }
            file.parentFile?.mkdirs()
            file.writeText(report)
            true
        }.getOrDefault(false)

    /** Overload Context: tulis ke `filesDir/crash-last.txt`. */
    fun writeCrashReport(context: Context, throwable: Throwable, source: String = "uncaught"): Boolean =
        writeCrashReport(crashFile(context), throwable, source)

    /**
     * v8.4 — PEMBACA JEJAK CRASH (dipakai LogScreen).
     *
     * Membaca isi file jejak crash. Mengembalikan null bila file tidak ada,
     * tidak bisa dibaca, atau isinya kosong/blank. Tidak pernah melempar —
     * gagal baca = null.
     */
    fun readLastCrash(file: File): String? =
        runCatching {
            if (!file.isFile || !file.canRead()) return@runCatching null
            file.readText().takeIf { it.isNotBlank() }
        }.getOrNull()

    /** Overload Context: baca dari `filesDir/crash-last.txt`. */
    fun readLastCrash(context: Context): String? = readLastCrash(crashFile(context))

    /**
     * Memasang handler uncaught-exception global. [report] dipanggil dengan
     * Throwable yang membunuh thread; handler lama (yang disimpan SEBELUM
     * menimpa) diteruskan setelahnya — bila null, tidak ada yang diteruskan.
     * Mengembalikan handler yang baru dipasang (untuk verifikasi di test).
     */
    fun installUncaughtHandler(report: (Throwable) -> Unit): Thread.UncaughtExceptionHandler {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val handler = Thread.UncaughtExceptionHandler { _, throwable ->
            runCatching { report(throwable) }
            previous?.uncaughtException(Thread.currentThread(), throwable)
        }
        Thread.setDefaultUncaughtExceptionHandler(handler)
        return handler
    }

    /** Overload Context: laporan ditulis ke `filesDir/crash-last.txt`. */
    fun installUncaughtHandler(context: Context): Thread.UncaughtExceptionHandler =
        installUncaughtHandler { throwable ->
            writeCrashReport(context, throwable, source = "uncaught")
        }

    /**
     * Handler untuk coroutine scope: exception yang lolos dari launch dan
     * tidak ditangkap di dalam blok akan sampai ke sini dan dicatat ke file
     * yang sama. [report] menerima Throwable-nya.
     */
    fun coroutineHandler(report: (Throwable) -> Unit): CoroutineExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            runCatching { report(throwable) }
        }

    /** Overload Context: laporan ditulis ke `filesDir/crash-last.txt`. */
    fun coroutineHandler(context: Context): CoroutineExceptionHandler =
        coroutineHandler { throwable ->
            writeCrashReport(context, throwable, source = "coroutine")
        }

    private val FORMAT = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
}
