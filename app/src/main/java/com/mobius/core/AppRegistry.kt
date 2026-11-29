package com.mobius.core

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.appRegistryDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_registry")

/** One launchable app found by the scan: package, display label, launcher icon (may be null). */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

/**
 * v7.9-tambahan — registry aplikasi yang diizinkan (allowlist milik user, default-deny).
 *
 *   - [scanInstalled] lists every installed app that can be opened (PackageManager,
 *     ACTION_MAIN + CATEGORY_LAUNCHER; apps without a launcher activity are excluded).
 *   - [isAllowed] is the check every launch must pass: a package is allowed when the
 *     user explicitly turned it ON, or when it is a [KnownApps] package that the user
 *     never turned OFF; everything else is OFF by default (default-deny).
 *   - The registry decides "may this app be OPENED". It never overrides [ActionGate]:
 *     a sensitive app (bank/fintech) stays DENIED by the gate even when its registry
 *     toggle is ON — the gate is the hard limit, the registry is the user's allowlist.
 *
 * Storage: its OWN DataStore file ("app_registry"), two string sets of explicit
 * user decisions — [KEY_ALLOWED] (turned ON) and [KEY_DENIED] (turned OFF). Nothing
 * is stored for apps the user never touched, so the KnownApps default stays live:
 * if KnownApps grows later, the new known app is ON without a migration.
 *
 * LIMIT (honest, device-side): on Android 11+ the scan only sees the apps the
 * system lets this app see. The manifest DOES declare <queries> for this:
 * an <intent> entry for ACTION_MAIN + CATEGORY_LAUNCHER
 * (AndroidManifest.xml, <queries> block) plus the WhatsApp / Shopee /
 * Tokopedia packages — so on Android 11+ the scan sees every installed
 * launcher app, not just the declared packages. What can still be missing:
 * apps with no launcher activity at all (excluded by design — they cannot
 * be opened), and apps the system hides for other visibility reasons.
 * QUERY_ALL_PACKAGES is deliberately NOT requested.
 *
 * (v7.9-repair) The old comment here claimed the manifest had no intent
 * query yet and the scan was limited to system apps + declared packages.
 * That was stale: the <queries><intent> entry already exists, so the
 * comment was corrected instead of adding a permission.
 */
class AppRegistry(context: Context) {
    private val appContext = context.applicationContext
    private val store: DataStore<Preferences> get() = appContext.appRegistryDataStore

