package com.example.trenord.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.trenord.AppContainer
import com.example.trenord.data.gtfs.GtfsState
import com.example.trenord.data.prefs.Settings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class SettingsViewModel(
    private val container: AppContainer,
    private val onNotificationsToggled: (Boolean) -> Unit,
) : ViewModel() {

    val settings: StateFlow<Settings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    val gtfs: StateFlow<GtfsState> = container.gtfsRepository.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GtfsState.NotImported)

    fun reimportGtfs() {
        viewModelScope.launch { container.gtfsRepository.import() }
    }

    fun setNotifications(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setNotificationsEnabled(enabled)
            onNotificationsToggled(enabled)
        }
    }

    fun setScoreThreshold(threshold: Int) {
        viewModelScope.launch { container.settingsRepository.setScoreThreshold(threshold) }
    }

    fun setNotifyOnCancellation(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setNotifyOnCancellation(enabled) }
    }

    fun setPeakOnly(peakOnly: Boolean) {
        viewModelScope.launch { container.settingsRepository.setPeakHoursOnly(peakOnly) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val gtfs by viewModel.gtfs.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Impostazioni") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(16.dp)) {

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notifiche", fontWeight = FontWeight.SemiBold)
                    Text("Avvisi sulle linee tracciate (controllo ~15′ in background)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.notificationsEnabled,
                    onCheckedChange = viewModel::setNotifications)
            }

            Spacer(Modifier.height(24.dp))
            Text("Avvisami se la salute scende sotto: ${settings.scoreThreshold}/100",
                fontWeight = FontWeight.SemiBold)
            Text("Ricevi una sola notifica quando la linea entra in sofferenza, non a ogni singolo ritardo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = settings.scoreThreshold.toFloat(),
                onValueChange = { viewModel.setScoreThreshold(it.roundToInt()) },
                valueRange = 30f..95f,
                steps = 12, // passi da 5 tra 30 e 95
                enabled = settings.notificationsEnabled,
            )

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notifica treni cancellati", fontWeight = FontWeight.SemiBold)
                    Text("Avviso quando un treno della linea tracciata viene cancellato",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.notifyOnCancellation,
                    onCheckedChange = viewModel::setNotifyOnCancellation,
                    enabled = settings.notificationsEnabled)
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Solo fascia pendolare", fontWeight = FontWeight.SemiBold)
                    Text("Notifiche solo 6–10 e 16–20, lunedì–venerdì",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.peakHoursOnly, onCheckedChange = viewModel::setPeakOnly,
                    enabled = settings.notificationsEnabled)
            }

            Spacer(Modifier.height(28.dp))
            Text("Anagrafica linee", fontWeight = FontWeight.SemiBold)
            Text(
                when (val g = gtfs) {
                    is GtfsState.Importing -> g.step
                    is GtfsState.Ready -> "Orari e fermate caricati."
                    is GtfsState.Error -> "Errore: ${g.message}"
                    GtfsState.NotImported -> "Anagrafica non ancora scaricata."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = viewModel::reimportGtfs,
                enabled = gtfs !is GtfsState.Importing,
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Aggiorna anagrafica (ri-scarica GTFS)") }

            Spacer(Modifier.height(28.dp))
            Text(
                "Fonti dati: GTFS Trenord (Open Data Lombardia, CC BY 4.0) e ViaggiaTreno (RFI/Trenitalia, non ufficiale). " +
                    "Le linee su rete FERROVIENORD (ramo Cadorna) possono avere copertura realtime parziale.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
