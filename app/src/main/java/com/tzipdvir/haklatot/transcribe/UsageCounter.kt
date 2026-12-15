package com.tzipdvir.haklatot.transcribe

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Counts what THIS app sent to Google today, per model. Google does not report the remaining
 * quota to an API key, so this is an estimate: use from other apps or AI Studio is not counted.
 * Google's daily quota resets at midnight Pacific time (about 10:00 in Israel).
 */
class UsageCounter(context: Context) {
    private val prefs = context.getSharedPreferences("transcribe_usage", Context.MODE_PRIVATE)

    private fun quotaDay(): String = LocalDate.now(PACIFIC).toString()

    private fun key(model: String, what: String) = "${quotaDay()}|$model|$what"

    fun addRequest(model: String, audioMs: Long, tokens: Int) {
        prefs.edit()
            .putInt(key(model, "req"), requests(model) + 1)
            .putLong(key(model, "audio"), audioMsToday(model) + audioMs)
            .putLong(key(model, "tok"), tokensToday(model) + tokens)
            .apply()
        cleanOld()
    }

    fun requests(model: String) = prefs.getInt(key(model, "req"), 0)
    fun audioMsToday(model: String) = prefs.getLong(key(model, "audio"), 0)
    fun tokensToday(model: String) = prefs.getLong(key(model, "tok"), 0)

    /** Remembers that Google said the daily quota is used up (shown until the reset). */
    fun markExhausted(model: String) {
        prefs.edit().putLong(key(model, "exhausted"), System.currentTimeMillis()).apply()
    }

    fun exhaustedAt(model: String): Long? = prefs.getLong(key(model, "exhausted"), 0).takeIf { it > 0 }

    /** Local time (e.g. "10:00") of the next daily reset. */
    fun resetTimeLocal(): String {
        val nextMidnightPt = LocalDate.now(PACIFIC).plusDays(1).atStartOfDay(PACIFIC)
        return nextMidnightPt.withZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    private fun cleanOld() {
        val today = quotaDay()
        val old = prefs.all.keys.filter { !it.startsWith(today) }
        if (old.isNotEmpty()) prefs.edit().apply { old.forEach { remove(it) } }.apply()
    }

    companion object {
        private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

        fun now(): ZonedDateTime = ZonedDateTime.now()
    }
}
