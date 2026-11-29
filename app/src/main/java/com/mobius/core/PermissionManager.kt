package com.mobius.core

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mobius.accessibility.MobiusAccessibilityService
import com.mobius.ai.ModelProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.mobiusDataStore: DataStore<Preferences> by preferencesDataStore(name = "mobius_prefs")

/** Snapshot of every opt-in capability (spec section 7). */
data class PermissionStatus(
    val overlay: Boolean,
    val accessibility: Boolean,
    /**
     * v7.7 bug 3 — LIVE accessibility service (bound right now), not just the
     * toggle. The toggle can be ON while the service is dead (after an APK
     * update, or killed by MIUI), so [accessibility] alone must never be
     * shown as "the service works".
     */
    val accessibilityLive: Boolean,
    val notificationListener: Boolean,
    val usageStats: Boolean,
    val postNotifications: Boolean,
    val microphone: Boolean,
)

/**
 * v7.7 bug 3 — the REAL accessibility state. The toggle and the live service
 * are two different things; the UI and the agents must both use this.
 */
enum class AccessibilityState {
    /** Toggle OFF in Settings. */
    OFF,
    /** Toggle ON, but the service is not bound/running right now. */
    ENABLED_NOT_RUNNING,
    /** Toggle ON and the service is bound — cross-app actions can really run. */
    LIVE,
}

/**
 * Permission gate + user preferences (DataStore).
 * Every cross-app capability is opt-in; callers check [status] and degrade gracefully (P8).
 * The "Allow cloud AI" flag is NOT an Android permission; it is a separate gate, default OFF.
 */
class PermissionManager(context: Context) {
    private val appContext = context.applicationContext
    private val store: DataStore<Preferences> get() = appContext.mobiusDataStore

    /**
     * Workstream 4 — status koneksi aksesibilitas sebagai StateFlow reaktif.
     * Sumber kebenaran tunggal: [AccessibilityConnection.state], diperbarui
     * oleh lifecycle service + [refreshAccessibilityState]. UI cukup
     * collect flow ini; tidak perlu memanggil [status] berulang kali.
     * Nilai awal dihitung sekali di sini supaya flow benar sejak pertama dipakai.
     */
    val accessibilityConnectionState: StateFlow<AccessibilityState> =
        AccessibilityConnection.state

    init {
        runCatching { AccessibilityConnection.refresh(appContext) }
    }

    /**
     * Workstream 4 — pemeriksaan koneksi saat aplikasi kembali ke foreground.
     * CALL SITE (untuk koordinator — file ini tidak bisa memanggilnya sendiri):
     * panggil dari ON_RESUME, mis. di observer yang sudah ada di
     * HomeScreen.kt (~baris 262, di samping refreshAuth()) atau dari
     * MainActivity.onResume bila ditambahkan:
     * `app.permissions.refreshAccessibilityState()`.
     * Mengembalikan status terbaru (OFF / ENABLED_NOT_RUNNING / LIVE).
     */
    fun refreshAccessibilityState(): AccessibilityState =
        AccessibilityConnection.refresh(appContext)

    /** Workstream 4 — health check sebelum eksekusi tool: true hanya bila service LIVE. */
    fun isAccessibilityServiceLive(): Boolean =
        refreshAccessibilityState() == AccessibilityState.LIVE

