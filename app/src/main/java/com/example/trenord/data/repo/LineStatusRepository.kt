package com.example.trenord.data.repo

import com.example.trenord.data.gtfs.GtfsRepository
import com.example.trenord.data.realtime.AndamentoDto
import com.example.trenord.data.realtime.BoardMapper
import com.example.trenord.data.realtime.RealtimeStatus
import com.example.trenord.data.realtime.ViaggiaTrenoClient
import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.FavoriteStation
import com.example.trenord.domain.model.FavoriteStatus
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.RailNetwork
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
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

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

    /**
     * Stato realtime del treno preferito: dal tabellone della stazione preferita
     * seleziona il treno nella direzione scelta più vicino all'orario preferito,
     * poi ne ricava posizione attuale e partenza prevista. Ritorna sempre un
     * [FavoriteStatus] con un messaggio sensato anche in assenza di dati.
     */
    suspend fun favoriteStatus(fav: FavoriteStation): FavoriteStatus {
        val graph = gtfsRepository.graphOrNull
            ?: return FavoriteStatus(fav, message = "Anagrafica non ancora caricata.")
        val network = graph.network
        val termName = network.stationName(fav.directionTerminusId)

        val board = client.departures(fav.stationId)
        if (board.isEmpty()) {
            val msg = when (client.state.value.status) {
                RealtimeStatus.ACCESS_DENIED ->
                    "Tempo reale non disponibile: ViaggiaTreno sta rifiutando le richieste dell'app (HTTP 403)."
                RealtimeStatus.UNREACHABLE -> "Tempo reale non disponibile: ViaggiaTreno non raggiungibile."
                else -> "Nessun dato in tempo reale per questa stazione al momento."
            }
            return FavoriteStatus(fav, message = msg)
        }

        val dirNames = directionNames(network, fav)
        val candidates = board.filter {
            it.numeroTreno != null && it.orarioPartenza != null && matchesDirection(it.destinazione, dirNames)
        }
        if (candidates.isEmpty()) {
            return FavoriteStatus(fav, message = "Nessun treno verso $termName in circolazione ora.")
        }

        val target = parsePreferred(fav.preferredTime)
        val chosen = if (target != null) {
            candidates.minByOrNull { abs(minutesOfDay(it.orarioPartenza!!) - target) }!!
        } else {
            candidates.minByOrNull { it.orarioPartenza!! }!!
        }

        val schedMs = chosen.orarioPartenza!!
        val delay = chosen.ritardo ?: 0
        val cat = chosen.categoria?.trim().orEmpty()
        val destName = chosen.destinazione ?: termName
        val trainLabel = (if (cat.isNotEmpty()) "$cat " else "") + "${chosen.numeroTreno} → $destName"

        if (chosen.provvedimento == 1) {
            return FavoriteStatus(
                fav, trainLabel = trainLabel, plannedDeparture = hhmm(schedMs), cancelled = true,
                message = "Il treno delle ${hhmm(schedMs)} verso $termName è CANCELLATO.", hasTrain = true,
            )
        }

        val predictedMs = schedMs + delay * 60_000L
        val positionText = run {
            val andamento = if (chosen.codOrigine != null && chosen.dataPartenzaTreno != null) {
                client.trainDetail(chosen.codOrigine!!, chosen.numeroTreno!!, chosen.dataPartenzaTreno!!)
            } else null
            val last = andamento?.stazioneUltimoRilevamento
            when {
                chosen.nonPartito == true -> "Non ancora partito dal capolinea."
                !last.isNullOrBlank() && last != "--" ->
                    "Ora a $last" + (andamento.oraUltimoRilevamento?.let { " (rilevato ${hhmm(it)})" } ?: "")
                else -> "Posizione in tempo reale non disponibile."
            }
        }
        val summary = "Partenza prevista ${hhmm(predictedMs)} " + when {
            delay > 0 -> "(+$delay′, prog. ${hhmm(schedMs)})"
            delay < 0 -> "($delay′)"
            else -> "(in orario)"
        }
        return FavoriteStatus(
            fav, trainLabel = trainLabel, plannedDeparture = hhmm(schedMs), predictedDeparture = hhmm(predictedMs),
            delayMin = delay, positionText = positionText, message = summary, hasTrain = true,
        )
    }

    // --- Helper per i preferiti ---

    private val favZone: ZoneId = ZoneId.of("Europe/Rome")

    private fun hhmm(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(favZone).let { String.format("%02d:%02d", it.hour, it.minute) }

    private fun minutesOfDay(ms: Long): Int =
        Instant.ofEpochMilli(ms).atZone(favZone).let { it.hour * 60 + it.minute }

    private fun parsePreferred(t: String): Int? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(t.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toInt()
        if (h > 23 || mi > 59) return null
        return h * 60 + mi
    }

    private fun normalize(s: String?): String = (s ?: "")
        .uppercase()
        .replace(".", " ")
        .replace(Regex("\\bP\\b"), "PORTA")
        .replace(Regex("[^A-Z0-9]+"), " ")
        .trim()

    /** Nomi (normalizzati) delle stazioni valide come destinazione nella direzione scelta. */
    private fun directionNames(network: RailNetwork, fav: FavoriteStation): Set<String> {
        val seq = network.lines[fav.lineId]?.stationIds ?: return emptySet()
        val si = seq.indexOf(fav.stationId)
        val ti = seq.indexOf(fav.directionTerminusId)
        val ids = when {
            si < 0 || ti < 0 -> listOf(fav.directionTerminusId)
            ti > si -> seq.subList(si + 1, ti + 1)
            else -> seq.subList(ti, si)
        }
        return ids.mapNotNull { network.stations[it]?.name }
            .map { normalize(it) }.filter { it.isNotEmpty() }.toSet()
    }

    private fun matchesDirection(destination: String?, names: Set<String>): Boolean {
        val d = normalize(destination)
        if (d.isEmpty() || names.isEmpty()) return false
        return names.any { it == d || d.startsWith(it) || it.startsWith(d) }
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
