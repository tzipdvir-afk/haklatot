package com.tzipdvir.haklatot.importer

import android.content.ContentUris
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.tzipdvir.haklatot.data.RecordingMeta
import com.tzipdvir.haklatot.data.RecordingMetaStore
import com.tzipdvir.haklatot.data.RecordingsStore
import com.tzipdvir.haklatot.data.Waveforms
import com.tzipdvir.haklatot.recording.Mp3Encoder
import java.io.FileOutputStream
import java.nio.ByteOrder

/** A clear Hebrew message for the user. */
class ImportException(message: String) : Exception(message)

/**
 * Turns any audio file or video (its sound track) into an MP3 like the app's own recordings:
 * mono, 16 kHz, 64 kbps. Android's decoders read the source (MP3, M4A, OGG/Opus from WhatsApp,
 * WAV, AMR, MP4 video...), the sound is mixed to mono, resampled and encoded with LAME.
 * The original file is only read, never changed.
 */
class AudioImporter(private val context: Context) {

    /** Name of the source file without its extension (e.g. "הקלטה 12" or "Screen_Recording_2026"). */
    fun displayName(uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "קובץ מיובא"
        return name.substringBeforeLast('.', name)
    }

    /**
     * Converts [uri] into a new recording in the app's folder.
     * @param onProgress percent 0..100.
     * @return the new recording's MediaStore id.
     */
    fun import(uri: Uri, title: String, onProgress: (Int) -> Unit): Long {
        val store = RecordingsStore(context)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var target: Uri? = null
        var finished = false
        try {
            try {
                extractor.setDataSource(context, uri, null)
            } catch (e: Exception) {
                throw ImportException("לא הצלחתי לפתוח את הקובץ.")
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw ImportException("אין בקובץ הזה פס קול.")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L

            val c = try {
                MediaCodec.createDecoderByType(mime).also { it.configure(inFormat, null, null, 0) }
            } catch (e: Exception) {
                throw ImportException("הטלפון לא יודע לפענח את סוג הקובץ הזה ($mime).")
            }
            codec = c
            c.start()

            target = store.createPendingNamed(title)
            val id = ContentUris.parseId(target)
            RecordingMetaStore(context).put(id, RecordingMeta(bitrateKbps = BITRATE, imported = true))

            var channels = inFormat.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var rate = inFormat.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, OUT_RATE)
            var floatPcm = false
            var resampler = Resampler(rate, OUT_RATE)

            Mp3Encoder(OUT_RATE, BITRATE).use { encoder ->
                val chunk = ShortArray(CHUNK)
                var chunkLen = 0
                val mp3 = encoder.newOutputBuffer(CHUNK)
                val wave = Waveforms.openForWrite(context, id)
                context.contentResolver.openFileDescriptor(target, "w")!!.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).use { out ->
                        fun emit(sample: Short) {
                            chunk[chunkLen++] = sample
                            if (chunkLen == CHUNK) {
                                val n = encoder.encode(chunk, chunkLen, mp3)
                                if (n > 0) out.write(mp3, 0, n)
                                var sum = 0.0
                                for (i in 0 until chunkLen) { val v = chunk[i].toDouble(); sum += v * v }
                                wave.write(Waveforms.levelByte(sum, chunkLen))
                                chunkLen = 0
                            }
                        }

                        val info = MediaCodec.BufferInfo()
                        var inputDone = false
                        var lastPercent = -1
                        var mono = FloatArray(0)
                        while (true) {
                            if (!inputDone) {
                                val i = c.dequeueInputBuffer(10_000)
                                if (i >= 0) {
                                    val buf = c.getInputBuffer(i)!!
                                    val n = extractor.readSampleData(buf, 0)
                                    if (n < 0) {
                                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputDone = true
                                    } else {
                                        c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                            val o = c.dequeueOutputBuffer(info, 10_000)
                            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                val f = c.outputFormat
                                channels = f.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                                val newRate = f.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                                if (newRate != rate) { rate = newRate; resampler = Resampler(rate, OUT_RATE) }
                                floatPcm = f.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
                            } else if (o >= 0) {
                                val b = c.getOutputBuffer(o)!!
                                b.position(info.offset)
                                b.limit(info.offset + info.size)
                                b.order(ByteOrder.LITTLE_ENDIAN)
                                // Mix all channels into one (mono) sample stream, as floats in -1..1.
                                val frames = if (floatPcm) info.size / 4 / channels else info.size / 2 / channels
                                if (mono.size < frames) mono = FloatArray(frames)
                                if (floatPcm) {
                                    val fb = b.asFloatBuffer()
                                    for (f in 0 until frames) { var s = 0f; repeat(channels) { s += fb.get() }; mono[f] = s / channels }
                                } else {
                                    val sb = b.asShortBuffer()
                                    for (f in 0 until frames) { var s = 0f; repeat(channels) { s += sb.get() / 32768f }; mono[f] = s / channels }
                                }
                                resampler.process(mono, frames) { v ->
                                    emit((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                }
                                c.releaseOutputBuffer(o, false)
                                if (durationUs > 0) {
                                    val p = (info.presentationTimeUs * 100 / durationUs).toInt().coerceIn(0, 99)
                                    if (p != lastPercent) { lastPercent = p; onProgress(p) }
                                }
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                            }
                        }
                        if (chunkLen > 0) {
                            val n = encoder.encode(chunk, chunkLen, mp3)
                            if (n > 0) out.write(mp3, 0, n)
                        }
                        val tail = encoder.flush(mp3)
                        if (tail > 0) out.write(mp3, 0, tail)
                        out.flush()
                        pfd.fileDescriptor.sync()
                    }
                }
                runCatching { wave.close() }
            }
            store.finish(target)
            finished = true
            onProgress(100)
            return id
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            // A failed import leaves nothing behind.
            if (!finished) target?.let { t ->
                runCatching { context.contentResolver.delete(t, null, null) }
                runCatching { store.forgetExtras(ContentUris.parseId(t)) }
            }
        }
    }

    private fun MediaFormat.getIntegerOr(key: String, default: Int) =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default

    /**
     * Streaming sample-rate converter. Going down (e.g. 48 kHz → 16 kHz) each output sample is the
     * average of the input samples it covers, which also filters out sounds too high to keep;
     * going up (e.g. 8 kHz → 16 kHz) samples are repeated. Plenty for speech.
     */
    private class Resampler(inRate: Int, outRate: Int) {
        private val step = inRate.toDouble() / outRate
        private var carry = FloatArray(0)
        private var pos = 0.0

        fun process(input: FloatArray, n: Int, out: (Float) -> Unit) {
            val buf = FloatArray(carry.size + n)
            carry.copyInto(buf)
            input.copyInto(buf, carry.size, 0, n)
            while (pos + step <= buf.size) {
                val a = pos.toInt()
                val b = maxOf((pos + step).toInt(), a + 1).coerceAtMost(buf.size)
                var s = 0f
                for (i in a until b) s += buf[i]
                out(s / (b - a))
                pos += step
            }
            val keep = pos.toInt().coerceAtMost(buf.size)
            carry = buf.copyOfRange(keep, buf.size)
            pos -= keep
        }
    }

    companion object {
        const val OUT_RATE = 16_000
        const val BITRATE = 64
        private const val CHUNK = OUT_RATE / 10 // 100 ms
    }
}
