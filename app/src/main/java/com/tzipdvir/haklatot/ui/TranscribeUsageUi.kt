package com.tzipdvir.haklatot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tzipdvir.haklatot.transcribe.ModelLimits
import com.tzipdvir.haklatot.transcribe.Models
import com.tzipdvir.haklatot.transcribe.TranscribeSettings
import com.tzipdvir.haklatot.transcribe.UsageCounter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings ← Transcription: which model is used, and today's usage against Google's daily limit. */
@Composable
fun TranscribeModelAndUsage() {
    val context = LocalContext.current
    val settings = remember { TranscribeSettings(context) }
    val usage = remember { UsageCounter(context) }
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf(Models.cached(context)) }
    var choice by remember { mutableStateOf(settings.model) }
    var refreshing by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    val active = Models.choose(available, choice)
    val limits = ModelLimits.of(active)

    Text("מודל תמלול", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    val options = listOf("") + (available + listOfNotNull(choice.ifBlank { null })).distinct()
    options.forEach { m ->
        Row(
            Modifier.fillMaxWidth().selectable(selected = m == choice) { choice = m; settings.model = m }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = m == choice, onClick = null)
            Text(
                if (m.isBlank()) "אוטומטי (מומלץ) – כרגע: $active" else m,
                fontSize = 15.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
    if (available.isEmpty()) {
        Text("רשימת המודלים עוד לא נטענה מגוגל.", fontSize = 13.sp, color = Navy.Mute)
    }
    TextButton(
        enabled = settings.hasKey && !refreshing,
        onClick = {
            refreshing = true
            scope.launch {
                available = withContext(Dispatchers.IO) { Models.refresh(context, settings.apiKey, force = true) }
                refreshing = false
            }
        },
    ) { Text(if (refreshing) "בודק מול גוגל…" else "רענן את רשימת המודלים", color = Navy.Accent) }

    // ---- today's usage (counted by this app) ----
    if (tick < 0) Text("") // reading [tick] makes the counter re-read when "refresh" is pressed
    val req = usage.requests(active)
    val left = (limits.rpd - req).coerceAtLeast(0)
    val audioMin = usage.audioMsToday(active) / 60_000
    val tokens = usage.tokensToday(active)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("שימוש היום", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "${ltr("$req / ${limits.rpd}")} בקשות · נשארו כ-${ltr("$left")} · ${ltr("$audioMin")} דקות שמע · ${ltr("%,d".format(tokens))} טוקנים",
            fontSize = 15.sp,
        )
        Text(
            "מגבלות חינמיות של $active: ${ltr("${limits.rpd}")} בקשות ביום, ${ltr("${limits.rpm}")} לדקה, ${ltr("%,d".format(limits.tpm))} טוקנים לדקה. " +
                "קטע תמלול: ${ltr("${limits.pieceMs / 60_000}")} דקות.",
            fontSize = 13.sp,
            color = Navy.Mute,
        )
        usage.exhaustedAt(active)?.let {
            Text(
                "⚠ גוגל הודיעה שהמכסה היומית נגמרה (ב-${SimpleDateFormat("HH:mm", Locale.US).format(Date(it))}).",
                fontSize = 14.sp,
                color = Navy.Rec,
            )
        }
        Text("המכסה מתאפסת כל יום ב-${ltr(usage.resetTimeLocal())}.", fontSize = 14.sp)
        Text(
            "המונה סופר רק מה שהאפליקציה הזו שלחה. שימוש אחר באותו פרויקט בגוגל (למשל ב-AI Studio) לא נספר כאן.",
            fontSize = 12.sp,
            color = Navy.Mute,
        )
        TextButton(onClick = { tick++ }) { Text("רענן מונה", color = Navy.Accent) }
    }
}
