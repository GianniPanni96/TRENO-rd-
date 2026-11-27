package com.example.trenord.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.trenord.data.gtfs.GtfsState
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.ui.common.EmptyHint
import com.example.trenord.ui.common.ScoreBadge
import com.example.trenord.ui.common.bucketColor
import com.example.trenord.ui.common.bucketLabel
import com.example.trenord.ui.common.coverageLabel
import com.example.trenord.ui.common.formatTime
import com.example.trenord.ui.common.RealtimeWarning
import com.example.trenord.ui.common.realtimeStatusMessage
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenLine: (String) -> Unit,
    onAddLines: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Auto-refresh in foreground ogni 2 minuti finché la schermata è visibile.
    LaunchedEffect(state.trackedLines.map { it.line.id }) {
        while (true) {
            viewModel.refresh()
            delay(120_000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TRENOrd — Salute linee") },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Aggiorna")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Impostazioni")
                    }
                },
            )
        },
        floatingActionButton = {
            if (state.gtfs is GtfsState.Ready) {
                FloatingActionButton(onClick = onAddLines) {
                    Icon(Icons.Default.Add, contentDescription = "Aggiungi linee")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            if (state.refreshing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.gtfs is GtfsState.Ready) {
                realtimeStatusMessage(state.realtime)?.let { msg ->
                    RealtimeWarning(msg, Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            }
            when (val gtfs = state.gtfs) {
                is GtfsState.NotImported, is GtfsState.Error -> ImportCard(
                    error = (gtfs as? GtfsState.Error)?.message,
                    onImport = { viewModel.importGtfs() },
                )
                is GtfsState.Importing -> Column(
                    Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(gtfs.step, style = MaterialTheme.typography.bodyMedium)
                }
                is GtfsState.Ready -> {
                    if (state.trackedLines.isEmpty()) {
                        Spacer(Modifier.height(32.dp))
                        EmptyHint("Nessuna linea tracciata. Tocca + per scegliere le linee da monitorare.")
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
                        ) {
                            items(state.trackedLines, key = { it.line.id }) { item ->
                                LineHealthCard(item.line, item.health) { onOpenLine(item.line.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportCard(error: String?, onImport: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Anagrafica linee non presente", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Per iniziare scarica l'orario ferroviario regionale (GTFS Trenord, " +
                    "Open Data Lombardia, ~2 MB).",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text("Errore: $error", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = onImport) { Text("Scarica orari") }
        }
    }
}

@Composable
private fun LineHealthCard(line: Line, health: LineHealth?, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreBadge(health)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(line.shortName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(line.longName, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                if (health != null) {
                    Text(
                        bucketLabel(health.bucket),
                        style = MaterialTheme.typography.bodyMedium,
                        color = bucketColor(health.bucket),
                        fontWeight = FontWeight.SemiBold,
                    )
                    val issueCount = health.issues.size
                    val subtitle = buildString {
                        append(if (issueCount == 0) "Nessun problema rilevato"
                        else "$issueCount problemi · ${health.observedTrains} treni osservati")
                        if (health.updatedAtMs > 0) append(" · agg. ${formatTime(health.updatedAtMs)}")
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    coverageLabel(health.coverage)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text("In attesa del primo aggiornamento…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
