package com.example.trenord.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.trenord.AppContainer
import com.example.trenord.data.gtfs.GtfsState
import com.example.trenord.data.realtime.RealtimeSourceState
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.LineHealth
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TrackedLineUi(val line: Line, val health: LineHealth?)

data class HomeUiState(
    val gtfs: GtfsState = GtfsState.NotImported,
    val trackedLines: List<TrackedLineUi> = emptyList(),
    val refreshing: Boolean = false,
    val realtime: RealtimeSourceState = RealtimeSourceState(),
)

class HomeViewModel(private val container: AppContainer) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = combine(
        container.gtfsRepository.state,
        container.settingsRepository.settings,
        container.lineStatusRepository.health,
        container.lineStatusRepository.refreshing,
        container.viaggiaTrenoClient.state,
    ) { gtfs, settings, health, refreshing, realtime ->
        val lines = (gtfs as? GtfsState.Ready)?.network?.lines.orEmpty()
        HomeUiState(
            gtfs = gtfs,
            trackedLines = settings.trackedLineIds.mapNotNull { id ->
                lines[id]?.let { TrackedLineUi(it, health[id]) }
            }.sortedBy { it.line.shortName },
            refreshing = refreshing,
            realtime = realtime,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        viewModelScope.launch {
            // All'avvio: carica lo snapshot locale. Se esisteva ma è stato scartato
            // (versione parser obsoleta), ri-scarica automaticamente. Se non è mai
            // esistito (primo avvio) resta NotImported e la UI propone il download.
            if (container.gtfsRepository.graphOrNull == null) {
                val hadSnapshot = container.gtfsRepository.snapshotExists()
                val loaded = container.gtfsRepository.loadLocal()
                if (!loaded && hadSnapshot) {
                    container.gtfsRepository.import()
                }
            }
        }
    }

    fun importGtfs() {
        viewModelScope.launch { container.gtfsRepository.import() }
    }

    fun refresh() {
        viewModelScope.launch {
            val tracked = container.settingsRepository.current().trackedLineIds
            if (tracked.isNotEmpty() && container.gtfsRepository.graphOrNull != null) {
                container.lineStatusRepository.refresh(tracked)
            }
        }
    }
}
