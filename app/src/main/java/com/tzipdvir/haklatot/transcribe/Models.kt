package com.tzipdvir.haklatot.transcribe

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free-tier limits of a transcription model, as shown in Google AI Studio (Dec 2026):
 *  gemini-3.5-transcribe: 3 requests/min, 10K tokens/min, 25 requests/day
 *  Gemini Transcribe 1:   30 requests/min, 100K tokens/min, 300 requests/day
 * Audio costs about 32 tokens per second, so these decide how long a piece may be
 * and how long to wait between pieces.
 */
data class ModelLimits(val rpm: Int, val tpm: Int, val rpd: Int) {

    /** Longest piece that stays well inside the per-minute token limit (max 10 minutes). */
    val pieceMs: Long
        get() = minOf(10 * 60_000L, (tpm * 0.8 / TOKENS_PER_SECOND * 1000).toLong()).coerceAtLeast(60_000L)

    /** Pause before sending the next piece, so neither per-minute limit is crossed. */
    fun gapAfterMs(pieceDurationMs: Long): Long {
        val tokens = pieceDurationMs / 1000.0 * TOKENS_PER_SECOND
        val byTokens = (tokens / tpm * 60_000).toLong()
        val byRequests = 60_000L / rpm
        return maxOf(byTokens, byRequests) + 2_000
    }

    companion object {
        const val TOKENS_PER_SECOND = 32.0
        val TRANSCRIBE_35 = ModelLimits(rpm = 3, tpm = 10_000, rpd = 25)
        val TRANSCRIBE_1 = ModelLimits(rpm = 30, tpm = 100_000, rpd = 300)

        fun of(model: String): ModelLimits =
            if (model.contains("transcribe-1") || model.contains("transcribe_1")) TRANSCRIBE_1 else TRANSCRIBE_35
    }
}

/** Which transcription models this API key can use, asked from Google and remembered for a day. */
object Models {
    const val FALLBACK = "gemini-3.5-transcribe"
    private const val PREFS = "transcribe_models"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    fun cached(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", null)
            ?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    /** Asks Google for the models (network – call off the main thread). Keeps the old list on failure. */
    fun refresh(context: Context, apiKey: String, force: Boolean = false): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fresh = System.currentTimeMillis() - prefs.getLong("time", 0) < DAY_MS
        if (!force && fresh && cached(context).isNotEmpty()) return cached(context)
        val list = runCatching { fetch(apiKey) }.getOrNull() ?: return cached(context)
        prefs.edit().putString("list", list.joinToString("\n")).putLong("time", System.currentTimeMillis()).apply()
        return list
    }

    /** The model to use: the user's choice, or else Transcribe 1 if available (much higher free limits). */
    fun choose(available: List<String>, userChoice: String): String = when {
        userChoice.isNotBlank() -> userChoice
        else -> available.firstOrNull { it.contains("transcribe-1") }
            ?: available.firstOrNull { it == FALLBACK }
            ?: available.firstOrNull()
            ?: FALLBACK
    }

    /** Model ids that can transcribe recorded audio (not the live/streaming ones). */
    private fun fetch(apiKey: String): List<String> {
        val out = mutableListOf<String>()
        var pageToken: String? = null
        do {
            val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000" +
                (pageToken?.let { "&pageToken=$it" } ?: "")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val body = try {
                if (conn.responseCode != 200) return out
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
            val root = JSONObject(body)
            val models = root.optJSONArray("models")
            if (models != null) for (i in 0 until models.length()) {
                val m = models.optJSONObject(i) ?: continue
                val id = m.optString("name").removePrefix("models/")
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if (id.contains("transcribe") && !id.contains("live") && methods.contains("generateContent")) out += id
            }
            pageToken = root.optString("nextPageToken").ifBlank { null }
        } while (pageToken != null)
        return out
    }
}
