package com.mobius.ai

import com.mobius.core.AppConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * v8.8 — One AI model provider entry in Settings → "Models".
 *
 * A provider is either built-in (Gemini / OpenRouter / Lebrel: fixed id and
 * endpoint, cannot be deleted) or custom (added by Tuan with "Add model":
 * name + base URL + key + model id, deletable).
 *
 * Routing order = list order: Gemini (built-in cloud, tried first by
 * [AIRouter] via CloudAI) → OpenRouter → Lebrel → custom entries in the
 * order they were added. A provider is SKIPPED when its toggle is OFF, when
 * it has no API key (except Gemini, which goes through Firebase AI Logic via CloudAI and needs no user API key), or when
 * its endpoint is blank.
 *
 * SECURITY: no API key is ever written in code or in the APK. Keys are typed
 * by Tuan in Settings and stored only in the app-private DataStore. Keys are
 * never logged and never put in any message or bubble.
 */
data class ModelProvider(
    /** Stable id: "gemini", "openrouter", "lebrel", or "custom-<millis>". */
    val id: String,
    /** Display name shown in Settings and in the routing log. */
    val displayName: String,
    /** OpenAI-compatible chat/completions URL. Blank for Gemini (built-in). */
    val endpoint: String,
    /** API key typed by Tuan. Blank = provider inactive (skipped by router). */
    val apiKey: String,
    /** Model id sent in the request body. Blank for Gemini (uses CLOUD_MODEL). */
    val model: String,
    /** Per-model on/off toggle in Settings. OFF = skipped by router. */
    val enabled: Boolean,
    /** Built-in entries cannot be deleted and their endpoint cannot change. */
    val builtin: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("displayName", displayName)
        put("endpoint", endpoint)
        put("apiKey", apiKey)
        put("model", model)
        put("enabled", enabled)
        put("builtin", builtin)
    }

    companion object {
        const val ID_GEMINI = "gemini"
        const val ID_OPENROUTER = "openrouter"
        const val ID_LEBREL = "lebrel"

        const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        const val LEBREL_ENDPOINT = "https://attested.lebrel.ai/v1/chat/completions"
        const val DEFAULT_LEBREL_MODEL = "lebrel/deepseek-v4.1-flash-uncensored"

        fun fromJson(json: JSONObject): ModelProvider? = runCatching {
            ModelProvider(
                id = json.optString("id").takeIf { it.isNotBlank() } ?: return null,
                displayName = json.optString("displayName").ifBlank { json.optString("id") },
                endpoint = json.optString("endpoint"),
                apiKey = json.optString("apiKey"),
                model = json.optString("model"),
                enabled = json.optBoolean("enabled", true),
                builtin = json.optBoolean("builtin", false),
            )
        }.getOrNull()

        fun encodeList(providers: List<ModelProvider>): String {
            val arr = JSONArray()
            providers.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(json: String): List<ModelProvider>? = runCatching {
            val arr = JSONArray(json)
            val out = ArrayList<ModelProvider>(arr.length())
            for (i in 0 until arr.length()) {
                fromJson(arr.getJSONObject(i))?.let { out += it }
            }
            out.ifEmpty { null }
        }.getOrNull()

        /**
         * Pre-seeded list for a fresh install (or before the user ever opens
         * the Models section). The OpenRouter key + model are MIGRATED from
         * the old v7.2 DataStore keys — Tuan's stored key is never lost and
         * never has to be re-typed.
         */
        fun seedDefaults(legacyOpenRouterKey: String, legacyOpenRouterModel: String): List<ModelProvider> =
            listOf(
                ModelProvider(
                    id = ID_GEMINI,
                    displayName = "Gemini",
                    endpoint = "",
                    apiKey = "",
                    model = "",
                    enabled = true,
                    builtin = true,
                ),
                ModelProvider(
                    id = ID_OPENROUTER,
                    displayName = "OpenRouter",
                    endpoint = OPENROUTER_ENDPOINT,
                    apiKey = legacyOpenRouterKey,
                    model = legacyOpenRouterModel.ifBlank { AppConfig.DEFAULT_OPENROUTER_MODEL },
                    enabled = true,
                    builtin = true,
                ),
                ModelProvider(
                    id = ID_LEBREL,
                    displayName = "Lebrel",
                    endpoint = LEBREL_ENDPOINT,
                    apiKey = "",
                    model = DEFAULT_LEBREL_MODEL,
                    enabled = true,
                    builtin = true,
                ),
            )

        /**
         * Pure fallback-chain selector (unit-tested): the providers [AIRouter]
         * tries, in order, after Gemini cloud has failed. Gemini itself is
         * excluded — it was already tried as `cloud`. A provider is skipped
         * when its toggle is OFF, when it has no key, or when its endpoint
         * is blank. Order is the stored order (builtins first, then customs
         * in the order added).
         */
        fun fallbackChain(providers: List<ModelProvider>): List<ModelProvider> =
            providers.filter { p ->
                p.id != ID_GEMINI && p.enabled && p.apiKey.isNotBlank() && p.endpoint.isNotBlank()
            }
    }
}
