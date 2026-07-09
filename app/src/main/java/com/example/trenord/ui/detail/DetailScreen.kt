package com.example.trenord.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.Relation
import com.example.trenord.ui.common.EmptyHint
import com.example.trenord.ui.common.ScoreBadge
import com.example.trenord.ui.common.SeverityDot
import com.example.trenord.ui.common.bucketColor
import com.example.trenord.ui.common.bucketLabel
import com.example.trenord.ui.common.coverageLabel
import com.example.trenord.ui.common.formatTime
import com.example.trenord.ui.common.relationLabel
import com.example.trenord.ui.common.severityLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(viewModel: DetailViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val trainDetail by viewModel.trainDetail.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.line?.shortName ?: "Linea") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Aggiorna")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            val health = state.health
            LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            ScoreBadge(health, 64.dp)
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text(state.line?.longName.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium)
                                if (health != null) {
                                    Text(bucketLabel(health.bucket),
                                        color = bucketColor(health.bucket),
                                        fontWeight = FontWeight.Bold)
                                    Text("${health.observedTrains} treni osservati · agg. ${formatTime(health.updatedAtMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    coverageLabel(health.coverage)?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error)
                                    }
                                } else {
                                    EmptyHint("In attesa del primo aggiornamento…")
                                }
                            }
                        }
                    }
                }

                if (health != null) {
                    if (health.issues.isEmpty()) {
                        item { EmptyHint("Nessun problema rilevato in questo momento. 🎉") }
                    }
                    for (relation in Relation.entries) {
                        val group = health.issues.filter { it.relation == relation }
                        if (group.isEmpty()) continue
                        item {
                            Text(relationLabel(relation),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 8.dp))
                        }
                        items(group, key = { it.id }) { issue ->
                            IssueCard(issue, state.stationNames, onTrainClick = viewModel::openTrainDetail)
                        }
                    }
                }

                if (state.related.isNotEmpty()) {
                    item {
                        Text("Linee correlate",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp))
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.related.forEach { rel ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AssistChip(
                                        onClick = {},
                                        label = { Text(rel.line.shortName) },
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (rel.overlapPercent > 0)
                                            "${rel.overlapPercent}% di percorso condiviso"
                                        else "${rel.sharedStationCount} stazioni in comune",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    trainDetail?.let { td ->
        TrainDetailDialog(td, onDismiss = viewModel::closeTrainDetail)
    }
}

@Composable
private fun IssueCard(
    issue: Issue,
    stationNames: Map<String, String>,
    onTrainClick: (Int) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SeverityDot(issue.severity)
                Spacer(Modifier.width(8.dp))
                Text(issue.description, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Gravità: ${severityLabel(issue.severity)} · dalle ${formatTime(issue.firstSeenMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (issue.affectedStationIds.isNotEmpty()) {
                Text(
                    "Stazioni: " + issue.affectedStationIds.take(4)
                        .joinToString(", ") { stationNames[it] ?: it },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            issue.evidence.take(5).forEach { train ->
                Text(
                    buildString {
                        append("• ${train.category ?: "Treno"} ${train.number}")
                        train.destination?.let { append(" → $it") }
                        if (train.cancelled) append(" — cancellato")
                        else if (train.delayMin != 0) append(" — +${train.delayMin}′")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .clickable { onTrainClick(train.number) },
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun TrainDetailDialog(td: TrainDetailUi, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } },
        title = { Text("Treno ${td.trainNumber}") },
        text = {
            when {
                td.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(24.dp).height(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Recupero andamento…")
                }
                td.detail == null -> Text("Dettaglio non disponibile (treno concluso o dati mancanti).")
                else -> {
                    val d = td.detail
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        item {
                            d.stazioneUltimoRilevamento?.let {
                                Text("Ultimo rilevamento: $it alle ${formatTime(d.oraUltimoRilevamento ?: 0)}",
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        items(d.fermate) { f ->
                            val cancelled = f.actualFermataType == 3
                            Text(
                                buildString {
                                    append(f.stazione ?: f.id ?: "?")
                                    append(" · prog. ${formatTime(f.programmata ?: 0)}")
                                    if (cancelled) append(" — SOPPRESSA")
                                    else f.ritardo?.takeIf { it != 0 }?.let { append(" · +$it′") }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (cancelled) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}
