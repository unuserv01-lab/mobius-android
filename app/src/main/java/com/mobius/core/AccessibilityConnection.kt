package com.mobius.core

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.mobius.accessibility.MobiusAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Workstream 4 (repair round, 26 Nov 2026) — SATU-SATUNYA sumber kebenaran
 * untuk status koneksi layanan aksesibilitas.
 *
 * Latar: izin Android (toggle di Settings) dan layanan yang sedang hidup
 * adalah DUA hal berbeda. MIUI / sistem bisa mematikan atau memutus service
 * sementara toggle tetap ON — saat itu MOBIUS kehilangan objek service dan
 * semua tool layar harus gagal jujur, bukan pura-pura sukses. Sebelum file
 * ini, status itu hanya snapshot sesaat ([PermissionManager.accessibilityState]);
 * sekarang ada [StateFlow] yang diperbarui di setiap transisi lifecycle
 * service, jadi UI dan Orchestrator membaca nilai yang sama.
 *
 * Alur nilai:
 *  - [MobiusAccessibilityService.onServiceConnected] -> LIVE.
 *  - [MobiusAccessibilityService.onUnbind] / onDestroy -> refresh: OFF bila
 *    toggle mati, ENABLED_NOT_RUNNING bila toggle ON tapi service putus.
 *  - Aplikasi kembali ke foreground -> [PermissionManager.refreshAccessibilityState]
 *    (dipanggil dari ON_RESUME; lihat laporan workstream 4 untuk call site)
 *    -> refresh dari toggle + instance, supaya pemutusan yang terjadi saat
 *    aplikasi di background langsung ketahuan.
 *
 * TIDAK PERNAH mencoba mengaktifkan Accessibility secara paksa: Android
 * mengharuskan persetujuan pengguna di Settings. File ini hanya MEMBACA
 * status dan melaporkannya.
 */
object AccessibilityConnection {

    private val _state = MutableStateFlow(AccessibilityState.OFF)

    /** Status koneksi layanan aksesibilitas, reaktif. Nilai awal OFF sampai refresh pertama. */
    val state: StateFlow<AccessibilityState> = _state.asStateFlow()

    /** Dipanggil service saat berhasil terhubung: layanan benar-benar hidup. */
    fun onServiceConnected() {
        _state.value = AccessibilityState.LIVE
    }

    /** Dipanggil service saat dilepas / dihancurkan: hitung ulang dari toggle + instance. */
    fun onServiceDisconnected(context: Context) {
        refresh(context)
    }

    /**
     * Hitung ulang status dari toggle Settings + instance service yang hidup,
     * simpan ke flow, dan kembalikan nilainya. Murah (satu baca Settings +
     * satu baca volatile) sehingga aman dipanggil dari onResume / health check.
     */
    fun refresh(context: Context): AccessibilityState {
        val next = when {
            !isToggleEnabled(context) -> AccessibilityState.OFF
            MobiusAccessibilityService.instance != null -> AccessibilityState.LIVE
            else -> AccessibilityState.ENABLED_NOT_RUNNING
        }
        _state.value = next
        return next
    }

    /** Toggle Settings untuk service ini — SATU implementasi, dipakai juga oleh PermissionManager. */
    fun isToggleEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.applicationContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val wantedClass = MobiusAccessibilityService::class.java.name
        return enabled.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .any { it.packageName == context.applicationContext.packageName && it.className == wantedClass }
    }
}
