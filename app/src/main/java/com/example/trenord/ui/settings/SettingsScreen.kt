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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import com.example.trenord.data.prefs.Settings
import com.example.trenord.domain.model.Severity
import com.example.trenord.ui.common.severityLabel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val container: AppContainer,
    private val onNotificationsToggled: (Boolean) -> Unit,
) : ViewModel() {

    val settings: StateFlow<Settings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    fun setNotifications(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setNotificationsEnabled(enabled)
            onNotificationsToggled(enabled)
        }
    }

    fun setMinSeverity(severity: Severity) {
        viewModelScope.launch { container.settingsRepository.setMinSeverity(severity) }
    }

    fun setPeakOnly(peakOnly: Boolean) {
        viewModelScope.launch { container.settingsRepository.setPeakHoursOnly(peakOnly) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()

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
                    Text("Avvisa quando una linea tracciata degrada (controllo ~15′ in background)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.notificationsEnabled,
                    onCheckedChange = viewModel::setNotifications)
            }

            Spacer(Modifier.height(24.dp))
            Text("Severità minima da notificare", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row {
                Severity.entries.forEach { sev ->
                    FilterChip(
                        selected = settings.minSeverity == sev,
                        onClick = { viewModel.setMinSeverity(sev) },
                        label = { Text(severityLabel(sev)) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Solo fascia pendolare", fontWeight = FontWeight.SemiBold)
                    Text("Notifiche solo 6–10 e 16–20, lunedì–venerdì",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.peakHoursOnly, onCheckedChange = viewModel::setPeakOnly)
            }

            Spacer(Modifier.height(32.dp))
            Text(
                "Fonti dati: GTFS Trenord (Open Data Lombardia, CC BY 4.0) e ViaggiaTreno (RFI/Trenitalia, non ufficiale). " +
                    "Le linee su rete FERROVIENORD (ramo Cadorna) possono avere copertura realtime parziale.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
