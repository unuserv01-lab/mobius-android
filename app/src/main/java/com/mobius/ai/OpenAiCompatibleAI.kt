package com.mobius.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Thrown when an OpenAI-compatible chat/completions call fails (HTTP error,
 * unreadable response, timeout). A NORMAL failure, like [CloudTimeoutException]:
 * the caller ([AIRouter]) treats it as "this provider did not work" and tries
 * the next one in the fallback chain. The message never contains the API key —
 * only the provider label + HTTP status / a short reason.
 */
class OpenAiCompatibleException(message: String) : Exception(message)

/**
 * v8.8 — Generic OpenAI-compatible chat client (POST {model, messages} with a
 * Bearer key, response read from choices[0].message.content).
 *
 * Used for every key-based provider in Settings → "Models": OpenRouter,
 * Lebrel (https://attested.lebrel.ai/v1/chat/completions) and any custom
 * entry Tuan adds. Same request shape for all of them — only the endpoint,
 * the key and the model id differ.
 *
 * Stdlib only: HttpURLConnection + org.json, no new dependencies (same pattern
 * as [OpenRouterAI] v7.2 and [com.mobius.core.RemoteGateway]). The key stays
 * on the phone: it is sent as a Bearer header and never logged, never put in
 * any message, never stored anywhere except the app-private DataStore.
 */
class OpenAiCompatibleAI {
    suspend fun generate(
        prompt: String,
        apiKey: String,
        model: String,
        endpoint: String,
        label: String,
    ): String {
        val text = try {
            withTimeout(TIMEOUT_MS) {
                withContext(Dispatchers.IO) { post(prompt, apiKey, model, endpoint, label) }
            }
        } catch (e: TimeoutCancellationException) {
            // Same rule as CloudAI: a timeout is a normal failure, not a coroutine
            // cancellation — it must reach the outcome path, never strand the bubble.
            throw OpenAiCompatibleException("$label timeout ${TIMEOUT_MS / 1000} detik")
        }
        require(text.isNotBlank()) { "$label returned an empty response" }
        return text
    }

    private fun post(
        prompt: String,
        apiKey: String,
        model: String,
        endpoint: String,
        label: String,
    ): String {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = TIMEOUT_MS.toInt()
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("HTTP-Referer", "https://mobius.local")
            setRequestProperty("X-Title", "MOBIUS")
        }
        try {
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val raw = readBody(conn)
            if (code != HttpURLConnection.HTTP_OK) {
                throw OpenAiCompatibleException("$label HTTP $code")
            }
            return JSONObject(raw)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")
                ?.takeIf { it.isNotBlank() }
                ?: throw OpenAiCompatibleException("$label: respons kosong / tak terbaca")
        } finally {
            conn.disconnect()
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode < HttpURLConnection.HTTP_BAD_REQUEST) {
            conn.inputStream
        } else {
            conn.errorStream
        } ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    companion object {
        /** Same 30 s as the v7.1 Gemini timeout: fail fast on a bad connection. */
        const val TIMEOUT_MS = 30_000L
    }
}