    /**
     * Scans installed apps that can be opened. Runs on Dispatchers.IO (icon loading
     * touches the PackageManager). Sorted by label, MOBIUS itself excluded (opening
     * itself is meaningless), duplicates collapsed by package.
     *
     * (v7.9-repair) Query flags are 0, NOT the default-only flag: that flag
     * only matches activities whose intent-filter declares CATEGORY_DEFAULT,
     * but a standard launcher activity declares ACTION_MAIN + CATEGORY_LAUNCHER
     * and NO CATEGORY_DEFAULT — so the old flag silently dropped most
     * installed apps from the list. Flags 0 returns every activity matching
     * the launcher intent; the manifest <queries><intent> entry for
     * ACTION_MAIN + CATEGORY_LAUNCHER is what makes them visible on
     * Android 11+ (no QUERY_ALL_PACKAGES needed).
     */
    @Suppress("DEPRECATION") // queryIntentActivities(Intent, Int) is deprecated on API 33+ but still works.
    suspend fun scanInstalled(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = pm.queryIntentActivities(intent, 0)
        val seen = LinkedHashSet<String>()
        val out = ArrayList<InstalledApp>()
        for (info in infos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == appContext.packageName) continue
            if (!seen.add(pkg)) continue
            // Only apps that can actually be opened (have a launch intent).
            if (pm.getLaunchIntentForPackage(pkg) == null) continue
            val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
            out += InstalledApp(pkg, label, icon)
        }
        out.sortedBy { it.label.lowercase() }
    }

    /** Packages MOBIUS already knows ([KnownApps]) — ON by default unless the user turned them OFF. */
    val defaultAllowedPackages: Set<String> get() = KnownApps.PACKAGES.values.toSet()

    /** Display name for a package ("YouTube"), or the raw package name when unknown. */
    fun displayName(packageName: String): String =
        KnownApps.displayName(packageName) ?: packageName

    /**
     * (v7.9-repair) Resolves an app NAME to its package from the SCAN result —
     * not only from the static [KnownApps] map — so any installed launcher app
     * can be opened by name ("buka Spotify"), not just the apps MOBIUS already
     * knows. Matching is on the normalized name (lowercase, spaces/punctuation
     * stripped): exact label match first, then exact package, then
     * prefix/contains on the label (either direction, so "Google Chrome"
     * still finds the "Chrome" label). Falls back to [KnownApps] when the
     * scan finds nothing. Returns null when nothing matches anywhere.
     *
     * NOTE for the wiring workstream: [Orchestrator] is expected to call this
     * (e.g. in its launch-name resolution) INSTEAD of only
     * [KnownApps.resolvePackage] — this file only provides the API, it does
     * not change any launch path itself. Prefer the [apps] overload when the
     * caller already scanned, so one tap does not re-scan (icons are loaded
     * per scan). This function itself does NOT check [isAllowed] or
     * [ActionGate]: resolving a name is not permission to open it.
     */
    suspend fun resolvePackageFromScan(name: String): String? {
        val query = name.trim()
        if (query.isEmpty()) return null
        // A raw package id needs no scan: it is already the answer when it is
        // installed (checked cheaply, without loading icons).
        if ('.' in query && runCatching {
                appContext.packageManager.getLaunchIntentForPackage(query)
            }.getOrNull() != null) return query
        return resolvePackageFromScan(query, scanInstalled())
            ?: KnownApps.resolvePackage(query)
    }

    /**
     * Same resolution as [resolvePackageFromScan] but against an already-scanned
     * list (no PackageManager call, no icon loading). Pure matching, so it is
     * also usable from tests. The [KnownApps] fallback lives only in the
     * suspend overload above — this one returns null when the list has no match.
     */
    fun resolvePackageFromScan(name: String, apps: List<InstalledApp>): String? {
        val query = name.trim()
        if (query.isEmpty() || apps.isEmpty()) return null
        val normQuery = normalizeAppName(query)
        if (normQuery.isEmpty()) return null
        // 1. Exact package id (case-insensitive).
        apps.firstOrNull { it.packageName.equals(query, ignoreCase = true) }?.let { return it.packageName }
        // 2. Exact normalized label ("WhatsApp" -> "whatsapp").
        apps.firstOrNull { normalizeAppName(it.label) == normQuery }?.let { return it.packageName }
        // 3. Normalized label starts with the query ("spot" -> "Spotify").
        apps.firstOrNull { normalizeAppName(it.label).startsWith(normQuery) }?.let { return it.packageName }
        // 4. Contains, either direction ("googlechrome" query finds "Chrome";
        //    "chrome" query finds a "Google Chrome" label).
        apps.firstOrNull {
            val label = normalizeAppName(it.label)
            label.contains(normQuery) || normQuery.contains(label)
        }?.let { return it.packageName }
        // 5. Last package segment ("youtube" in "com.google.android.youtube").
        apps.firstOrNull {
            it.packageName.substringAfterLast('.').lowercase() == normQuery
        }?.let { return it.packageName }
        return null
    }

    /** One-shot allow check (suspend — reads DataStore once). */
    suspend fun isAllowed(packageName: String): Boolean {
        val prefs = store.data.first()
        return isAllowed(prefs, packageName)
    }

    /** Flow version for UI that watches one package. */
    fun isAllowedFlow(packageName: String): Flow<Boolean> =
        store.data.map { isAllowed(it, packageName) }

    /** One-shot map for a whole scanned list (one DataStore read, not one per app). */
    suspend fun allowedMap(packageNames: List<String>): Map<String, Boolean> {
        val prefs = store.data.first()
        return packageNames.associateWith { isAllowed(prefs, it) }
    }

    /** Records the user's explicit decision for one package (toggle in Settings). */
    suspend fun setAllowed(packageName: String, allowed: Boolean) {
        store.edit { prefs ->
            val allow = (prefs[KEY_ALLOWED] ?: emptySet()).toMutableSet()
            val deny = (prefs[KEY_DENIED] ?: emptySet()).toMutableSet()
            if (allowed) {
                allow += packageName
                deny -= packageName
            } else {
                deny += packageName
                allow -= packageName
            }
            prefs[KEY_ALLOWED] = allow
            prefs[KEY_DENIED] = deny
        }
    }

    private fun isAllowed(prefs: Preferences, packageName: String): Boolean {
        val denied = prefs[KEY_DENIED] ?: emptySet()
        if (packageName in denied) return false
        val allowed = prefs[KEY_ALLOWED] ?: emptySet()
        if (packageName in allowed) return true
        return packageName in defaultAllowedPackages
    }

    companion object {
        private val KEY_ALLOWED = stringSetPreferencesKey("allowed_overrides")
        private val KEY_DENIED = stringSetPreferencesKey("denied_overrides")

        /**
         * Normalizes an app name for fuzzy matching: lowercase, then strip
         * every space and punctuation mark ("WhatsApp!", "Google Chrome" ->
         * "whatsapp", "googlechrome"). Only letters/digits survive, so label
         * and query compare on the same footing.
         */
        fun normalizeAppName(name: String): String =
            name.lowercase().filter { it.isLetterOrDigit() }
    }
}
