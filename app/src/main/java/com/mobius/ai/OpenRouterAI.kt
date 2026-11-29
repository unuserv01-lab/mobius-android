package com.mobius.ai

/**
 * Thrown when the OpenRouter call fails (HTTP error, unreadable response, timeout).
 * A NORMAL failure, like [CloudTimeoutException]: the caller ([AIRouter]) treats it
 * as "fallback did not work either" and surfaces the ORIGINAL Gemini failure.
 * The message never contains the API key — only the HTTP status / a short reason.
 */
class OpenRouterException(message: String) : Exception(message)

/**
 * v7.2 — Fallback cloud model via OpenRouter (https://openrouter.ai/api/v1).
 * Called ONLY from [AIRouter] after Gemini cloud has already failed, and only when
 * Tuan stored an OpenRouter API key in Settings. No key = no call, ever.
 *
 * v8.8 — thin wrapper over [OpenAiCompatibleAI]: the request shape is identical,
 * only the endpoint differs. New code should use [OpenAiCompatibleAI] directly
 * (it serves OpenRouter, Lebrel and custom entries); this class stays so the
 * v7.2 call shape keeps working.
 *
 * Stdlib only: HttpURLConnection + org.json, no new dependencies (same pattern as
 * [com.mobius.core.RemoteGateway]). The key stays on the phone: it is sent as a
 * Bearer header and never logged, never put in any message, never stored anywhere
 * except the app-private DataStore.
 */
class OpenRouterAI(
    private val client: OpenAiCompatibleAI = OpenAiCompatibleAI(),
) {
    suspend fun generate(prompt: String, apiKey: String, model: String): String {
        try {
            return client.generate(prompt, apiKey, model, ENDPOINT, "OpenRouter")
        } catch (e: OpenAiCompatibleException) {
            throw OpenRouterException(e.message ?: "OpenRouter failed")
        }
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        /** Same 30 s as the v7.1 Gemini timeout: fail fast on a bad connection. */
        const val OPENROUTER_TIMEOUT_MS = 30_000L
    }
}
