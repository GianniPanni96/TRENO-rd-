package com.example.trenord.ui.picker

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import com.example.trenord.domain.model.Line
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PickerUiState(
    val query: String = "",
    val lines: List<Pair<Line, Boolean>> = emptyList(),
)

class PickerViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")

    val uiState: StateFlow<PickerUiState> = combine(
        container.gtfsRepository.state,
        container.settingsRepository.settings,
        query,
    ) { gtfs, settings, q ->
        val all = (gtfs as? GtfsState.Ready)?.network?.lines?.values.orEmpty()
        val filtered = all.filter {
            q.isBlank() || it.shortName.contains(q, ignoreCase = true) ||
                it.longName.contains(q, ignoreCase = true)
        }.sortedBy { it.shortName }
        PickerUiState(q, filtered.map { it to (it.id in settings.trackedLineIds) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PickerUiState())

    fun setQuery(q: String) { query.value = q }

    fun setTracked(lineId: String, tracked: Boolean) {
        viewModelScope.launch { container.settingsRepository.setTracked(lineId, tracked) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen(viewModel: PickerViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Linee da tracciare") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                label = { Text("Cerca linea (es. S5, Varese…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            LazyColumn {
                items(state.lines, key = { it.first.id }) { (line, tracked) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = tracked,
                            onCheckedChange = { viewModel.setTracked(line.id, it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(line.shortName, fontWeight = FontWeight.SemiBold)
                            Text(
                                line.longName,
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
