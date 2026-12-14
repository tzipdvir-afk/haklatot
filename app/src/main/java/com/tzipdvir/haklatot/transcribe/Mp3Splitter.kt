package com.tzipdvir.haklatot.transcribe

/**
 * Cuts an MP3 into pieces at frame boundaries, so every piece is a valid MP3 on its own.
 * Needed because Gemini accepts up to one hour per request, a request has a size limit,
 * and very long audio tends to lose parts of the text.
 */
object Mp3Splitter {

    /** One piece of the recording and the times (ms) where it starts and ends. */
    class Piece(val bytes: ByteArray, val startMs: Long, val endMs: Long) {
        val durationMs get() = endMs - startMs
    }

    /**
     * @param durationMs total length of the recording (used to convert bytes to time).
     * @param maxPieceMs longest piece in time; @param maxPieceBytes largest piece in bytes.
     */
    fun split(data: ByteArray, durationMs: Long, maxPieceMs: Long, maxPieceBytes: Int): List<Piece> {
        if (data.isEmpty()) return emptyList()
        val bytesPerMs = data.size.toDouble() / durationMs.coerceAtLeast(1)
        val target = minOf(maxPieceBytes.toLong(), (maxPieceMs * bytesPerMs).toLong()).toInt().coerceAtLeast(64 * 1024)
        if (data.size <= target) return listOf(Piece(data, 0, durationMs))

        val pieces = mutableListOf<Piece>()
        var start = firstFrame(data, 0) ?: 0
        while (start < data.size) {
            var end = if (data.size - start <= target) data.size else (firstFrame(data, start + target) ?: data.size)
            // Avoid a tiny last piece (under a minute): merge it into this one if the size allows.
            if (end < data.size && (data.size - end) < (60_000 * bytesPerMs) && (data.size - start) <= maxPieceBytes) end = data.size
            pieces += Piece(data.copyOfRange(start, end), (start / bytesPerMs).toLong(), (end / bytesPerMs).toLong())
            start = end
        }
        return pieces
    }

    /** Position of the next MPEG audio frame header at or after [from], or null. */
    private fun firstFrame(d: ByteArray, from: Int): Int? {
        var i = from
        while (i + 3 < d.size) {
            if ((d[i].toInt() and 0xFF) == 0xFF && looksLikeHeader(d, i)) return i
            i++
        }
        return null
    }

    private fun looksLikeHeader(d: ByteArray, i: Int): Boolean {
        val b1 = d[i + 1].toInt() and 0xFF
        val b2 = d[i + 2].toInt() and 0xFF
        if (b1 and 0xE0 != 0xE0) return false              // frame sync (11 bits)
        if ((b1 shr 3) and 0x03 == 0x01) return false       // reserved MPEG version
        if ((b1 shr 1) and 0x03 == 0x00) return false       // reserved layer
        val bitrateIndex = b2 shr 4
        if (bitrateIndex == 0x0F || bitrateIndex == 0) return false
        if ((b2 shr 2) and 0x03 == 0x03) return false       // reserved sample rate
        return true
    }
}
