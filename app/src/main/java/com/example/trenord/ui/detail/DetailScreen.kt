package com.example.trenord.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.trenord.domain.model.FavoriteStation
import com.example.trenord.domain.model.FavoriteStatus
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.Relation
import com.example.trenord.ui.common.EmptyHint
import com.example.trenord.ui.common.ScoreBadge
import com.example.trenord.ui.common.SeverityDot
import com.example.trenord.ui.common.bucketColor
import com.example.trenord.ui.common.bucketLabel
import com.example.trenord.ui.common.coverageLabel
import com.example.trenord.ui.common.formatTime
import com.example.trenord.ui.common.RealtimeWarning
import com.example.trenord.ui.common.realtimeStatusMessage
import com.example.trenord.ui.common.relationLabel
import com.example.trenord.ui.common.severityLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(viewModel: DetailViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val trainDetail by viewModel.trainDetail.collectAsStateWithLifecycle()
    val favoriteStatuses by viewModel.favoriteStatuses.collectAsStateWithLifecycle()

    var showAddFavorite by remember { mutableStateOf(false) }
    var relatedExpanded by remember { mutableStateOf(false) }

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
                realtimeStatusMessage(state.realtime)?.let { msg ->
                    item { RealtimeWarning(msg, Modifier.fillMaxWidth()) }
                }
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

                // --- Stazioni preferite (sempre visibili) ---
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Le tue stazioni preferite",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = { showAddFavorite = true },
                            enabled = state.orderedStations.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Aggiungi stazione preferita")
                        }
                    }
                }
                if (state.favorites.isEmpty()) {
                    item {
                        EmptyHint("Aggiungi una stazione con orario e direzione per seguire il tuo treno in tempo reale.")
                    }
                } else {
                    items(state.favorites, key = { it.id }) { fav ->
                        FavoriteCard(
                            favorite = fav,
                            status = favoriteStatuses[fav.id],
                            stationName = state.stationNames[fav.stationId] ?: fav.stationId,
                            directionName = state.stationNames[fav.directionTerminusId] ?: fav.directionTerminusId,
                            onDelete = { viewModel.removeFavorite(fav.id) },
                        )
                    }
                }

                // --- Problemi raggruppati per relazione ---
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

                // --- Linee correlate (tendina collassabile) ---
                if (state.related.isNotEmpty()) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { relatedExpanded = !relatedExpanded }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Linee correlate (${state.related.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f))
                            Icon(
                                if (relatedExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (relatedExpanded) "Comprimi" else "Espandi",
                            )
                        }
                    }
                    if (relatedExpanded) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                state.related.forEach { rel ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        AssistChip(onClick = {}, label = { Text(rel.line.shortName) })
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
    }

    trainDetail?.let { td ->
        TrainDetailDialog(td, onDismiss = viewModel::closeTrainDetail)
    }

    if (showAddFavorite) {
        AddFavoriteDialog(
            stations = state.orderedStations,
            termini = state.termini,
            onDismiss = { showAddFavorite = false },
            onAdd = { stationId, terminusId, time ->
                viewModel.addFavorite(stationId, terminusId, time)
                showAddFavorite = false
            },
        )
    }
}

@Composable
private fun FavoriteCard(
    favorite: FavoriteStation,
    status: FavoriteStatus?,
    stationName: String,
    directionName: String,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stationName, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall)
                    Text("→ $directionName · ore ${favorite.preferredTime}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Rimuovi preferito")
                }
            }
            Spacer(Modifier.height(6.dp))
            when {
                status == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Aggiornamento…", style = MaterialTheme.typography.bodySmall)
                }
                status.cancelled -> {
                    status.trainLabel?.let {
                        Text(it, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(status.message, color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
                status.hasTrain -> {
                    Text(status.trainLabel ?: "", fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(status.message,
                        color = if (status.delayMin > 0) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium)
                    status.positionText?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> Text(status.message, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
private fun AddFavoriteDialog(
    stations: List<StationRef>,
    termini: List<StationRef>,
    onDismiss: () -> Unit,
    onAdd: (stationId: String, terminusId: String, time: String) -> Unit,
) {
    var stationId by remember { mutableStateOf<String?>(null) }
    var terminusId by remember { mutableStateOf(termini.firstOrNull()?.id) }
    var time by remember { mutableStateOf("") }
    var stationMenuOpen by remember { mutableStateOf(false) }

    val timeValid = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$").matches(time.trim())
    val canSave = stationId != null && terminusId != null && timeValid

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = { onAdd(stationId!!, terminusId!!, time.trim()) },
            ) { Text("Aggiungi") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
        title = { Text("Stazione preferita") },
        text = {
            Column {
                Text("Stazione", style = MaterialTheme.typography.labelMedium)
                Box {
                    OutlinedButton(
                        onClick = { stationMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stations.firstOrNull { it.id == stationId }?.name ?: "Scegli una stazione",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    DropdownMenu(
                        expanded = stationMenuOpen,
                        onDismissRequest = { stationMenuOpen = false },
                        modifier = Modifier.heightIn(max = 320.dp),
                    ) {
                        stations.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.name) },
                                onClick = { stationId = s.id; stationMenuOpen = false },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Direzione", style = MaterialTheme.typography.labelMedium)
                Row {
                    termini.forEach { term ->
                        FilterChip(
                            selected = terminusId == term.id,
                            onClick = { terminusId = term.id },
                            label = { Text("→ ${term.name}") },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = time,
                    onValueChange = { time = it },
                    label = { Text("Orario preferito (HH:mm)") },
                    placeholder = { Text("08:12") },
                    singleLine = true,
                    isError = time.isNotEmpty() && !timeValid,
                )
            }
        },
    )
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
