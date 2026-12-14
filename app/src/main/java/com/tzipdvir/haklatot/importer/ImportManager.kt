package com.tzipdvir.haklatot.importer

import android.content.Context
import android.net.Uri
import com.tzipdvir.haklatot.data.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Progress of importing one file. */
sealed class ImportState {
    abstract val name: String
    data class Running(override val name: String, val percent: Int) : ImportState()
    data class Done(override val name: String, val id: Long) : ImportState()
    data class Failed(override val name: String, val message: String) : ImportState()
}

/** Runs one import at a time in the background, so leaving the screen does not stop it. */
object ImportManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<ImportState?>(null)
    val state: StateFlow<ImportState?> = _state

    val busy get() = _state.value is ImportState.Running

    /** @return false if another import is still running. */
    fun start(context: Context, uri: Uri): Boolean {
        if (busy) return false
        val app = context.applicationContext
        val importer = AudioImporter(app)
        val name = importer.displayName(uri)
        _state.value = ImportState.Running(name, 0)
        scope.launch {
            val started = System.currentTimeMillis()
            EventLog.add("ייבוא התחיל")
            _state.value = try {
                val id = importer.import(uri, name) { p -> _state.value = ImportState.Running(name, p) }
                EventLog.add("ייבוא הסתיים (${(System.currentTimeMillis() - started) / 1000} שניות)")
                ImportState.Done(name, id)
            } catch (e: ImportException) {
                EventLog.add("ייבוא נכשל: ${e.message}")
                ImportState.Failed(name, e.message ?: "הייבוא לא הצליח.")
            } catch (e: SecurityException) {
                EventLog.add("ייבוא נכשל: אין הרשאה לקרוא את הקובץ")
                ImportState.Failed(name, "אין הרשאה לקרוא את הקובץ. נסה לשתף אותו שוב.")
            } catch (e: Exception) {
                EventLog.add("ייבוא נכשל: ${e.javaClass.simpleName}: ${e.message}")
                ImportState.Failed(name, "הייבוא לא הצליח (${e.javaClass.simpleName}).")
            }
        }
        return true
    }

    fun dismiss() {
        if (!busy) _state.value = null
    }
}
