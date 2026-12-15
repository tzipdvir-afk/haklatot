package com.tzipdvir.haklatot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tzipdvir.haklatot.transcribe.TranscribeState

/** "Transcription" card on the playback screen: start, progress, result or error. */
@Composable
fun TranscriptPanel(
    state: TranscribeState?,
    hasTranscript: Boolean,
    hasKey: Boolean,
    onStart: () -> Unit,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Navy.Surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("תמלול", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        when {
            state is TranscribeState.Running -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Navy.Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.size(12.dp))
                    Text(
                        when {
                            state.total == 0 -> "מתכונן…"
                            state.waiting -> "חלק ${state.part} מתוך ${state.total}: ממתין לפני השליחה (מגבלת הקצב של גוגל)…"
                            state.total == 1 -> "מתמלל… (כמה דקות)"
                            else -> "מתמלל חלק ${state.part} מתוך ${state.total}…"
                        },
                        fontSize = 16.sp,
                    )
                }
                Text("אפשר לחזור לרשימה בינתיים. עדיף לא לסגור את האפליקציה עד שהתמלול יסתיים.", fontSize = 13.sp, color = Navy.Mute)
            }
            !hasKey -> {
                Text("כדי לתמלל צריך להזין פעם אחת מפתח API של Gemini.", fontSize = 15.sp)
                OutlinedButton(onClick = onOpenSettings) { Text("להגדרות התמלול") }
            }
            hasTranscript -> {
                if (state is TranscribeState.Done) Text("✓ התמלול מוכן", fontSize = 15.sp, color = Navy.Accent, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onOpen, colors = accentButton()) { Text("הצג תמלול", fontSize = 16.sp) }
                    OutlinedButton(onClick = onStart) {
                        Text(if (state is TranscribeState.Failed && state.resumable) "המשך תמלול" else "תמלל מחדש", fontSize = 16.sp, color = Navy.Ink)
                    }
                }
                if (state is TranscribeState.Failed) Text(state.message, fontSize = 14.sp, color = Navy.Rec)
            }
            else -> {
                if (state is TranscribeState.Failed) Text(state.message, fontSize = 15.sp, color = Navy.Rec)
                Text("ההקלטה תישלח לשירות התמלול של גוגל, והטקסט יישמר בטלפון כקובץ.", fontSize = 13.sp, color = Navy.Mute)
                Button(onClick = onStart, colors = accentButton()) {
                    Text(
                        when {
                            state is TranscribeState.Failed && state.resumable -> "המשך תמלול"
                            state is TranscribeState.Failed -> "נסה שוב"
                            else -> "תמלל את ההקלטה"
                        },
                        fontSize = 16.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun accentButton() = ButtonDefaults.buttonColors(containerColor = Navy.Accent, contentColor = Navy.AccentInk)

/** Full-screen transcript: selectable text, copy and share. */
@Composable
fun TranscriptScreen(
    title: String,
    text: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
    onSummarize: (SummaryKind) -> Unit,
    onRetranscribe: () -> Unit,
) {
    var summaryMenu by remember { mutableStateOf(false) }
    var confirmRedo by remember { mutableStateOf(false) }
    if (confirmRedo) {
        AlertDialog(
            onDismissRequest = { confirmRedo = false },
            title = { Text("לתמלל מחדש?") },
            text = { Text("ההקלטה תישלח שוב לתמלול. התמלול הנוכחי יוחלף בחדש כשהוא יסתיים.") },
            confirmButton = { Button(onClick = { confirmRedo = false; onRetranscribe() }, colors = accentButton()) { Text("תמלל מחדש") } },
            dismissButton = { TextButton(onClick = { confirmRedo = false }) { Text("ביטול") } },
        )
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("→ חזרה", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy.Accent) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCopy) { Text("העתק", fontSize = 16.sp, color = Navy.Ink) }
            TextButton(onClick = onShare) { Text("שתף", fontSize = 16.sp, color = Navy.Ink) }
        }
        Text("תמלול: $title", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            Button(onClick = { summaryMenu = true }, colors = accentButton()) { Text("✨ סכם ב-Claude", fontSize = 16.sp) }
            DropdownMenu(expanded = summaryMenu, onDismissRequest = { summaryMenu = false }) {
                SummaryKind.entries.forEach { kind ->
                    DropdownMenuItem(
                        text = { Text(kind.label, fontSize = 17.sp) },
                        onClick = { summaryMenu = false; onSummarize(kind) },
                    )
                }
            }
        }
        Spacer(Modifier.size(10.dp))
        OutlinedButton(onClick = { confirmRedo = true }) { Text("תמלל מחדש", fontSize = 16.sp, color = Navy.Ink) }
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Text(text, fontSize = 17.sp, lineHeight = 27.sp)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The three summary types of the "סיכום-שיעור-מתמלול" skill in Claude. [request] starts the message sent to Claude. */
enum class SummaryKind(val label: String, val request: String) {
    GROOM("סיכום לחתן (וואטסאפ)", "סכם לחתן"),
    STUDENTS("סיכום לתלמידים (PDF)", "סכם לתלמידים"),
    TORAH("סיכום שיעור תורני", "סכם שיעור תורני"),
}
