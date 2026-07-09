package com.example.trenord.data.repo

import com.example.trenord.data.gtfs.GtfsRepository
import com.example.trenord.data.realtime.AndamentoDto
import com.example.trenord.data.realtime.BoardMapper
import com.example.trenord.data.realtime.ViaggiaTrenoClient
import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.StationCall
import com.example.trenord.domain.scoring.HealthScorer
import com.example.trenord.domain.scoring.IssueEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Orchestrazione: linee tracciate → stazioni campione → tabelloni →
 * StationCall → IssueEngine → LineHealth. Espone lo stato come StateFlow
 * condiviso da UI e worker in background.
 */
class LineStatusRepository(
    private val gtfsRepository: GtfsRepository,
    private val client: ViaggiaTrenoClient,
    private val filesDir: File,
    private val engine: IssueEngine = IssueEngine(),
    private val scorer: HealthScorer = HealthScorer(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val issuesFile = File(filesDir, "issues.json")
    private val refreshMutex = Mutex()

    private val _health = MutableStateFlow<Map<String, LineHealth>>(emptyMap())
    val health: StateFlow<Map<String, LineHealth>> = _health

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** Issue dell'ultimo refresh, per linea: preserva firstSeen tra i cicli e i riavvii. */
    private var previousIssues: MutableMap<String, Map<String, Issue>> = loadPreviousIssues()

    /**
     * Aggiorna lo stato di tutte le linee tracciate. Ritorna la nuova salute
     * per linea (usata dal worker per decidere le notifiche).
     */
    suspend fun refresh(trackedLineIds: Set<String>): Map<String, LineHealth> = refreshMutex.withLock {
        val graph = gtfsRepository.graphOrNull ?: return emptyMap()
        val network = graph.network
        val nowMs = System.currentTimeMillis()
        _refreshing.value = true
        try {
            // Stazioni campione di tutte le linee tracciate, senza duplicati.
            val lineStations: Map<String, List<String>> =
                trackedLineIds.associateWith { graph.sampleStations(it) }
            val allStations = lineStations.values.flatten().distinct()

            // Un tabellone per stazione; i capolinea hanno anche gli arrivi
            // (le partenze al capolinea non mostrano il ritardo del treno in arrivo).
            val endpointStations = trackedLineIds.flatMap { id ->
                network.lines[id]?.stationIds?.let { listOf(it.firstOrNull(), it.lastOrNull()) }.orEmpty()
            }.filterNotNull().toSet()

            val boards: Map<String, List<StationCall>> = coroutineScope {
                allStations.map { stationId ->
                    async {
                        val entries = client.departures(stationId) +
                            if (stationId in endpointStations) client.arrivals(stationId) else emptyList()
                        stationId to BoardMapper.toCalls(entries, stationId, network, nowMs)
                    }
                }.map { it.await() }.toMap()
            }

            val result = trackedLineIds.associateWith { lineId ->
                val stations = lineStations[lineId].orEmpty()
                val calls = stations.flatMap { boards[it].orEmpty() }
                val respondingStations = stations.count { boards[it].orEmpty().isNotEmpty() }
                val coverage = when {
                    respondingStations == 0 -> Coverage.NO_DATA
                    respondingStations < stations.size / 2 -> Coverage.PARTIAL
                    else -> Coverage.FULL
                }
                val prev = previousIssues[lineId].orEmpty()
                val issues = engine.compute(lineId, calls, graph, nowMs, prev)
                previousIssues[lineId] = issues.associateBy { it.id }
                val observed = calls.filter { it.lineId == lineId }.distinctBy { it.trainNumber }.size
                scorer.score(lineId, issues, coverage, observed, nowMs)
            }

            _health.value = _health.value + result
            savePreviousIssues()
            result
        } finally {
            _refreshing.value = false
        }
    }

    /** Drill-down sul singolo treno (usato dalla UI di dettaglio). */
    suspend fun trainDetail(trainNumber: Int): AndamentoDto? {
        val (originCode, departureMs) = client.resolveTrain(trainNumber) ?: return null
        return client.trainDetail(originCode, trainNumber, departureMs)
    }

    private fun loadPreviousIssues(): MutableMap<String, Map<String, Issue>> = runCatching {
        if (!issuesFile.exists()) return mutableMapOf()
        json.decodeFromString<Map<String, List<Issue>>>(issuesFile.readText())
            .mapValues { (_, list) -> list.associateBy { it.id } }
            .toMutableMap()
    }.getOrDefault(mutableMapOf())

    private suspend fun savePreviousIssues() = withContext(Dispatchers.IO) {
        runCatching {
            val plain: Map<String, List<Issue>> = previousIssues.mapValues { it.value.values.toList() }
            issuesFile.writeText(json.encodeToString(plain))
        }
    }
}
