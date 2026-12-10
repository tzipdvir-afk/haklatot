package com.tzipdvir.haklatot.transcribe

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.tzipdvir.haklatot.data.RecordingsStore
import java.io.File

/**
 * Where transcripts live:
 *  - the app's private copy (by recording id) – used to show the text and to know a recording was transcribed;
 *  - a copy as a regular .txt file in "Documents/ההקלטות שלי – תמלולים" (visible in Samsung "My Files"),
 *    named like the recording. Android does not allow text files in the Recordings folder itself.
 */
class TranscriptStore(private val context: Context) {

    private val dir = File(context.filesDir, "transcripts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("transcripts", Context.MODE_PRIVATE)

    private fun file(id: Long) = File(dir, "$id.txt")

    fun exists(id: Long) = file(id).exists()

    fun read(id: Long): String? = file(id).takeIf { it.exists() }?.readText()

    /** Saves the transcript privately and as a visible .txt file. Returns the visible file's Uri (or null). */
    fun save(id: Long, title: String, text: String): Uri? {
        file(id).writeText(text)
        return runCatching { writeVisibleCopy(id, title, text) }.getOrNull()
    }

    /** The visible .txt file (for sharing), if it still exists. */
    fun visibleUri(id: Long): Uri? {
        val uri = prefs.getString(id.toString(), null)?.let(Uri::parse) ?: return null
        val alive = runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 }
        }.getOrNull() == true
        return if (alive) uri else null
    }

    fun delete(id: Long) {
        file(id).delete()
        prefs.edit().remove(id.toString()).apply()
        // The visible copy in Documents is left for the user (it is their file now).
    }

    private fun writeVisibleCopy(id: Long, title: String, text: String): Uri? {
        val resolver = context.contentResolver
        // Re-transcribing overwrites the same visible file.
        val uri = visibleUri(id) ?: resolver.insert(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "${RecordingsStore.cleanName(title)}.txt")
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, VISIBLE_PATH)
            },
        ) ?: return null
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return null
        prefs.edit().putString(id.toString(), uri.toString()).apply()
        return uri
    }

    companion object {
        val VISIBLE_PATH = Environment.DIRECTORY_DOCUMENTS + "/ההקלטות שלי – תמלולים/"
    }
}
