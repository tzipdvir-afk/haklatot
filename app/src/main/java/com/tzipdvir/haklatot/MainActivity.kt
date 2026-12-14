package com.tzipdvir.haklatot

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import com.tzipdvir.haklatot.recording.RecorderSettings
import com.tzipdvir.haklatot.ui.PauseButton
import com.tzipdvir.haklatot.ui.NameChooser
import com.tzipdvir.haklatot.ui.SearchField
import com.tzipdvir.haklatot.ui.RenameDialog
import com.tzipdvir.haklatot.ui.DeleteDialog
import com.tzipdvir.haklatot.ui.LargeShareDialog
import com.tzipdvir.haklatot.ui.GearButton
import com.tzipdvir.haklatot.ui.ImportCard
import com.tzipdvir.haklatot.importer.ImportManager
import com.tzipdvir.haklatot.importer.ImportState
import androidx.core.content.IntentCompat
import com.tzipdvir.haklatot.ui.ListHeader
import com.tzipdvir.haklatot.ui.Navy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.activity.SystemBarStyle
import com.tzipdvir.haklatot.data.EventLog
import android.content.ClipData
import com.tzipdvir.haklatot.ui.formatSize
import androidx.activity.result.IntentSenderRequest
import android.os.Environment
import android.os.StatFs
import com.tzipdvir.haklatot.ui.SettingsScreen
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.tzipdvir.haklatot.data.Recording
import com.tzipdvir.haklatot.data.RecordingsStore
import com.tzipdvir.haklatot.recording.RecordingService
import com.tzipdvir.haklatot.recording.RecordingState
import com.tzipdvir.haklatot.ui.HaklatotTheme
import com.tzipdvir.haklatot.ui.LevelMeter
import com.tzipdvir.haklatot.ui.PlaybackScreen
import com.tzipdvir.haklatot.data.Waveforms
import com.tzipdvir.haklatot.ui.RecordButton
import com.tzipdvir.haklatot.ui.RecordRed
import com.tzipdvir.haklatot.ui.RecordingRow
import com.tzipdvir.haklatot.ui.formatDuration
import com.tzipdvir.haklatot.update.CheckResult
import com.tzipdvir.haklatot.update.DownloadState
import com.tzipdvir.haklatot.update.UpdateChecker
import com.tzipdvir.haklatot.update.UpdateInfo
import com.tzipdvir.haklatot.update.UpdateInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.ClipboardManager
import com.tzipdvir.haklatot.transcribe.TranscribeSettings
import com.tzipdvir.haklatot.transcribe.TranscribeState
import com.tzipdvir.haklatot.transcribe.TranscriptStore
import com.tzipdvir.haklatot.transcribe.TranscriptionManager
import com.tzipdvir.haklatot.ui.TranscriptPanel
import com.tzipdvir.haklatot.ui.TranscriptScreen
import com.tzipdvir.haklatot.ui.SummaryKind

class MainActivity : ComponentActivity() {

    // Updates
    private var update by mutableStateOf<UpdateInfo?>(null)
    private var download by mutableStateOf<DownloadState>(DownloadState.Idle)
    private var checkMessage by mutableStateOf<String?>(null)
    private var askInstallPermission by mutableStateOf(false)

    // Recordings
    private var recordings by mutableStateOf<List<Recording>>(emptyList())

    // Built-in player
    private var player: MediaPlayer? = null
    private var nowPlaying by mutableStateOf<Recording?>(null)
    private var isPlaying by mutableStateOf(false)
    private var playPosMs by mutableStateOf(0L)
    private var playDurMs by mutableStateOf(0L)
    private var playSpeed by mutableStateOf(1f)
    private var waveform by mutableStateOf<ByteArray?>(null)
    private var infoMessage by mutableStateOf<String?>(null)
    private var askMicPermission by mutableStateOf(false)
    private var confirmCrash by mutableStateOf(false)

    // Names, search, list management
    private var nameType by mutableStateOf<String?>(null)
    private var customName by mutableStateOf("")
    private var query by mutableStateOf("")
    private var freeBytes by mutableStateOf<Long?>(null)
    private var renameTarget by mutableStateOf<Recording?>(null)
    private var deleteTarget by mutableStateOf<Recording?>(null)
    private var shareTarget by mutableStateOf<Recording?>(null)