    private object Keys {
        val CLOUD_AI = booleanPreferencesKey("cloud_ai_allowed")
        val CONFIRM_SEND = booleanPreferencesKey("confirm_before_send")
        val TTL_SECONDS = longPreferencesKey("memory_ttl_seconds")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        // v8.7 — Terms of Use accepted on the front page (English TOS, shown
        // before ANY permission is requested). False by default: a fresh
        // install must see the TOS first. Revoking = clearing app data.
        val TOS_ACCEPTED = booleanPreferencesKey("tos_accepted")
        val BUBBLE_ENABLED = booleanPreferencesKey("bubble_enabled")
        // v7.2 — OpenRouter fallback: key + model. The key is stored on the phone
        // only, in the same app-private DataStore; it is NEVER logged or shown
        // in full anywhere in the app.
        val OPENROUTER_KEY = stringPreferencesKey("openrouter_api_key")
        val OPENROUTER_MODEL = stringPreferencesKey("openrouter_model")
        // v8.8 — Models section: the whole provider list as one JSON string.
        // The v7.2 keys above are kept ONLY as the migration source: on first
        // read the stored OpenRouter key + model are seeded into the list, so
        // Tuan never has to re-type his key.
        val MODEL_PROVIDERS_JSON = stringPreferencesKey("model_providers_json")
    }

    // ----- preferences -----
    val cloudAiAllowed: Flow<Boolean> = store.data.map { it[Keys.CLOUD_AI] ?: false }
    val confirmBeforeSend: Flow<Boolean> = store.data.map { it[Keys.CONFIRM_SEND] ?: true }
    val memoryTtlSeconds: Flow<Long> = store.data.map { it[Keys.TTL_SECONDS] ?: AppConfig.DEFAULT_TTL_SECONDS }
    val onboardingDone: Flow<Boolean> = store.data.map { it[Keys.ONBOARDING_DONE] ?: false }
    // v8.7 — TOS gate: false until the user taps "Agree and Continue" on the
    // front-page TOS. MobiusRoot shows TosScreen while this is false.
    val tosAccepted: Flow<Boolean> = store.data.map { it[Keys.TOS_ACCEPTED] ?: false }
    val bubbleEnabled: Flow<Boolean> = store.data.map { it[Keys.BUBBLE_ENABLED] ?: false }
    // v8.8 — Models section (Settings → "Models"): the provider list.
    // First read seeds Gemini + OpenRouter + Lebrel; the OpenRouter key +
    // model are migrated from the v7.2 keys, so Tuan's stored key survives.
    // A corrupt/empty JSON falls back to the same seeds (never an empty list).
    val modelProviders: Flow<List<ModelProvider>> = store.data.map { prefs ->
        val json = prefs[Keys.MODEL_PROVIDERS_JSON]
        val legacyKey = prefs[Keys.OPENROUTER_KEY] ?: ""
        val legacyModel = prefs[Keys.OPENROUTER_MODEL] ?: ""
        if (json.isNullOrBlank()) {
            ModelProvider.seedDefaults(legacyKey, legacyModel)
        } else {
            ModelProvider.decodeList(json) ?: ModelProvider.seedDefaults(legacyKey, legacyModel)
        }
    }

    // v7.2 — OpenRouter fallback settings (blank key = fallback inactive).
    // v8.8 — derived views over the Models list (the Home model sheet and any
    // old call site keep working unchanged; the list is the single source).
    val openRouterApiKey: Flow<String> = modelProviders.map { list ->
        list.firstOrNull { it.id == ModelProvider.ID_OPENROUTER }?.apiKey ?: ""
    }
    val openRouterModel: Flow<String> = modelProviders.map { list ->
        list.firstOrNull { it.id == ModelProvider.ID_OPENROUTER }?.model
            ?.ifBlank { AppConfig.DEFAULT_OPENROUTER_MODEL }
            ?: AppConfig.DEFAULT_OPENROUTER_MODEL
    }

    suspend fun getModelProviders(): List<ModelProvider> = modelProviders.first()

    suspend fun setModelProviders(providers: List<ModelProvider>) = store.edit {
        it[Keys.MODEL_PROVIDERS_JSON] = ModelProvider.encodeList(providers)
    }

    suspend fun updateModelProvider(updated: ModelProvider) {
        val current = getModelProviders()
        setModelProviders(current.map { if (it.id == updated.id) updated else it })
    }

