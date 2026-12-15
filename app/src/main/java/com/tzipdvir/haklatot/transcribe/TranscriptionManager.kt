package com.tzipdvir.haklatot.transcribe

import android.content.Context
import com.tzipdvir.haklatot.data.EventLog
import com.tzipdvir.haklatot.data.Recording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What is happening with the transcription of one recording. */
sealed class TranscribeState {
    data class Running(val part: Int, val total: Int, val waiting: Boolean = false) : TranscribeState()
    /** [resumable]: some pieces were saved; pressing "transcribe" again continues from where it stopped. */
    data class Failed(val message: String, val resumable: Boolean = false) : TranscribeState()
    data object Done : TranscribeState()
}

/**
 * Runs transcriptions in the background (one at a time is enough) and reports progress.
 * Lives as long as the app's process, so leaving the playback screen does not stop it.
 *
 * The recording is cut into pieces sized for the model's free-tier limits, pieces are sent one
 * after the other with a pause that respects the per-minute limits, every finished piece is
 * saved at once, and an interrupted transcription continues from the first missing piece.
 */
object TranscriptionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<Long, TranscribeState>>(emptyMap())
    val states: StateFlow<Map<Long, TranscribeState>> = _states

    fun isRunning(id: Long) = _states.value[id] is TranscribeState.Running

    fun clear(id: Long) = _states.update { it - id }

    /** True if an earlier transcription of this recording stopped in the middle (it will continue). */
    fun hasSavedProgress(context: Context, id: Long) = progressFile(context, id).exists()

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
            val usage = UsageCounter(app)
            val model = Models.choose(Models.refresh(app, settings.apiKey), settings.model)
            val limits = ModelLimits.of(model)
            var saved = Progress.load(app, rec.id)?.takeIf { it.pieceMs == limits.pieceMs }
            if (saved == null) progressFile(app, rec.id).delete()
            var total = 0
            try {
                val data = app.contentResolver.openInputStream(rec.uri)?.use { it.readBytes() }
                    ?: throw TranscribeException("לא הצלחתי לקרוא את קובץ ההקלטה.")
                val pieces = Mp3Splitter.split(data, rec.durationMs, limits.pieceMs, PIECE_BYTES)
                total = pieces.size
                val progress = saved ?: Progress(limits.pieceMs, 0, mutableListOf())
                EventLog.add("תמלול ${if (progress.donePieces > 0) "ממשיך מקטע ${progress.donePieces + 1}" else "התחיל"} (${clock(rec.durationMs)}, $model, ${pieces.size} קטעים)")

                val pacer = Pacer(limits)
                val transcriber = GeminiTranscriber(settings.apiKey, settings.vocabulary, model)
                for (i in progress.donePieces until pieces.size) {
                    set(rec.id, TranscribeState.Running(i + 1, pieces.size))
                    val parts = transcribeFully(transcriber, pieces[i], 0, pacer, usage) { waiting ->
                        set(rec.id, TranscribeState.Running(i + 1, pieces.size, waiting))
                    }
                    progress.parts += parts
                    progress.donePieces = i + 1
                    progress.save(app, rec.id) // every finished piece is kept at once
                }

                val out = StringBuilder()
                out.append(rec.title).append('\n')
                out.append("הוקלט: ").append(SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(rec.dateMillis)))
                    .append(" · אורך: ").append(clock(rec.durationMs)).append('\n')
                out.append("תמלול אוטומטי (").append(model).append(") – ייתכנו שיבושים.\n\n")
                for (p in progress.parts) {
                    if (pieces.size > 1) out.append("[").append(clock(p.startMs)).append("]\n")
                    out.append(p.text).append("\n\n")
                }
                TranscriptStore(app).save(rec.id, rec.title, out.toString().trimEnd() + "\n")
                progressFile(app, rec.id).delete()
                set(rec.id, TranscribeState.Done)
                val gaps = progress.parts.count { !it.complete }
                EventLog.add("תמלול הסתיים: ${pieces.size} קטעים, קטעים חסרים: $gaps, ${(System.currentTimeMillis() - started) / 1000} שניות")
            } catch (e: GeminiTranscriber.DailyQuotaException) {
                usage.markExhausted(model)
                val done = Progress.load(app, rec.id)?.donePieces ?: 0
                EventLog.add("תמלול נעצר: המכסה היומית נגמרה ($done/$total קטעים נשמרו)")
                set(rec.id, TranscribeState.Failed(
                    "המכסה היומית של גוגל נגמרה. " + savedNote(done, total) +
                        "אפשר להמשיך אחרי ${usage.resetTimeLocal()} בבוקר.",
                    resumable = done > 0,
                ))
            } catch (e: TranscribeException) {
                val done = Progress.load(app, rec.id)?.donePieces ?: 0
                EventLog.add("תמלול נכשל: ${e.message} ($done/$total קטעים נשמרו)")
                set(rec.id, TranscribeState.Failed((e.message ?: "התמלול לא הצליח.") + " " + savedNote(done, total), done > 0))
            } catch (e: OutOfMemoryError) {
                EventLog.add("תמלול נכשל: אין מספיק זיכרון")
                set(rec.id, TranscribeState.Failed("ההקלטה גדולה מדי לזיכרון הטלפון."))
            } catch (e: Exception) {
                val done = Progress.load(app, rec.id)?.donePieces ?: 0
                EventLog.add("תמלול נכשל: ${e.javaClass.simpleName}: ${e.message}")
                set(rec.id, TranscribeState.Failed("התמלול לא הצליח (${e.javaClass.simpleName}). " + savedNote(done, total), done > 0))
            }
        }
    }

    private fun savedNote(done: Int, total: Int) =
        if (done > 0 && total > 0) "$done מתוך $total קטעים נשמרו – לחיצה על \"המשך תמלול\" תמשיך מהקטע הבא. " else ""

    /** Keeps the requests within the model's per-minute limits. */
    private class Pacer(private val limits: ModelLimits) {
        private var nextAllowedAt = 0L

        suspend fun beforeRequest(onWait: (Boolean) -> Unit) {
            val wait = nextAllowedAt - System.currentTimeMillis()
            if (wait > 0) {
                onWait(true)
                delay(wait)
                onWait(false)
            }
        }

        fun sent(pieceMs: Long, at: Long) {
            nextAllowedAt = at + limits.gapAfterMs(pieceMs)
        }
    }

    /**
     * Transcribes a piece. If Google's answer was cut off before the end of the piece
     * (it then silently skips minutes of speech), the piece is cut in half and each half
     * is sent again, down to about one minute. A part that still fails is marked clearly
     * in the text, so a gap is never hidden.
     */
    private suspend fun transcribeFully(
        t: GeminiTranscriber,
        piece: Mp3Splitter.Piece,
        depth: Int,
        pacer: Pacer,
        usage: UsageCounter,
        onWait: (Boolean) -> Unit,
    ): List<Progress.Part> {
        pacer.beforeRequest(onWait)
        val sentAt = System.currentTimeMillis()
        val r = try {
            t.transcribe(piece.bytes)
        } catch (e: GeminiTranscriber.ServerException) {
            // Google's server kept failing on this piece: try it again in two halves.
            pacer.sent(piece.durationMs, sentAt)
            if (piece.durationMs > MIN_SERVER_SPLIT_MS && depth < MAX_DEPTH) {
                val halves = Mp3Splitter.split(piece.bytes, piece.durationMs, piece.durationMs / 2 + 1000, PIECE_BYTES)
                    .map { Mp3Splitter.Piece(it.bytes, piece.startMs + it.startMs, piece.startMs + it.endMs) }
                if (halves.size > 1) {
                    EventLog.add("שגיאת שרת על קטע ${clock(piece.startMs)}–${clock(piece.endMs)} – מנסה בשני חצאים")
                    return halves.flatMap { transcribeFully(t, it, depth + 1, pacer, usage, onWait) }
                }
            }
            throw TranscribeException(
                "השרת של גוגל נכשל שוב ושוב בקטע ${clock(piece.startMs)}–${clock(piece.endMs)}. נסה שוב מאוחר יותר. (${e.message})"
            )
        } finally {
            pacer.sent(piece.durationMs, sentAt)
        }
        usage.addRequest(t.model, piece.durationMs, r.tokens)
        EventLog.add("תמלול קטע ${clock(piece.startMs)}–${clock(piece.endMs)}: ${r.text.length} תווים, ${r.tokens} טוקנים, סיום: ${r.finishReason.ifEmpty { "-" }}")
        if (r.complete) return listOf(Progress.Part(piece.startMs, r.text.ifBlank { "(לא זוהה דיבור בקטע הזה)" }, true))

        if (piece.durationMs > MIN_RETRY_MS && depth < MAX_DEPTH) {
            val halves = Mp3Splitter.split(piece.bytes, piece.durationMs, piece.durationMs / 2 + 1000, PIECE_BYTES)
                .map { Mp3Splitter.Piece(it.bytes, piece.startMs + it.startMs, piece.startMs + it.endMs) }
            if (halves.size > 1) return halves.flatMap { transcribeFully(t, it, depth + 1, pacer, usage, onWait) }
        }
        val note = "[⚠ חלק מהקטע ${clock(piece.startMs)}–${clock(piece.endMs)} לא תומלל (${r.finishReason}). אפשר לנסות 'תמלל מחדש'.]"
        return listOf(Progress.Part(piece.startMs, (r.text + "\n" + note).trim(), false))
    }

    /** Transcribed pieces saved so far for one recording (private file, deleted when finished). */
    private class Progress(val pieceMs: Long, var donePieces: Int, val parts: MutableList<Part>) {
        class Part(val startMs: Long, val text: String, val complete: Boolean)

        fun save(context: Context, id: Long) {
            val arr = JSONArray()
            parts.forEach { arr.put(JSONObject().put("start", it.startMs).put("text", it.text).put("complete", it.complete)) }
            val json = JSONObject().put("pieceMs", pieceMs).put("done", donePieces).put("parts", arr)
            val f = progressFile(context, id)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(f)
        }

        companion object {
            fun load(context: Context, id: Long): Progress? = runCatching {
                val o = JSONObject(progressFile(context, id).readText())
                val arr = o.getJSONArray("parts")
                val parts = MutableList(arr.length()) { i ->
                    val p = arr.getJSONObject(i)
                    Part(p.getLong("start"), p.getString("text"), p.optBoolean("complete", true))
                }
                Progress(o.getLong("pieceMs"), o.getInt("done"), parts)
            }.getOrNull()
        }
    }

    private fun progressFile(context: Context, id: Long) =
        File(File(context.filesDir, "transcripts").apply { mkdirs() }, "$id.progress.json")

    /** Plain h:mm:ss (no direction marks – this text goes into a .txt file). */
    private fun clock(ms: Long): String {
        val t = ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun set(id: Long, s: TranscribeState) = _states.update { it + (id to s) }

    /** Bytes cap per request: the limit is 20 MB after base64 encoding. */
    private const val PIECE_BYTES = 9 * 1000 * 1000

    /** A cut-off piece is re-split while it is longer than this, at most [MAX_DEPTH] times. */
    private const val MIN_RETRY_MS = 70 * 1000L

    /** Server errors on pieces longer than this are retried in halves. */
    private const val MIN_SERVER_SPLIT_MS = 150 * 1000L
    private const val MAX_DEPTH = 3
}
