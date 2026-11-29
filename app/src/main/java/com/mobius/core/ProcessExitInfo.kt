package com.mobius.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v8.3 item 3 — diagnosis "aplikasi mati total setelah satu perintah
 * aksesibilitas" (bubble ikut hilang = seluruh proses mati, tanpa dialog
 * crash yang terlihat, dan tanpa cara ambil Logcat dari HP Tuan).
 *
 * Membaca alasan kematian proses terakhir lewat
 * [ActivityManager.getHistoricalProcessExitReasons] (API 30+) sekali saat
 * startup, lalu menyimpannya di memori agar [com.mobius.ui.LogScreen] bisa
 * menampilkannya. READ-ONLY terhadap perilaku lain: hanya membaca +
 * menampilkan info, tidak mengubah alur aplikasi apa pun.
 *
 * Bilingual: teks alasan dibawa dua bahasa di [LastExit] (ID + EN) dan UI
 * memilih sesuai bahasa aktif — pola yang sama dengan MobiusStrings, tanpa
 * menyentuh file string (tugas item 3 dibatasi ke 3 file).
 */
object ProcessExitInfo {
    private const val TAG = "MobiusExitInfo"

    /** Hasil terakhir yang dibaca saat startup; null = belum dibaca / tidak ada data. */
    @Volatile
    var lastExit: LastExit? = null
        private set

    /**
     * Membaca entri kematian proses TERAKHIR (paling baru menurut
     * [ApplicationExitInfo.timestamp]) untuk paket aplikasi ini sendiri.
     * Mengembalikan null bila API tidak tersedia (di bawah API 30), daftar
     * kosong, atau pemanggilan gagal. Hasil yang berhasil disimpan di
     * [lastExit] dan ditulis ke Logcat (tag [TAG]).
     */
    fun readLastExit(context: Context): LastExit? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val result = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 0)
            if (exits.isNullOrEmpty()) return null
            // Daftar tidak dijamin terurut: ambil yang timestamp-nya paling baru.
            exits.maxByOrNull { it.timestamp }?.toLastExit()
        }.getOrNull()
        if (result != null) {
            lastExit = result
            Log.i(
                TAG,
                "Last process exit: reason=${result.reasonCode} (${result.reasonEn}) " +
                    "at=${result.formattedTime} process=${result.processName} " +
                    "description=${result.description}",
            )
        }
        return result
    }

    private fun ApplicationExitInfo.toLastExit(): LastExit {
        val (reasonId, reasonEn) = reasonText(reason)
        return LastExit(
            reasonCode = reason,
            reasonId = reasonId,
            reasonEn = reasonEn,
            timestampMs = timestamp,
            formattedTime = exitTimeFormat.format(Date(timestamp)),
            processName = processName,
            description = description,
        )
    }

    /**
     * Pemetaan reason code -> teks yang mudah dibaca, dua bahasa.
     * Kode yang tak dikenal -> "Alasan lain (kode N)".
     */
    fun reasonText(code: Int): Pair<String, String> = when (code) {
        ApplicationExitInfo.REASON_CRASH ->
            "Crash aplikasi (exception tak tertangkap / native crash)" to
                "App crash (uncaught exception / native crash)"
        ApplicationExitInfo.REASON_LOW_MEMORY ->
            "Sistem mematikan aplikasi karena memori rendah (low-memory killer)" to
                "System killed the app for low memory (low-memory killer)"
        ApplicationExitInfo.REASON_USER_REQUESTED ->
            "Dihentikan oleh pengguna (swipe dari Recent / Force stop)" to
                "Stopped by the user (swiped from Recents / Force stop)"
        ApplicationExitInfo.REASON_ANR ->
            "Tidak merespons (ANR)" to
                "Not responding (ANR)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ->
            "Gagal saat inisialisasi proses" to
                "Process initialization failure"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE ->
            "Izin aplikasi berubah" to
                "App permission changed"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
            "Penggunaan sumber daya berlebihan" to
                "Excessive resource usage"
        ApplicationExitInfo.REASON_SIGNALED ->
            "Dimatikan oleh sinyal sistem" to
                "Killed by a system signal"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED ->
            "Proses yang bergantung padanya mati" to
                "A process it depended on died"
        ApplicationExitInfo.REASON_EXIT_SELF ->
            "Aplikasi keluar sendiri (exit normal dari kode)" to
                "App exited itself (normal exit from code)"
        ApplicationExitInfo.REASON_FREEZER ->
            "Dibekukan lalu dimatikan sistem (freezer)" to
                "Frozen then killed by the system (freezer)"
        ApplicationExitInfo.REASON_OTHER ->
            "Alasan lain" to
                "Other reason"
        else ->
            "Alasan lain (kode $code)" to
                "Other reason (code $code)"
    }

    private val exitTimeFormat = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault())
}

/** Satu catatan kematian proses terakhir, dengan teks alasan dua bahasa. */
data class LastExit(
    val reasonCode: Int,
    val reasonId: String,
    val reasonEn: String,
    val timestampMs: Long,
    /** Timestamp kematian, diformat tanggal-jam yang bisa dibaca. */
    val formattedTime: String,
    val processName: String?,
    /** Deskripsi tambahan dari sistem (bisa null). */
    val description: String?,
)
