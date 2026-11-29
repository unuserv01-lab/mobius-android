package com.mobius.bubble

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Voice input for the bubble: Android's built-in SpeechRecognizer (free, no new AI, no new
 * dependency). One-shot listen: returns the best recognized text, or null when recognition
 * is unavailable, denied, silent, or times out. Callers treat null as "type instead" —
 * voice is a convenience, never a requirement (P8).
 *
 * Must be called from the main thread (SpeechRecognizer requires the main looper). The
 * RECORD_AUDIO runtime permission is requested in onboarding; without it the recognizer
 * reports ERROR_INSUFFICIENT_PERMISSIONS and we return null.
 *
 * v9.2 — press-and-hold (WhatsApp voice-note style): [VoicePressSession] is the
 * same recognizer behind a start/stop pair, so the mic can start on finger-down
 * and deliver the text on finger-up. [listenOnce] is unchanged.
 */
object VoiceInput {

    fun isAvailable(context: Context): Boolean =
        SpeechRecognizer.isRecognitionAvailable(context)

    suspend fun listenOnce(context: Context, timeoutMs: Long = 12_000): String? {
        if (!isAvailable(context)) return null
        return suspendCancellableCoroutine { cont ->
            val recognizer = try {
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            } catch (e: Exception) {
                null
            }
            if (recognizer == null) {
                if (cont.isActive) cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val handler = Handler(Looper.getMainLooper())
            var done = false
            fun finish(result: String?) {
                if (done) return
                done = true
                handler.removeCallbacksAndMessages(null)
                runCatching { recognizer.destroy() }
                if (cont.isActive) cont.resume(result)
            }
            handler.postDelayed({ finish(null) }, timeoutMs)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    finish(list?.firstOrNull()?.takeIf { it.isNotBlank() })
                }

                override fun onError(error: Int) = finish(null)
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            try {
                recognizer.startListening(intent)
            } catch (e: Exception) {
                finish(null)
            }
            cont.invokeOnCancellation { finish(null) }
        }
    }

    /**
     * Press-and-hold voice session (WhatsApp voice-note style), same
     * SpeechRecognizer as [listenOnce] — no new dependency, no new AI, no new
     * permission.
     *
     * One session = one press. Create it on finger-down, [start] to begin
     * listening, [stop] on finger-up: [stop] with send=true calls
     * stopListening() so onResults delivers the final text; with send=false
     * it cancels and discards (drag-off / too-short tap). [onResult] is
     * invoked exactly once, on the main thread, with the best recognized
     * text or null when nothing was heard / recognition failed / the press
     * was cancelled. The recognizer is destroyed after the result, so
     * nothing leaks.
     *
     * Must be used from the main thread (SpeechRecognizer requires the main
     * looper). A hold longer than [MAX_HOLD_MS] stops listening automatically
     * (safety cap) and delivers whatever was heard.
     */
    class VoicePressSession(
        private val context: Context,
        private val onResult: (String?) -> Unit,
    ) {
        companion object {
            /** Max hold length; the session stops listening at this point. */
            const val MAX_HOLD_MS = 60_000L
            /** A press shorter than this is a tap, not a voice note: discard. */
            const val MIN_PRESS_MS = 300L
        }

        private var recognizer: SpeechRecognizer? = null
        private var handler: Handler? = null
        private var done = false
        private var started = false

        /**
         * Creates the recognizer and starts listening. Returns false when
         * recognition is unavailable or the recognizer could not be created —
         * [onResult] has already been invoked with null in that case, so the
         * caller only needs to show the "type instead" hint.
         */
        fun start(): Boolean {
            if (started) return false
            started = true
            if (!isAvailable(context)) {
                finish(null)
                return false
            }
            val rec = try {
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            } catch (e: Exception) {
                null
            }
            if (rec == null) {
                finish(null)
                return false
            }
            recognizer = rec
            val h = Handler(Looper.getMainLooper())
            handler = h
            rec.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    finish(list?.firstOrNull()?.takeIf { it.isNotBlank() })
                }

                override fun onError(error: Int) = finish(null)
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            // Safety cap: a hold longer than MAX_HOLD_MS stops listening and
            // delivers whatever was heard; a hard finish a few seconds later
            // ends the session even if the recognizer never answers.
            h.postDelayed({
                runCatching { recognizer?.stopListening() }
                h.postDelayed({ finish(null) }, 5_000L)
            }, MAX_HOLD_MS)
            try {
                rec.startListening(intent)
            } catch (e: Exception) {
                finish(null)
                return false
            }
            return true
        }

        /**
         * Finger-up. [send] true = released normally: stop listening and
         * deliver the final text (via onResults, or null if nothing was
         * heard). [send] false = press cancelled / too short: discard,
         * deliver null. Safe to call when the session already finished
         * (no-op).
         */
        fun stop(send: Boolean) {
            if (!started || done) return
            if (send) {
                runCatching { recognizer?.stopListening() }
                // Backstop: if the recognizer never answers, end the session.
                handler?.postDelayed({ finish(null) }, 5_000L)
            } else {
                runCatching { recognizer?.cancel() }
                finish(null)
            }
        }

        /** Destroys the recognizer; safe to call any time. */
        fun destroy() {
            finish(null)
        }

        private fun finish(result: String?) {
            if (done) return
            done = true
            handler?.removeCallbacksAndMessages(null)
            handler = null
            runCatching { recognizer?.destroy() }
            recognizer = null
            onResult(result)
        }
    }
}
