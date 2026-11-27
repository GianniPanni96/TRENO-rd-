package com.example.trenord.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.HealthBucket
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.Relation
import com.example.trenord.domain.model.Severity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

val BucketGreen = Color(0xFF2E7D32)
val BucketYellow = Color(0xFFF9A825)
val BucketOrange = Color(0xFFE65100)
val BucketRed = Color(0xFFC62828)
val BucketGrey = Color(0xFF757575)

fun bucketColor(bucket: HealthBucket): Color = when (bucket) {
    HealthBucket.REGULAR -> BucketGreen
    HealthBucket.MINOR_ISSUES -> BucketYellow
    HealthBucket.CRITICAL -> BucketOrange
    HealthBucket.COMPROMISED -> BucketRed
    HealthBucket.UNKNOWN -> BucketGrey
}

fun bucketLabel(bucket: HealthBucket): String = when (bucket) {
    HealthBucket.REGULAR -> "Servizio regolare"
    HealthBucket.MINOR_ISSUES -> "Rallentamenti"
    HealthBucket.CRITICAL -> "Criticità"
    HealthBucket.COMPROMISED -> "Servizio compromesso"
    HealthBucket.UNKNOWN -> "Dati non disponibili"
}

fun severityColor(severity: Severity): Color = when (severity) {
    Severity.LOW -> BucketYellow
    Severity.MEDIUM -> BucketOrange
    Severity.HIGH -> BucketRed
    Severity.CRITICAL -> Color(0xFF7B1FA2)
}

fun severityLabel(severity: Severity): String = when (severity) {
    Severity.LOW -> "Lieve"
    Severity.MEDIUM -> "Media"
    Severity.HIGH -> "Grave"
    Severity.CRITICAL -> "Critica"
}

fun relationLabel(relation: Relation): String = when (relation) {
    Relation.ON_TRACKED_LINE -> "Sulla linea"
    Relation.SHARED_SEGMENT -> "Su tratti condivisi"
    Relation.SHARED_STATION -> "In stazioni condivise"
}

fun coverageLabel(coverage: Coverage): String? = when (coverage) {
    Coverage.FULL -> null
    Coverage.PARTIAL -> "Copertura realtime parziale"
    Coverage.NO_DATA -> "Nessun dato realtime (tratta non coperta o rete FERROVIENORD)"
}

/** Spiegazione per l'utente quando la sorgente realtime non fornisce dati; null se tutto ok. */
fun realtimeStatusMessage(state: com.example.trenord.data.realtime.RealtimeSourceState): String? =
    when (state.status) {
        com.example.trenord.data.realtime.RealtimeStatus.ACCESS_DENIED ->
            "ViaggiaTreno sta rifiutando le richieste dell'app (HTTP 403, protezione anti-bot del servizio): " +
                "ritardi e cancellazioni in tempo reale non sono disponibili. Linee, fermate e preferiti restano consultabili."
        com.example.trenord.data.realtime.RealtimeStatus.UNREACHABLE ->
            "ViaggiaTreno non è raggiungibile: verifica la connessione. I dati in tempo reale non sono aggiornati."
        com.example.trenord.data.realtime.RealtimeStatus.ERROR ->
            "ViaggiaTreno ha risposto con un errore (HTTP ${state.httpCode}): dati in tempo reale non disponibili."
        else -> null
    }

@Composable
fun RealtimeWarning(message: String, modifier: Modifier = Modifier) {
    androidx.compose.material3.Card(
        modifier = modifier,
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Text(message, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(12.dp))
    }
}

fun formatTime(ms: Long): String =
    if (ms <= 0) "—"
    else DateTimeFormatter.ofPattern("HH:mm")
        .format(Instant.ofEpochMilli(ms).atZone(ZoneId.of("Europe/Rome")))

@Composable
fun ScoreBadge(health: LineHealth?, size: Dp = 56.dp) {
    val bucket = health?.bucket ?: HealthBucket.UNKNOWN
    Box(
        modifier = Modifier
            .size(size)
            .background(bucketColor(bucket), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (health == null || bucket == HealthBucket.UNKNOWN) "—" else "${health.score}",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = if (size >= 56.dp) 20.sp else 16.sp,
        )
    }
}

@Composable
fun SeverityDot(severity: Severity) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(severityColor(severity), CircleShape)
    )
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