    suspend fun setModelProviderEnabled(id: String, enabled: Boolean) {
        val current = getModelProviders()
        setModelProviders(current.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    suspend fun addModelProvider(provider: ModelProvider) {
        val current = getModelProviders()
        if (current.any { it.id == provider.id }) return
        setModelProviders(current + provider)
    }

    /** Built-in providers (Gemini / OpenRouter / Lebrel) cannot be deleted. */
    suspend fun removeModelProvider(id: String) {
        val current = getModelProviders()
        val target = current.firstOrNull { it.id == id } ?: return
        if (target.builtin) return
        setModelProviders(current.filterNot { it.id == id })
    }

    suspend fun isCloudAiAllowed(): Boolean = cloudAiAllowed.first()

    suspend fun getOpenRouterApiKey(): String = openRouterApiKey.first()
    suspend fun getOpenRouterModel(): String = openRouterModel.first()

    suspend fun setCloudAiAllowed(value: Boolean) = store.edit { it[Keys.CLOUD_AI] = value }
    suspend fun setConfirmBeforeSend(value: Boolean) = store.edit { it[Keys.CONFIRM_SEND] = value }
    suspend fun setMemoryTtlSeconds(value: Long) = store.edit { it[Keys.TTL_SECONDS] = value }
    suspend fun setOnboardingDone(value: Boolean) = store.edit { it[Keys.ONBOARDING_DONE] = value }
    suspend fun setTosAccepted(value: Boolean) = store.edit { it[Keys.TOS_ACCEPTED] = value }
    suspend fun setBubbleEnabled(value: Boolean) = store.edit { it[Keys.BUBBLE_ENABLED] = value }
    // v8.8 — legacy setters kept as shims: they now update the OpenRouter
    // entry inside the Models list (same stored values, new home).
    suspend fun setOpenRouterApiKey(value: String) {
        val current = getModelProviders()
        setModelProviders(current.map {
            if (it.id == ModelProvider.ID_OPENROUTER) it.copy(apiKey = value) else it
        })
    }

    suspend fun setOpenRouterModel(value: String) {
        val current = getModelProviders()
        setModelProviders(current.map {
            if (it.id == ModelProvider.ID_OPENROUTER) it.copy(model = value) else it
        })
    }

    /** v7.7 bug 2 — one atomic edit for key + model (two separate edits could leave only one saved). */
    suspend fun setOpenRouterSettings(key: String, model: String) {
        val current = getModelProviders()
        setModelProviders(current.map {
            if (it.id == ModelProvider.ID_OPENROUTER) it.copy(apiKey = key, model = model) else it
        })
    }

    // ----- Android permission state -----
    fun status(): PermissionStatus = PermissionStatus(
        overlay = Settings.canDrawOverlays(appContext),
        accessibility = isAccessibilityEnabled(),
        accessibilityLive = MobiusAccessibilityService.instance != null,
        notificationListener = NotificationManagerCompat.getEnabledListenerPackages(appContext)
            .contains(appContext.packageName),
        usageStats = isUsageAccessGranted(),
        postNotifications = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED,
        microphone = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED,
    )

    /**
     * v7.7 bug 3 — the single source of truth for "is accessibility usable".
     * Toggle (Settings.Secure) AND live binding (service instance) must agree;
     * anything else is a mismatch the UI and the agents must report honestly.
     * Workstream 4: didelegasikan ke [AccessibilityConnection.refresh] supaya
     * snapshot ini dan [accessibilityConnectionState] tidak pernah berbeda.
     */
    fun accessibilityState(): AccessibilityState =
        AccessibilityConnection.refresh(appContext)

    private fun isAccessibilityEnabled(): Boolean =
        AccessibilityConnection.isToggleEnabled(appContext)

    private fun isUsageAccessGranted(): Boolean {
        val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appContext.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appContext.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    // ----- Settings screens the user must visit (these cannot be granted programmatically) -----
    fun overlaySettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${appContext.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun usageAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** App info page: where "Allow restricted settings" lives for sideloaded APKs (Android 13+). */
    fun appDetailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${appContext.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