    // Settings
    private var showSettings by mutableStateOf(false)
    private var bitrate by mutableStateOf(RecorderSettings.DEFAULT_BITRATE)
    private var autoStop by mutableStateOf(true)
    private var batteryOk by mutableStateOf(true)
    private var askBattery by mutableStateOf(false)

    // Transcription
    private var apiKeyTail by mutableStateOf<String?>(null)
    private var vocabText by mutableStateOf("")
    private var transcribedIds by mutableStateOf<Set<Long>>(emptySet())
    private var transcriptView by mutableStateOf<Recording?>(null)
    private var transcriptText by mutableStateOf("")
    private lateinit var transcribeSettings: TranscribeSettings
    private lateinit var transcripts: TranscriptStore

    private lateinit var installer: UpdateInstaller
    private lateinit var store: RecordingsStore
    private lateinit var settings: RecorderSettings

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) {
            startRecording()
        } else {
            infoMessage = "בלי הרשאת מיקרופון אי אפשר להקליט. אפשר לאשר אותה בהגדרות הטלפון ← אפליקציות ← ההקלטות שלי ← הרשאות."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installer = UpdateInstaller(applicationContext)
        store = RecordingsStore(applicationContext)
        settings = RecorderSettings(applicationContext)
        transcribeSettings = TranscribeSettings(applicationContext)
        transcripts = TranscriptStore(applicationContext)
        apiKeyTail = transcribeSettings.apiKey.takeIf { it.isNotBlank() }?.takeLast(4)
        vocabText = transcribeSettings.vocabularyText
        bitrate = settings.bitrateKbps
        autoStop = settings.autoStopOnSilence
        playSpeed = getSharedPreferences("player", MODE_PRIVATE).getFloat("speed", 1f)

        // A recording that was cut off (crash, phone restart, forced stop) is closed and kept.
        if (savedInstanceState == null) handleSharedFile(intent)

        // (Not while an import is writing its file – that file is "unfinished" on purpose.)
        if (!RecordingState.status.value.recording && !ImportManager.busy) {
            lifecycleScope.launch {
                val n = withContext(Dispatchers.IO) { runCatching { store.recoverUnfinished() }.getOrDefault(0) }
                if (n > 0) {
                    EventLog.add("שוחזרו $n הקלטות שנקטעו (קריסה / כיבוי / סגירה בכוח)")
                    infoMessage = "הקלטה שנקטעה באמצע נשמרה עד נקודת העצירה. היא מסומנת ברשימה."
                }
                refreshList()
            }
        }

        // Always-dark design: light status-bar icons on the navy background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            HaklatotTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LaunchedEffect(isPlaying) {
                        while (isPlaying) {
                            player?.let { playPosMs = it.currentPosition.toLong() }
                            delay(200)
                        }
                    }
                    val open = nowPlaying
                    val shownTranscript = transcriptView
                    if (shownTranscript != null) {
                        BackHandler { transcriptView = null }
                        Column(Modifier.safeDrawingPadding()) {
                            TranscriptScreen(
                                title = shownTranscript.title,
                                text = transcriptText,
                                onCopy = { copyTranscript() },
                                onShare = { shareTranscript(shownTranscript) },
                                onBack = { transcriptView = null },
                                onSummarize = { summarizeWithClaude(shownTranscript, it) },
                                onRetranscribe = {
                                    transcriptView = null
                                    startTranscription(shownTranscript)
                                    infoMessage = "התמלול של \"${shownTranscript.title}\" מתחיל מחדש. ההתקדמות מוצגת במסך ההשמעה של ההקלטה."
                                },
                            )
                        }
                    } else if (open != null) {
                        BackHandler { closePlayer() }
                        Column(Modifier.safeDrawingPadding()) {
                            PlaybackScreen(
                                rec = open,
                                waveform = waveform,
                                isPlaying = isPlaying,
                                positionMs = playPosMs,
                                durationMs = playDurMs,
                                speed = playSpeed,
                                onPlayPause = { togglePlay() },
                                onSeek = { seekTo(it) },
                                onSkip = { seekTo(playPosMs + it) },
                                onSpeed = { setSpeed(it) },
                                onShare = { requestShare(open) },
                                onRename = { renameTarget = open },
                                onDelete = { deleteTarget = open },
                                onBack = { closePlayer() },
                                transcriptPanel = {
                                    val tStates by TranscriptionManager.states.collectAsState()
                                    val tState = tStates[open.id]
                                    LaunchedEffect(tState) { if (tState is TranscribeState.Done) refreshTranscribed() }
                                    TranscriptPanel(
                                        state = tStates[open.id],
                                        hasTranscript = open.id in transcribedIds,
                                        hasKey = apiKeyTail != null,
                                        onStart = { startTranscription(open) },
                                        onOpen = { openTranscript(open) },
                                        onOpenSettings = { closePlayer(); showSettings = true },
                                    )
                                },
                            )
                        }
                        ManageDialogs()
                    } else if (showSettings) {
                        BackHandler { showSettings = false }
                        val status by RecordingState.status.collectAsState()
                        Column(Modifier.safeDrawingPadding()) {
                            SettingsScreen(
                                bitrate = bitrate,
                                autoStop = autoStop,
                                recording = status.recording,
                                batteryOk = batteryOk,
                                onBitrate = { bitrate = it; settings.bitrateKbps = it },
                                onAutoStop = { autoStop = it; settings.autoStopOnSilence = it },
                                onBatteryRequest = { requestBatteryExemption() },
                                onOpenAppSettings = { openAppSettings() },
                                onShareLog = { shareLog() },
                                onBack = { showSettings = false },
                                keyTail = apiKeyTail,
                                vocabulary = vocabText,
                                onSaveKey = {
                                    transcribeSettings.apiKey = it
                                    apiKeyTail = it.trim().takeLast(4)
                                    EventLog.add("נשמר מפתח API לתמלול")
                                },
                                onClearKey = { transcribeSettings.apiKey = ""; apiKeyTail = null },
                                onVocabulary = { vocabText = it; transcribeSettings.vocabularyText = it },
                                onResetVocabulary = {
                                    vocabText = TranscribeSettings.DEFAULT_VOCABULARY.joinToString("\n")
                                    transcribeSettings.vocabularyText = vocabText
                                },
                            )
                        }
                    } else {
                        HomeScreen()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batteryOk = isBatteryOk()
        checkForUpdate(force = false)
        refreshList()
    }

    private fun refreshList() {
        lifecycleScope.launch {
            recordings = withContext(Dispatchers.IO) { runCatching { store.list() }.getOrDefault(recordings) }
            refreshTranscribed()
            // Keep the open playback screen in sync (e.g. after renaming).
            nowPlaying?.let { cur -> recordings.firstOrNull { it.id == cur.id }?.let { nowPlaying = it } }
            freeBytes = withContext(Dispatchers.IO) {
                runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrNull()
            }
        }
    }

    // ---------- transcription ----------

    private fun refreshTranscribed() {
        val list = recordings
        lifecycleScope.launch {
            transcribedIds = withContext(Dispatchers.IO) { list.filter { transcripts.exists(it.id) }.map { it.id }.toSet() }
        }
    }

    private fun startTranscription(rec: Recording) {
        if (apiKeyTail == null) {
            infoMessage = "כדי לתמלל צריך להזין פעם אחת מפתח API: הגדרות (גלגל השיניים) ← תמלול."
            return
        }
        TranscriptionManager.start(applicationContext, rec)
    }

    /** From the list menu: show the transcript if there is one, otherwise start transcribing. */
    private fun transcribeFromList(rec: Recording) {
        when {
            TranscriptionManager.isRunning(rec.id) -> infoMessage = "התמלול של ההקלטה הזו כבר רץ."
            rec.id in transcribedIds -> openTranscript(rec)
            else -> {
                startTranscription(rec)
                if (apiKeyTail != null) infoMessage = "התמלול התחיל. ההתקדמות מופיעה ברשימה, מתחת לשם ההקלטה."
            }
        }
    }

    private fun openTranscript(rec: Recording) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { transcripts.read(rec.id) }
            if (text == null) {
                infoMessage = "לא מצאתי את קובץ התמלול."
                refreshTranscribed()
            } else {
                transcriptText = text
                closePlayer()
                transcriptView = rec
            }
        }
    }

    private fun copyTranscript() {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("תמלול", transcriptText))
    }

    /** Shares the .txt file (WhatsApp etc. send it as a document); falls back to plain text. */
    private fun shareTranscript(rec: Recording) {
        val uri = transcripts.visibleUri(rec.id)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "תמלול: ${rec.title}")
        if (uri != null) {
            send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(rec.title, uri)
        } else {
            send.putExtra(Intent.EXTRA_TEXT, transcriptText)
        }
        runCatching { startActivity(Intent.createChooser(send, "שיתוף התמלול")) }
    }

    /**
     * Sends the transcript to the Claude app with a request that starts the matching summary skill.
     * If the Claude app is not installed, Android's share sheet opens instead.
     */
    private fun summarizeWithClaude(rec: Recording, kind: SummaryKind) {
        val message = kind.request + " – לפי הסקיל \"סיכום-שיעור-מתמלול\".\n" +
            "שם ההקלטה: ${rec.title}\n\n" + transcriptText
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, message)
            .putExtra(Intent.EXTRA_SUBJECT, "${kind.label}: ${rec.title}")
        val direct = Intent(send).setPackage(CLAUDE_PACKAGE)
        val ok = runCatching { startActivity(direct) }.isSuccess
        if (!ok) runCatching { startActivity(Intent.createChooser(send, "שלח לסיכום")) }
            .onFailure { infoMessage = "לא נמצאה אפליקציה לשליחה." }
    }

    private fun startRecording() {
        val name = customName.trim().ifBlank { nameType ?: "" }
        RecordingService.start(this, name)
        customName = ""
        nameType = null
    }

    // ---------- import ----------

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { startImport(it) }
    }

    private fun pickImportFile() {
        runCatching { importPicker.launch(arrayOf("audio/*", "video/*")) }
            .onFailure { infoMessage = "לא נמצא בטלפון בוחר קבצים." }
    }

    private fun startImport(uri: Uri) {
        if (!ImportManager.start(applicationContext, uri)) {
            infoMessage = "ייבוא אחר עדיין רץ. אפשר לייבא את הקובץ הבא כשהוא יסתיים."
        }
    }

    /** A file shared to the app from WhatsApp, My Files, Drive, etc. */
    private fun handleSharedFile(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        setIntent(Intent(this, MainActivity::class.java)) // don't import again after rotation
        if (uri == null) {
            infoMessage = "לא התקבל קובץ לייבוא."
            return
        }
        closePlayer()
        transcriptView = null
        showSettings = false
        startImport(uri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSharedFile(intent)
    }

    // ---------- share ----------

    private fun requestShare(rec: Recording) {
        val skipNote = getSharedPreferences("player", MODE_PRIVATE).getBoolean("skip_large_note", false)
        if (rec.sizeBytes > LARGE_FILE_BYTES && !skipNote) shareTarget = rec else share(rec)
    }

    /** Opens Android's share sheet with the original file (no copy; temporary read access only). */
    private fun share(rec: Recording) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("audio/mpeg")
            .putExtra(Intent.EXTRA_STREAM, rec.uri)
            .putExtra(Intent.EXTRA_SUBJECT, rec.title)
            .putExtra(Intent.EXTRA_TITLE, rec.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(rec.title, rec.uri)
        runCatching { startActivity(Intent.createChooser(send, "שיתוף: ${rec.title}")) }
            .onFailure { infoMessage = "לא נמצאה אפליקציה לשיתוף." }
    }

    /** Sends the diagnostic diary as plain text (times and events only). */
    private fun shareLog() {
        val header = "יומן אירועים – ההקלטות שלי ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, אנדרואיד ${Build.VERSION.RELEASE}\n\n"
        val body = EventLog.read().lines().takeLast(400).joinToString("\n")
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "יומן אירועים – ההקלטות שלי")
            .putExtra(Intent.EXTRA_TEXT, header + body.ifBlank { "(היומן ריק)" })
        runCatching { startActivity(Intent.createChooser(send, "שליחת היומן")) }
    }

    // ---------- rename / delete ----------

    /** Runs after the user approves Android's consent dialog (only needed for files the app no longer "owns"). */
    private var afterConsent: (() -> Unit)? = null

    private val consentLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val action = afterConsent
        afterConsent = null
        if (r.resultCode == RESULT_OK) action?.invoke()
    }

    private fun askConsent(pending: android.app.PendingIntent?, then: () -> Unit) {
        if (pending == null) {
            infoMessage = "אנדרואיד לא מאפשר את הפעולה על הקובץ הזה."
            return
        }
        afterConsent = then
        consentLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
    }

    private fun doRename(rec: Recording, newTitle: String) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.rename(rec, newTitle) } }
            val error = result.exceptionOrNull()
            when {
                error is SecurityException -> askConsent(store.writeConsentRequest(rec)) { doRename(rec, newTitle) }
                error != null || result.getOrNull() != true -> infoMessage = "לא הצלחתי לשנות את השם."
                else -> refreshList()
            }
        }
    }

    private fun doDelete(rec: Recording) {
        if (nowPlaying?.id == rec.id) closePlayer()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.delete(rec) } }
            val error = result.exceptionOrNull()
            when {
                // The system dialog itself deletes the file when the user approves.
                error is SecurityException -> askConsent(store.deleteConsentRequest(rec)) {
                    store.forgetExtras(rec.id); refreshList()
                }
                error != null || result.getOrNull() != true -> infoMessage = "לא הצלחתי למחוק את ההקלטה."
                else -> refreshList()
            }
        }
    }

    private fun hasMic() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------- settings & battery ----------

    private fun isBatteryOk() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife") // a personal recorder that must keep running for hours; user confirms
    private fun requestBatteryExemption() {
        settings.batteryExplained = true
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        }.onFailure { openAppSettings() }
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun onRecordPressed(recording: Boolean) {
        infoMessage = null
        if (recording) {
            RecordingService.stop(this)
        } else if (!batteryOk && !settings.batteryExplained) {
            askBattery = true
        } else if (hasMic()) {
            closePlayer()
            requestNotificationsIfNeeded()
            startRecording()
        } else {
            askMicPermission = true
        }
    }

    private fun askForPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms += Manifest.permission.POST_NOTIFICATIONS
        permissionRequest.launch(perms.toTypedArray())
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // ---------- built-in player ----------

    private fun play(rec: Recording) {
        if (RecordingState.status.value.recording) {
            infoMessage = "אפשר להאזין אחרי שההקלטה תסתיים."
            return
        }
        closePlayer()
        nowPlaying = rec
        playPosMs = 0
        playDurMs = rec.durationMs
        waveform = null
        lifecycleScope.launch {
            val w = withContext(Dispatchers.Default) { runCatching { Waveforms.load(applicationContext, rec) }.getOrNull() }
            if (nowPlaying?.id == rec.id) waveform = w ?: ByteArray(0)
        }
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setOnPreparedListener {
                if (it.duration > 0) playDurMs = it.duration.toLong()
                // Continue where the user stopped last time (unless that was the very end).
                val saved = positions.getLong(rec.id.toString(), 0L)
                if (saved in 1 until playDurMs - 3000) {
                    it.seekTo(saved.toInt()); playPosMs = saved
                }
                startPlayback(it)
            }
            setOnCompletionListener { this@MainActivity.isPlaying = false; playPosMs = playDurMs }
            setOnErrorListener { _, _, _ ->
                infoMessage = "לא הצלחתי לנגן את ההקלטה."
                closePlayer()
                true
            }
            try {
                setDataSource(applicationContext, rec.uri)
                prepareAsync()
            } catch (e: Exception) {
                infoMessage = "לא הצלחתי לפתוח את ההקלטה."
                closePlayer()
            }
        }
    }

    /** Starts playing at the chosen speed (pitch stays natural). */
    private fun startPlayback(p: MediaPlayer) {
        if (playSpeed != 1f) {
            // Setting the speed also starts playback.
            runCatching { p.playbackParams = p.playbackParams.setSpeed(playSpeed).setPitch(1f) }
                .onFailure { p.start() }
        } else {
            p.start()
        }
        isPlaying = true
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause(); isPlaying = false
            savePosition()
        } else {
            if (playPosMs >= playDurMs - 300) { p.seekTo(0); playPosMs = 0 }
            startPlayback(p)
        }
    }

    private fun setSpeed(s: Float) {
        playSpeed = s
        getSharedPreferences("player", MODE_PRIVATE).edit().putFloat("speed", s).apply()
        val p = player ?: return
        if (p.isPlaying) runCatching { p.playbackParams = p.playbackParams.setSpeed(s).setPitch(1f) }
    }

    private val positions by lazy { getSharedPreferences("positions", MODE_PRIVATE) }

    private fun savePosition() {
        val rec = nowPlaying ?: return
        val pos = player?.currentPosition?.toLong() ?: playPosMs
        positions.edit().putLong(rec.id.toString(), if (pos >= playDurMs - 3000) 0L else pos).apply()
    }

    private fun seekTo(ms: Long) {
        val p = player ?: return
        val target = ms.coerceIn(0, playDurMs)
        p.seekTo(target.toInt())
        playPosMs = target
    }

    private fun closePlayer() {
        if (player != null) savePosition()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        nowPlaying = null
        isPlaying = false
        waveform = null
    }

    override fun onStop() {
        super.onStop()
        player?.let { if (it.isPlaying) { it.pause(); isPlaying = false } }
        savePosition()
    }

    override fun onDestroy() {
        closePlayer()
        super.onDestroy()
    }

    // ---------- updates ----------

    private fun checkForUpdate(force: Boolean) {
        lifecycleScope.launch {
            if (force) checkMessage = "בודק…"
            when (val r = UpdateChecker.check(applicationContext, force)) {
                is CheckResult.Available -> { update = r.info; checkMessage = null }
                CheckResult.UpToDate -> { update = null; if (force) checkMessage = "יש לך את הגרסה האחרונה" }
                CheckResult.Failed -> if (force) checkMessage = "אין חיבור לאינטרנט, נסה שוב מאוחר יותר"
            }
        }
    }

    private fun startUpdate(info: UpdateInfo) {
        if (RecordingState.status.value.recording) return
        if (!installer.canInstall()) {
            askInstallPermission = true
            return
        }
        lifecycleScope.launch {
            installer.downloadAndInstall(info) { download = it }
        }
    }

    // ---------- screen ----------

    @Composable
    private fun ManageDialogs() {
        renameTarget?.let { rec ->
            RenameDialog(rec, onConfirm = { renameTarget = null; doRename(rec, it) }, onDismiss = { renameTarget = null })
        }
        deleteTarget?.let { rec ->
            DeleteDialog(rec, onConfirm = { deleteTarget = null; doDelete(rec) }, onDismiss = { deleteTarget = null })
        }
        shareTarget?.let { rec ->
            LargeShareDialog(
                rec,
                onShare = { dontAsk ->
                    if (dontAsk) getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean("skip_large_note", true).apply()
                    shareTarget = null
                    share(rec)
                },
                onDismiss = { shareTarget = null },
            )
        }
    }

    @Composable
    private fun HomeScreen() {
        val status by RecordingState.status.collectAsState()
        val tStates by TranscriptionManager.states.collectAsState()
        // When a transcription finishes, mark it in the list.
        LaunchedEffect(tStates.values.count { it is TranscribeState.Done }) { refreshTranscribed() }

        LaunchedEffect(status.savedCount) { if (status.savedCount > 0) refreshList() }
        LaunchedEffect(status.endMessage) { status.endMessage?.let { infoMessage = it } }
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LazyColumn(
            Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(8.dp))
                    update?.let { UpdateBanner(it, status.recording) }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "ההקלטות שלי",
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.weight(1f),
                        )
                        GearButton { showSettings = true }
                    }
                    if (!batteryOk && !status.recording) {
                        Card(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        ) {
                            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("כדי שהקלטות ארוכות לא ייעצרו – מומלץ לאשר פעולה ברקע.", fontSize = 14.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = { requestBatteryExemption() }) { Text("אשר") }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        formatDuration(status.elapsedMs),
                        fontSize = 62.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (status.recording && !status.paused) RecordRed else MaterialTheme.colorScheme.onBackground,
                    )
                    val stateLine = when {
                        !status.recording -> null
                        status.paused -> "ההקלטה מושהית · ${status.name}"
                        status.silencedByCall -> "המיקרופון מושתק בגלל שיחה – ההקלטה תמשיך אוטומטית אחריה"
                        else -> "מקליט · ${status.name}"
                    }
                    Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (status.recording && !status.paused) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(RecordRed))
                            Spacer(Modifier.width(8.dp))
                        }
                        stateLine?.let { Text(it, fontSize = 16.sp, color = Navy.Mute, textAlign = TextAlign.Center) }
                    }
                    LevelMeter(status.levels, status.recording && !status.paused, Modifier.padding(vertical = 8.dp))
                    if (status.silenceWarning) {
                        Card(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("לא נקלט קול 5 דקות. ההקלטה תיעצר ותישמר בעוד דקה.", fontSize = 16.sp, textAlign = TextAlign.Center)
                                Button(onClick = { RecordingService.keepGoing(this@MainActivity) }) { Text("המשך להקליט") }
                            }
                        }
                    }
                    status.warning?.let { if (status.recording) Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
                    if (!status.recording) {
                        NameChooser(nameType, customName, onType = { nameType = it }, onCustomName = { customName = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    RecordButton(status.recording) { onRecordPressed(status.recording) }
                    if (status.recording) {
                        Spacer(Modifier.height(12.dp))
                        PauseButton(status.paused) {
                            if (status.paused) RecordingService.resume(this@MainActivity) else RecordingService.pause(this@MainActivity)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (status.recording) {
                        TextButton(onClick = { confirmCrash = true }) {
                            Text("סימולציית קריסה (בדיקה)", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    infoMessage?.let {
                        Card(
                            Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        ) {
                            Text(it, Modifier.padding(14.dp), fontSize = 16.sp, textAlign = TextAlign.Start)
                        }
                    }
                    val imp by ImportManager.state.collectAsState()
                    LaunchedEffect(imp) { if (imp is ImportState.Done) refreshList() }
                    imp?.let { ImportCard(it) { ImportManager.dismiss() } }
                    ListHeader(recordings.size, recordings.sumOf { it.sizeBytes }, freeBytes) { pickImportFile() }
                    if (recordings.size > 3) SearchField(query) { query = it }
                    Spacer(Modifier.height(4.dp))
                }
            }

            val shown = if (query.isBlank()) recordings
            else recordings.filter { it.title.contains(query.trim(), ignoreCase = true) }
            if (query.isNotBlank() && shown.isEmpty()) {
                item { Text("לא נמצאו הקלטות בשם הזה", fontSize = 16.sp, modifier = Modifier.padding(12.dp)) }
            }
            items(shown, key = { it.id }) { rec ->
                val t = tStates[rec.id]
                RecordingRow(
                    rec,
                    onClick = { play(rec) },
                    onShare = { requestShare(rec) },
                    onRename = { renameTarget = rec },
                    onDelete = { deleteTarget = rec },
                    transcriptLabel = when {
                        t is TranscribeState.Running -> if (t.total > 1) "מתמלל… חלק ${t.part} מתוך ${t.total}" else "מתמלל…"
                        t is TranscribeState.Failed -> "התמלול נכשל – פתח את ההקלטה לפרטים"
                        rec.id in transcribedIds -> "📝 יש תמלול"
                        else -> null
                    },
                    onTranscribe = { transcribeFromList(rec) },
                )
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 18.dp)) {
                    Text(
                        "גרסה ${BuildConfig.VERSION_NAME}",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                    )
                    TextButton(onClick = { checkForUpdate(force = true) }) { Text("בדוק עדכונים", fontSize = 16.sp) }
                    checkMessage?.let { Text(it, fontSize = 14.sp) }
                }
            }
        }
        }

        ManageDialogs()

        if (askBattery) {
            AlertDialog(
                onDismissRequest = { askBattery = false },
                title = { Text("לפני ההקלטה הראשונה") },
                text = {
                    Text(
                        "טלפונים של סמסונג חוסכים סוללה בכך שהם עוצרים אפליקציות שפועלות ברקע – " +
                            "וזה עלול לעצור הקלטה ארוכה כשהמסך כבוי.\n\n" +
                            "כדי למנוע את זה, אשר לאפליקציה לפעול ברקע. בחלון שייפתח לחץ \"אפשר\".\n\n" +
                            "אחר כך לחץ שוב \"הקלט\"."
                    )
                },
                confirmButton = {
                    Button(onClick = { askBattery = false; requestBatteryExemption() }) { Text("אשר עכשיו") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        askBattery = false
                        settings.batteryExplained = true
                        onRecordPressed(false)
                    }) { Text("לא עכשיו, הקלט") }
                },
            )
        }

        if (askMicPermission) {
            AlertDialog(
                onDismissRequest = { askMicPermission = false },
                title = { Text("גישה למיקרופון") },
                text = {
                    Text(
                        "כדי להקליט, האפליקציה צריכה גישה למיקרופון. " +
                            "היא תבקש גם אישור להציג התראה – כך תראה שההקלטה פועלת ותוכל לעצור אותה גם כשהמסך כבוי.\n\n" +
                            "ההקלטות נשמרות רק בטלפון שלך."
                    )
                },
                confirmButton = {
                    Button(onClick = { askMicPermission = false; askForPermissions() }) { Text("המשך") }
                },
                dismissButton = { TextButton(onClick = { askMicPermission = false }) { Text("ביטול") } },
            )
        }

        if (confirmCrash) {
            AlertDialog(
                onDismissRequest = { confirmCrash = false },
                title = { Text("סימולציית קריסה") },
                text = {
                    Text(
                        "האפליקציה תיסגר מיד, כאילו קרסה, באמצע ההקלטה.\n\n" +
                            "אחר כך פתח אותה שוב: ההקלטה אמורה להופיע ברשימה עם הסימון \"שוחזרה אחרי קריסה\", " +
                            "ולהישמע עד הרגע הזה."
                    )
                },
                confirmButton = {
                    Button(onClick = { Process.killProcess(Process.myPid()) }) { Text("סגור בכוח") }
                },
                dismissButton = { TextButton(onClick = { confirmCrash = false }) { Text("ביטול") } },
            )
        }

        if (askInstallPermission) {
            AlertDialog(
                onDismissRequest = { askInstallPermission = false },
                title = { Text("אישור חד-פעמי") },
                text = {
                    Text(
                        "כדי שהאפליקציה תוכל לעדכן את עצמה, אנדרואיד מבקש לאשר לה \"התקנת אפליקציות לא מוכרות\".\n\n" +
                            "במסך שייפתח – הפעל את המתג, חזור לכאן ולחץ שוב \"עדכן עכשיו\"."
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        askInstallPermission = false
                        installer.openInstallPermissionSettings()
                    }) { Text("פתח הגדרות") }
                },
                dismissButton = { TextButton(onClick = { askInstallPermission = false }) { Text("לא עכשיו") } },
            )
        }
    }

    @Composable
    private fun UpdateBanner(info: UpdateInfo, recording: Boolean) {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("גרסה ${info.versionName} מוכנה", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (info.notes.isNotBlank()) Text(info.notes, fontSize = 16.sp)
                if (recording) {
                    Text("אפשר לעדכן אחרי שההקלטה תסתיים.", fontSize = 16.sp)
                } else when (val d = download) {
                    is DownloadState.Downloading -> {
                        Text("מוריד… ${d.percent}%", fontSize = 16.sp)
                        LinearProgressIndicator(progress = { d.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    DownloadState.Failed -> {
                        Text("ההורדה לא הצליחה. אפשר להוריד מדף ההורדה בדפדפן.", fontSize = 16.sp)
                        Button(onClick = { installer.openDownloadPage() }) { Text("פתח דף הורדה") }
                        TextButton(onClick = { download = DownloadState.Idle; startUpdate(info) }) { Text("נסה שוב") }
                    }
                    DownloadState.Idle -> {
                        Button(onClick = { startUpdate(info) }) { Text("עדכן עכשיו", fontSize = 17.sp) }
                    }
                }
            }
        }
    }

    private companion object {
        /** Gmail's attachment limit. */
        const val LARGE_FILE_BYTES = 25L * 1000 * 1000

        /** The Claude app for Android. */
        const val CLAUDE_PACKAGE = "com.anthropic.claude"
    }
}
