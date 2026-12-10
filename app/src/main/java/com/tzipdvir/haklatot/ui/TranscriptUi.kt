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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
                        if (state.total <= 1) "מתמלל… (כמה דקות)" else "מתמלל חלק ${state.part} מתוך ${state.total}…",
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
                    TextButton(onClick = onStart) { Text("תמלל מחדש", color = Navy.Mute) }
                }
                if (state is TranscribeState.Failed) Text(state.message, fontSize = 14.sp, color = Navy.Rec)
            }
            else -> {
                if (state is TranscribeState.Failed) Text(state.message, fontSize = 15.sp, color = Navy.Rec)
                Text("ההקלטה תישלח לשירות התמלול של גוגל, והטקסט יישמר בטלפון כקובץ.", fontSize = 13.sp, color = Navy.Mute)
                Button(onClick = onStart, colors = accentButton()) {
                    Text(if (state is TranscribeState.Failed) "נסה שוב" else "תמלל את ההקלטה", fontSize = 16.sp)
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
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("→ חזרה", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy.Accent) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCopy) { Text("העתק", fontSize = 16.sp, color = Navy.Ink) }
            TextButton(onClick = onShare) { Text("שתף", fontSize = 16.sp, color = Navy.Ink) }
        }
        Text("תמלול: $title", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(vertical = 6.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Text(text, fontSize = 17.sp, lineHeight = 27.sp)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
