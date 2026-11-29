package com.mobius.accessibility

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.mobius.core.AccessibilityConnection

/**
 * Cross-app operation: lets the assistant read the screen and tap/type in other apps, ONLY while
 * the user has enabled it in Settings > Accessibility (P8). It is passive: it never acts on its own.
 * Actions are driven by [ScreenReader] and [ActionExecutor] on behalf of a running subagent.
 *
 * NOTE: using AccessibilityService for non-accessibility automation is restricted on Google Play.
 * This project is a hackathon demo (public repo + video), not a Play Store release.
 *
 * Workstream 4 (26 Nov 2026): setiap transisi lifecycle dicatat di Logcat
 * (tag [TAG]) DAN diteruskan ke [AccessibilityConnection], satu-satunya sumber
 * kebenaran status koneksi. Log ini yang dipakai untuk mendiagnosis pemutusan
 * di HP Tuan (MIUI dsb.) — penyebab spesifik pemutusan HANYA bisa dibaca dari
 * Logcat perangkat, bukan ditebak dari kode.
 */
class MobiusAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Workstream 4: service benar-benar hidup — state LIVE.
        AccessibilityConnection.onServiceConnected()
        Log.i(TAG, "onServiceConnected: service LIVE")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Only track which app is in front; used as a context fallback when Usage access is denied.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (pkg != packageName && !pkg.startsWith("com.android.systemui")) lastPackage = pkg
        }
    }

    override fun onInterrupt() {
        // Workstream 4: sistem meminta service menghentikan feedback. Ini
        // BUKAN pemutusan — instance tetap ada — jadi state tidak diubah,
        // hanya dicatat. Bila onInterrupt berulang tanpa onServiceConnected
        // sesudahnya, itu petunjuk di Logcat.
        Log.i(TAG, "onInterrupt: system asked the service to interrupt feedback (connection kept)")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        // Workstream 4: service dilepas sistem — toggle Settings bisa tetap ON
        // sementara layanan mati; state dihitung ulang (OFF / ENABLED_NOT_RUNNING).
        AccessibilityConnection.onServiceDisconnected(this)
        Log.i(TAG, "onUnbind: service unbound, connection state=${AccessibilityConnection.state.value}")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        // Workstream 4: service dihancurkan (update APK / dibunuh sistem).
        AccessibilityConnection.onServiceDisconnected(this)
        Log.i(TAG, "onDestroy: service destroyed, connection state=${AccessibilityConnection.state.value}")
        super.onDestroy()
    }

    companion object {
        /** Tag Logcat untuk semua transisi lifecycle service ini. */
        const val TAG = "MobiusA11y"

        /** Non-null only while the user has the service enabled and it is connected. */
        @Volatile
        var instance: MobiusAccessibilityService? = null
            private set

        @Volatile
        var lastPackage: String? = null
            private set
    }
}
