package com.example.trenord.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.trenord.AppContainer
import com.example.trenord.data.gtfs.GtfsState
import com.example.trenord.data.realtime.AndamentoDto
import com.example.trenord.domain.graph.RelatedLine
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.LineHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RelatedLineUi(val line: Line, val overlapPercent: Int, val sharedStationCount: Int)

data class DetailUiState(
    val line: Line? = null,
    val health: LineHealth? = null,
    val related: List<RelatedLineUi> = emptyList(),
    val refreshing: Boolean = false,
    val stationNames: Map<String, String> = emptyMap(),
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

    val uiState: StateFlow<DetailUiState> = combine(
        container.gtfsRepository.state,
        container.lineStatusRepository.health,
        container.lineStatusRepository.refreshing,
    ) { gtfs, health, refreshing ->
        val ready = gtfs as? GtfsState.Ready
        val network = ready?.network
        val related: List<RelatedLine> = ready?.graph?.relatedLines(lineId).orEmpty()
        DetailUiState(
            line = network?.lines?.get(lineId),
            health = health[lineId],
            related = related.mapNotNull { rel ->
                network?.lines?.get(rel.lineId)?.let { line ->
                    RelatedLineUi(
                        line = line,
                        overlapPercent = (rel.overlap * 100).toInt(),
                        sharedStationCount = rel.sharedStations.size,
                    )
                }
            }.filter { it.overlapPercent > 0 || it.sharedStationCount > 0 }.take(8),
            refreshing = refreshing,
            stationNames = network?.stations?.mapValues { it.value.name }.orEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    fun refresh() {
        viewModelScope.launch {
            if (container.gtfsRepository.graphOrNull != null) {
                container.lineStatusRepository.refresh(setOf(lineId))
            }
        }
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
