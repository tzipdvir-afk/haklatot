package com.tzipdvir.haklatot.transcribe

import android.util.Base64
import android.util.Base64OutputStream
import com.tzipdvir.haklatot.data.EventLog
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A clear Hebrew message for the user (shown as-is). */
class TranscribeException(message: String) : Exception(message)

/**
 * Sends one piece of MP3 audio to Google's Gemini speech-to-text model and returns the text.
 * Uses the REST API directly (no extra libraries). The audio is sent inline in the request,
 * so nothing stays stored on Google's side as a separate file.
 */
class GeminiTranscriber(
    private val apiKey: String,
    private val vocabulary: List<String>,
    val model: String = MODEL,
) {
    private val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

    /** If the model rejects the transcription settings block, send a plain written instruction instead. */
    private var useTranscriptionConfig = true

    /**
     * The text of one piece, why the model stopped writing, and the tokens Google counted.
     * [complete] is false when the answer was cut off (e.g. the output length limit was reached) –
     * then part of the piece is missing from the text.
     */
    class Result(val text: String, val finishReason: String, val tokens: Int = 0) {
        val complete get() = finishReason.isEmpty() || finishReason == "STOP"
    }

    /** Thrown when today's quota is used up: retrying before the reset is pointless. */
    class DailyQuotaException(message: String) : Exception(message)

    /** Transcribes one MP3 piece. Retries busy/temporary errors and per-minute limits. */
    suspend fun transcribe(mp3: ByteArray): Result {
        var lastError: Exception? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                return request(mp3)
            } catch (e: RetryableException) {
                EventLog.add("ניסיון ${attempt + 1}: ${e.message}")
                lastError = if (e.serverError) ServerException(e.message ?: "שגיאת שרת של גוגל")
                else TranscribeException(e.message ?: "שגיאה זמנית בשרת של גוגל")
                if (attempt < MAX_ATTEMPTS - 1) delay(e.waitMs * (attempt + 1))
            } catch (e: IOException) {
                EventLog.add("ניסיון ${attempt + 1}: תקלת רשת: ${e.javaClass.simpleName}: ${e.message}")
                lastError = TranscribeException("בעיית חיבור לאינטרנט (או שגוגל לא ענתה בזמן). בדוק את החיבור ונסה שוב.")
                if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_WAIT_MS * (attempt + 1))
            }
        }
        throw lastError ?: TranscribeException("התמלול לא הצליח.")
    }

    /**
     * Google's server failed on this piece several times (5xx). Often it is the piece's length
     * (processing took too long), so the caller tries again with smaller pieces.
     */
    class ServerException(message: String) : Exception(message)

    private class RetryableException(message: String, val waitMs: Long, val serverError: Boolean = false) : Exception(message)
    private class UnsupportedConfigException : Exception()

    private fun request(mp3: ByteArray): Result = try {
        send(mp3)
    } catch (e: UnsupportedConfigException) {
        useTranscriptionConfig = false
        send(mp3)
    }

    private fun send(mp3: ByteArray): Result {
        val config = JSONObject().apply {
            if (useTranscriptionConfig) put(
                "audioTranscriptionConfig",
                JSONObject()
                    .put("languageCodes", JSONArray().put("he-IL"))
                    .put("mode", "VERBATIM")
                    .apply { if (vocabulary.isNotEmpty()) put("customVocabulary", JSONArray(vocabulary)) },
            )
        }
        val instruction = if (useTranscriptionConfig) "" else {
            val terms = if (vocabulary.isEmpty()) "" else " מונחים שעשויים להופיע: " + vocabulary.joinToString(", ") + "."
            "{\"text\":" + JSONObject.quote("תמלל את ההקלטה בעברית מילה במילה, בלי לסכם ובלי להשמיט דבר. החזר רק את הטקסט.$terms") + "},"
        }
        // The JSON is written in three parts so the (large) audio is streamed as base64
        // straight into the connection instead of being held in memory as one huge string.
        val prefix = "{\"generationConfig\":$config,\"contents\":[{\"role\":\"user\",\"parts\":[$instruction{\"inlineData\":{\"mimeType\":\"audio/mp3\",\"data\":\""
            .toByteArray(Charsets.UTF_8)
        val suffix = "\"}}]}]}".toByteArray(Charsets.UTF_8)
        val base64Length = ((mp3.size + 2) / 3) * 4L

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 10 * 60_000 // a long piece can take a few minutes
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
            setFixedLengthStreamingMode(prefix.size + base64Length + suffix.size)
        }
        try {
            BufferedOutputStream(conn.outputStream).use { out ->
                out.write(prefix)
                val b64 = Base64OutputStream(NonClosing(out), Base64.NO_WRAP)
                b64.write(mp3)
                b64.close() // flushes the last base64 characters (the inner stream stays open)
                out.write(suffix)
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw errorFor(code, body)
            return parse(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun errorFor(code: Int, body: String): Exception {
        val detail = runCatching { JSONObject(body).getJSONObject("error").optString("message") }.getOrNull().orEmpty()
        if (code !in 500..599) EventLog.add("גוגל החזיר $code ($model): ${detail.take(200).ifBlank { body.take(200) }}")
        return when (code) {
            400 -> when {
                detail.contains("API key", ignoreCase = true) -> TranscribeException("מפתח ה-API לא תקין. בדוק אותו בהגדרות.")
                useTranscriptionConfig && (detail.contains("audioTranscriptionConfig") || detail.contains("Unknown name")) ->
                    UnsupportedConfigException()
                else -> TranscribeException("גוגל דחה את הבקשה: $detail")
            }
            401, 403 -> TranscribeException("מפתח ה-API לא תקין או חסום. בדוק אותו בהגדרות.")
            404 -> TranscribeException("מודל התמלול ($model) לא נמצא אצל גוגל. אפשר לבחור מודל אחר בהגדרות ← תמלול. $detail")
            413 -> TranscribeException("קטע ההקלטה גדול מדי לשליחה.")
            // Per-day quota: stop now. Per-minute quota: wait a minute and try again.
            429 -> if (body.contains("PerDay", ignoreCase = true) || detail.contains("per day", ignoreCase = true))
                DailyQuotaException("המכסה היומית של גוגל לתמלול נגמרה.")
            else RetryableException("הגעת למגבלת הקצב של גוגל (לדקה).", 65_000)
            in 500..599 -> RetryableException(
                "השרת של גוגל החזיר שגיאה $code ($model): ${detail.take(160).ifBlank { "ללא פירוט" }}",
                RETRY_WAIT_MS,
                serverError = true,
            )
            else -> TranscribeException("שגיאה $code מגוגל: $detail")
        }
    }

    /** Takes the text parts of the answer; if there are none, rebuilds the text from the word list. */
    private fun parse(body: String): Result {
        val root = JSONObject(body)
        val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw TranscribeException("גוגל לא החזיר תמלול (ייתכן שהקטע נחסם או ריק).")
        val finishReason = candidate.optString("finishReason")
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = StringBuilder()
        val fromWords = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            p.optString("text").takeIf { it.isNotBlank() }?.let { text.append(it).append('\n') }
            p.optJSONObject("audioTranscription")?.optJSONArray("words")?.let { words ->
                for (w in 0 until words.length()) {
                    words.optJSONObject(w)?.optString("word")?.takeIf { it.isNotBlank() }?.let { fromWords.append(it).append(' ') }
                }
            }
        }
        val tokens = root.optJSONObject("usageMetadata")?.optInt("totalTokenCount", 0) ?: 0
        return Result((text.ifBlank { fromWords }).toString().trim(), finishReason, tokens)
    }

    /** Lets the base64 stream be closed (to flush it) without closing the network stream under it. */
    private class NonClosing(private val inner: java.io.OutputStream) : java.io.OutputStream() {
        override fun write(b: Int) = inner.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = inner.write(b, off, len)
        override fun flush() = inner.flush()
        override fun close() = inner.flush()
    }

    companion object {
        const val MODEL = "gemini-3.5-transcribe"
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_WAIT_MS = 20_000L
    }
}
