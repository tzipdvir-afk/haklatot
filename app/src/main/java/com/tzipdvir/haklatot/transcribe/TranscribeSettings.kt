package com.tzipdvir.haklatot.transcribe

import android.content.Context

/**
 * Transcription settings, kept only on this phone (private app storage).
 * The API key is NOT part of the app's code: the app is built on GitHub from a public repository
 * and the APK is downloadable by anyone, so a key inside the code could be extracted by others.
 */
class TranscribeSettings(context: Context) {
    private val prefs = context.getSharedPreferences("transcribe", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString(KEY_API, "").orEmpty()
        set(v) { prefs.edit().putString(KEY_API, v.trim()).apply() }

    val hasKey: Boolean get() = apiKey.isNotBlank()

    /** Transcription model chosen by the user; empty = automatic (Transcribe 1 if available). */
    var model: String
        get() = prefs.getString(KEY_MODEL, "").orEmpty()
        set(v) { prefs.edit().putString(KEY_MODEL, v).apply() }

    /** Terms that help the model spell special words correctly (one per line). */
    var vocabularyText: String
        get() = prefs.getString(KEY_VOCAB, null) ?: DEFAULT_VOCABULARY.joinToString("\n")
        set(v) { prefs.edit().putString(KEY_VOCAB, v).apply() }

    val vocabulary: List<String>
        get() = vocabularyText.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_TERMS)

    companion object {
        private const val KEY_API = "api_key"
        private const val KEY_VOCAB = "vocabulary"
        private const val KEY_MODEL = "model"

        /** Gemini allows up to 1,000 terms; it works best with about 100. */
        const val MAX_TERMS = 150

        val DEFAULT_VOCABULARY = listOf(
            "הלכה", "גמרא", "משנה", "תוספות", "רש\"י", "רמב\"ם", "ראשונים", "אחרונים", "פוסקים", "חז\"ל",
            "שולחן ערוך", "משנה ברורה", "יורה דעה", "אורח חיים", "אבן העזר", "חושן משפט",
            "מדאורייתא", "מדרבנן", "לכתחילה", "בדיעבד", "נפקא מינה", "ממה נפשך", "קל וחומר",
            "הכשרת כלים", "כבולעו כך פולטו", "היתר הבלוע", "נותן טעם לפגם", "נ\"ט בר נ\"ט", "בן יומו",
            "הגעלה", "ליבון", "כלי ראשון", "כלי שני", "עירוי", "בשרי", "חלבי", "פרווה", "מהדרין", "כותח",
            "מוקצה", "מעשה גוי", "אמירה לנכרי", "ל\"ט מלאכות", "הלכות שבת", "הלכות חנוכה",
            "טהרת המשפחה", "הרחקות", "שבעה נקיים", "וסת", "מקווה", "חופה", "קידושין", "כתובה",
            "תלמיד חכם", "תלמידי חכמים", "הקב\"ה", "בעזרת השם", "ברוך השם", "יישר כוח",
        )
    }
}
