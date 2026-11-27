package com.example.trenord.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.trenord.AppContainer
import com.example.trenord.data.gtfs.GtfsState
import com.example.trenord.data.realtime.AndamentoDto
import com.example.trenord.data.realtime.RealtimeSourceState
import com.example.trenord.domain.graph.RelatedLine
import com.example.trenord.domain.model.FavoriteStation
import com.example.trenord.domain.model.FavoriteStatus
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.LineHealth
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RelatedLineUi(val line: Line, val overlapPercent: Int, val sharedStationCount: Int)

/** Coppia (id, nome) di una stazione, per i menu del dialog preferiti. */
data class StationRef(val id: String, val name: String)

data class DetailUiState(
    val line: Line? = null,
    val health: LineHealth? = null,
    val related: List<RelatedLineUi> = emptyList(),
    val refreshing: Boolean = false,
    val stationNames: Map<String, String> = emptyMap(),
    val favorites: List<FavoriteStation> = emptyList(),
    /** Stazioni della linea in ordine di percorso (per scegliere la preferita). */
    val orderedStations: List<StationRef> = emptyList(),
    /** I due capolinea, per scegliere la direzione. */
    val termini: List<StationRef> = emptyList(),
    val realtime: RealtimeSourceState = RealtimeSourceState(),
)

/** Stato del drill-down su un treno (dialog). */
data class TrainDetailUi(
    val trainNumber: Int,
    val loading: Boolean = true,
    val detail: AndamentoDto? = null,
)

class DetailViewModel(
    private val container: AppContainer,
    private val lineId: String,
) : ViewModel() {

    private val _trainDetail = MutableStateFlow<TrainDetailUi?>(null)
    val trainDetail: StateFlow<TrainDetailUi?> = _trainDetail

    private val _favoriteStatuses = MutableStateFlow<Map<String, FavoriteStatus>>(emptyMap())
    val favoriteStatuses: StateFlow<Map<String, FavoriteStatus>> = _favoriteStatuses

    private var favLoadJob: Job? = null

    val uiState: StateFlow<DetailUiState> = combine(
        container.gtfsRepository.state,
        container.lineStatusRepository.health,
        container.lineStatusRepository.refreshing,
        container.settingsRepository.settings,
        container.viaggiaTrenoClient.state,
    ) { gtfs, health, refreshing, settings, realtime ->
        val ready = gtfs as? GtfsState.Ready
        val network = ready?.network
        val line = network?.lines?.get(lineId)
        val related: List<RelatedLine> = ready?.graph?.relatedLines(lineId).orEmpty()
        val ordered = line?.stationIds.orEmpty().map { StationRef(it, network!!.stationName(it)) }
        DetailUiState(
            line = line,
            health = health[lineId],
            related = related.mapNotNull { rel ->
                network?.lines?.get(rel.lineId)?.let { relLine ->
                    RelatedLineUi(
                        line = relLine,
                        overlapPercent = (rel.overlap * 100).toInt(),
                        sharedStationCount = rel.sharedStations.size,
                    )
                }
            }.filter { it.overlapPercent > 0 || it.sharedStationCount > 0 }.take(8),
            refreshing = refreshing,
            stationNames = network?.stations?.mapValues { it.value.name }.orEmpty(),
            favorites = settings.favorites.filter { it.lineId == lineId },
            orderedStations = ordered,
            termini = listOfNotNull(ordered.firstOrNull(), ordered.lastOrNull()).distinctBy { it.id },
            realtime = realtime,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    init {
        // Ricarica lo stato realtime dei preferiti ogni volta che l'elenco cambia.
        viewModelScope.launch {
            container.settingsRepository.settings
                .map { s -> s.favorites.filter { it.lineId == lineId } }
                .distinctUntilChanged()
                .collect { favs -> loadFavoriteStatuses(favs) }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            if (container.gtfsRepository.graphOrNull != null) {
                container.lineStatusRepository.refresh(setOf(lineId))
            }
            loadFavoriteStatuses(container.settingsRepository.current().favorites.filter { it.lineId == lineId })
        }
    }

    private fun loadFavoriteStatuses(favs: List<FavoriteStation>) {
        favLoadJob?.cancel()
        favLoadJob = viewModelScope.launch {
            // Rimuovi gli stati dei preferiti eliminati.
            _favoriteStatuses.value = _favoriteStatuses.value.filterKeys { key -> favs.any { it.id == key } }
            for (fav in favs) {
                val status = runCatching { container.lineStatusRepository.favoriteStatus(fav) }.getOrNull()
                if (status != null) {
                    _favoriteStatuses.value = _favoriteStatuses.value + (fav.id to status)
                }
            }
        }
    }

    fun addFavorite(stationId: String, directionTerminusId: String, preferredTime: String) {
        viewModelScope.launch {
            container.settingsRepository.addFavorite(
                FavoriteStation(lineId, stationId, directionTerminusId, preferredTime)
            )
        }
    }

    fun removeFavorite(favoriteId: String) {
        viewModelScope.launch { container.settingsRepository.removeFavorite(favoriteId) }
    }

    fun openTrainDetail(trainNumber: Int) {
        _trainDetail.value = TrainDetailUi(trainNumber)
        viewModelScope.launch {
            val detail = container.lineStatusRepository.trainDetail(trainNumber)
            _trainDetail.value = TrainDetailUi(trainNumber, loading = false, detail = detail)
        }
    }

    fun closeTrainDetail() { _trainDetail.value = null }
}
