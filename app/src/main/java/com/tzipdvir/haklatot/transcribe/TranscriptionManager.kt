package com.tzipdvir.haklatot.transcribe

import android.content.Context
import com.tzipdvir.haklatot.data.EventLog
import com.tzipdvir.haklatot.data.Recording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What is happening with the transcription of one recording. */
sealed class TranscribeState {
    data class Running(val part: Int, val total: Int) : TranscribeState()
    data class Failed(val message: String) : TranscribeState()
    data object Done : TranscribeState()
}

/**
 * Runs transcriptions in the background (one at a time is enough) and reports progress.
 * Lives as long as the app's process, so leaving the playback screen does not stop it.
 */
object TranscriptionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<Long, TranscribeState>>(emptyMap())
    val states: StateFlow<Map<Long, TranscribeState>> = _states

    fun isRunning(id: Long) = _states.value[id] is TranscribeState.Running

    fun clear(id: Long) = _states.update { it - id }

    fun start(context: Context, rec: Recording) {
        if (isRunning(rec.id)) return
        val app = context.applicationContext
        val settings = TranscribeSettings(app)
        if (!settings.hasKey) {
            set(rec.id, TranscribeState.Failed("לא הוגדר מפתח API. אפשר להוסיף אותו בהגדרות ← תמלול."))
            return
        }
        set(rec.id, TranscribeState.Running(0, 0))
        scope.launch {
            val started = System.currentTimeMillis()
            EventLog.add("תמלול התחיל (${clock(rec.durationMs)})")
            try {
                val data = app.contentResolver.openInputStream(rec.uri)?.use { it.readBytes() }
                    ?: throw TranscribeException("לא הצלחתי לקרוא את קובץ ההקלטה.")
                val pieces = Mp3Splitter.split(data, rec.durationMs, PIECE_MS, PIECE_BYTES)
                val transcriber = GeminiTranscriber(settings.apiKey, settings.vocabulary)
                val out = StringBuilder()
                out.append(rec.title).append('\n')
                out.append("הוקלט: ").append(SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(rec.dateMillis)))
                    .append(" · אורך: ").append(clock(rec.durationMs)).append('\n')
                out.append("תמלול אוטומטי (").append(GeminiTranscriber.MODEL).append(") – ייתכנו שיבושים.\n\n")
                pieces.forEachIndexed { i, piece ->
                    set(rec.id, TranscribeState.Running(i + 1, pieces.size))
                    val text = transcriber.transcribe(piece.bytes)
                    if (pieces.size > 1) out.append("[").append(clock(piece.startMs)).append("]\n")
                    out.append(text.ifBlank { "(לא זוהה דיבור בקטע הזה)" }).append("\n\n")
                }
                TranscriptStore(app).save(rec.id, rec.title, out.toString().trimEnd() + "\n")
                set(rec.id, TranscribeState.Done)
                EventLog.add("תמלול הסתיים: ${pieces.size} קטעים, ${(System.currentTimeMillis() - started) / 1000} שניות")
            } catch (e: TranscribeException) {
                EventLog.add("תמלול נכשל: ${e.message}")
                set(rec.id, TranscribeState.Failed(e.message ?: "התמלול לא הצליח."))
            } catch (e: OutOfMemoryError) {
                EventLog.add("תמלול נכשל: אין מספיק זיכרון")
                set(rec.id, TranscribeState.Failed("ההקלטה גדולה מדי לזיכרון הטלפון."))
            } catch (e: Exception) {
                EventLog.add("תמלול נכשל: ${e.javaClass.simpleName}: ${e.message}")
                set(rec.id, TranscribeState.Failed("התמלול לא הצליח (${e.javaClass.simpleName})."))
            }
        }
    }

    /** Plain h:mm:ss (no direction marks – this text goes into a .txt file). */
    private fun clock(ms: Long): String {
        val t = ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun set(id: Long, s: TranscribeState) = _states.update { it + (id to s) }

    /** Pieces of up to 20 minutes and ~9 MB (the request limit is 20 MB after base64 encoding). */
    private const val PIECE_MS = 20 * 60 * 1000L
    private const val PIECE_BYTES = 9 * 1000 * 1000
}
