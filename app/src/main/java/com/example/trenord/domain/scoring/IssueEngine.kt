package com.example.trenord.domain.scoring

import com.example.trenord.domain.graph.RailGraph
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.IssueType
import com.example.trenord.domain.model.Relation
import com.example.trenord.domain.model.Severity
import com.example.trenord.domain.model.StationCall
import com.example.trenord.domain.model.TrainRef

/**
 * Trasforma le osservazioni dei tabelloni ([StationCall]) nell'elenco dei
 * problemi di una linea tracciata, classificati per relazione con essa.
 * Kotlin puro: nessuna dipendenza Android, testabile su JVM.
 */
class IssueEngine(
    private val delayLowMin: Int = 5,
    private val delayMediumMin: Int = 15,
    private val delayHeavyMin: Int = 30,
) {

    fun compute(
        trackedLineId: String,
        calls: List<StationCall>,
        graph: RailGraph,
        nowMs: Long,
        previousIssues: Map<String, Issue> = emptyMap(),
    ): List<Issue> {
        val network = graph.network

        // Un treno compare su più tabelloni: tieni l'osservazione peggiore.
        val byTrain = calls
            .groupBy { it.trainNumber to it.departureDateMs }
            .mapValues { (_, obs) ->
                obs.maxByOrNull { c ->
                    (if (c.cancelled) 10_000 else 0) + (if (c.partiallyCancelled) 5_000 else 0) + c.delayMin
                }!!
            }
            .values

        data class Grouped(
            val sourceLineId: String?,
            val relation: Relation,
            val overlap: Double,
            val type: IssueType,
            val trains: MutableList<TrainRef> = mutableListOf(),
            val stations: MutableSet<String> = mutableSetOf(),
        )

        val groups = mutableMapOf<String, Grouped>()

        fun add(call: StationCall, type: IssueType, relation: Relation, overlap: Double) {
            val src = call.lineId ?: "ext"
            val key = "$trackedLineId|$src|$type"
            val g = groups.getOrPut(key) { Grouped(call.lineId, relation, overlap, type) }
            g.trains += TrainRef(
                number = call.trainNumber,
                category = call.category,
                destination = call.destination,
                delayMin = call.delayMin,
                cancelled = call.cancelled,
            )
            g.stations += call.stationId
        }

        for (call in byTrain) {
            val relation: Relation
            val overlap: Double
            when {
                call.lineId == trackedLineId -> { relation = Relation.ON_TRACKED_LINE; overlap = 1.0 }
                call.lineId != null -> {
                    val rel = graph.related(trackedLineId, call.lineId) ?: continue
                    if (rel.sharedEdges.isNotEmpty()) { relation = Relation.SHARED_SEGMENT; overlap = rel.overlap }
                    else { relation = Relation.SHARED_STATION; overlap = 0.0 }
                }
                else -> {
                    // Treno non Trenord (es. regionale Trenitalia) visto a una stazione
                    // della linea: rilevante solo se in forte difficoltà.
                    if (!call.cancelled && call.delayMin < delayMediumMin) continue
                    relation = Relation.SHARED_STATION; overlap = 0.0
                }
            }

            when {
                call.cancelled -> add(call, IssueType.CANCELLATION, relation, overlap)
                call.partiallyCancelled -> add(call, IssueType.PARTIAL_CANCELLATION, relation, overlap)
                call.delayMin >= delayHeavyMin -> add(call, IssueType.HEAVY_DELAY, relation, overlap)
                call.delayMin >= delayLowMin -> add(call, IssueType.DELAY, relation, overlap)
            }

            if (relation == Relation.ON_TRACKED_LINE && !call.departed &&
                call.plannedPlatform != null && call.actualPlatform != null &&
                call.plannedPlatform != call.actualPlatform
            ) {
                add(call, IssueType.PLATFORM_CHANGE, relation, overlap)
            }
        }

        val issues = groups.map { (id, g) ->
            val severity = severityOf(g.type, g.relation, g.trains)
            val prev = previousIssues[id]
            Issue(
                id = id,
                type = g.type,
                severity = severity,
                trackedLineId = trackedLineId,
                sourceLineId = g.sourceLineId,
                sourceLineName = g.sourceLineId?.let { network.line(it)?.shortName }
                    ?: "Altri operatori",
                relation = g.relation,
                overlap = g.overlap,
                affectedStationIds = g.stations.toList(),
                evidence = g.trains.sortedByDescending { it.delayMin + if (it.cancelled) 1000 else 0 },
                firstSeenMs = prev?.firstSeenMs ?: nowMs,
                lastSeenMs = nowMs,
                description = describe(g.type, g.trains, g.sourceLineId, network.line(g.sourceLineId ?: "")?.shortName),
            )
        }.toMutableList()

        // Evento di rete inferito: più linee in difficoltà sugli stessi binari
        // nella stessa finestra → probabile problema infrastrutturale.
        inferNetworkEvent(trackedLineId, issues, graph, nowMs, previousIssues)?.let { issues += it }

        return issues.sortedWith(
            compareByDescending<Issue> { it.severity.ordinal }
                .thenBy { it.relation.ordinal }
        )
    }

    private fun inferNetworkEvent(
        trackedLineId: String,
        issues: List<Issue>,
        graph: RailGraph,
        nowMs: Long,
        previousIssues: Map<String, Issue>,
    ): Issue? {
        val relevant = issues.filter {
            (it.relation == Relation.ON_TRACKED_LINE || it.relation == Relation.SHARED_SEGMENT) &&
                it.type in setOf(IssueType.HEAVY_DELAY, IssueType.CANCELLATION, IssueType.PARTIAL_CANCELLATION)
        }
        val linesInvolved = relevant.mapNotNull { it.sourceLineId }.distinct()
        val trainsInvolved = relevant.sumOf { it.evidence.size }
        if (linesInvolved.size < 2 || trainsInvolved < 3) return null

        // Localizzazione approssimata: il tratto condiviso con la linea correlata più colpita.
        val worstRelated = relevant.filter { it.relation == Relation.SHARED_SEGMENT }
            .maxByOrNull { it.evidence.size }
        val segment = worstRelated?.sourceLineId
            ?.let { graph.related(trackedLineId, it)?.sharedEdges }
            .orEmpty()
        val segmentStations = segment.flatMap { listOf(it.a, it.b) }.distinct().take(6)
        val network = graph.network
        val where = if (segmentStations.isNotEmpty()) {
            val names = segmentStations.map { network.stationName(it) }
            " nel tratto condiviso ${names.first()}–${names.last()}"
        } else ""

        val id = "$trackedLineId|network-event"
        val anyCancelled = relevant.any { it.type != IssueType.HEAVY_DELAY }
        return Issue(
            id = id,
            type = IssueType.NETWORK_EVENT,
            severity = if (anyCancelled) Severity.CRITICAL else Severity.HIGH,
            trackedLineId = trackedLineId,
            sourceLineId = null,
            sourceLineName = linesInvolved.mapNotNull { network.line(it)?.shortName }
                .joinToString(", "),
            relation = Relation.ON_TRACKED_LINE,
            overlap = 1.0,
            affectedStationIds = segmentStations,
            evidence = relevant.flatMap { it.evidence }.distinctBy { it.number }.take(10),
            firstSeenMs = previousIssues[id]?.firstSeenMs ?: nowMs,
            lastSeenMs = nowMs,
            description = "Probabile problema di circolazione$where: " +
                "$trainsInvolved treni di ${linesInvolved.size} linee in forte difficoltà",
        )
    }

    private fun severityOf(type: IssueType, relation: Relation, trains: List<TrainRef>): Severity {
        val base = when (type) {
            IssueType.CANCELLATION -> if (trains.size > 1) Severity.CRITICAL else Severity.HIGH
            IssueType.PARTIAL_CANCELLATION -> Severity.HIGH
            IssueType.HEAVY_DELAY -> Severity.HIGH
            IssueType.DELAY -> if (trains.any { it.delayMin >= delayMediumMin }) Severity.MEDIUM else Severity.LOW
            IssueType.PLATFORM_CHANGE -> Severity.LOW
            IssueType.NETWORK_EVENT -> Severity.HIGH
            IssueType.NO_DATA -> Severity.LOW
        }
        // I problemi osservati fuori dalla linea tracciata pesano una tacca in meno.
        return if (relation == Relation.ON_TRACKED_LINE || base == Severity.LOW) base
        else Severity.entries[(base.ordinal - 1).coerceAtLeast(0)]
    }

    private fun describe(type: IssueType, trains: List<TrainRef>, sourceLineId: String?, lineName: String?): String {
        val src = lineName ?: sourceLineId ?: "altri treni"
        val n = trains.size
        val avg = if (n > 0) trains.sumOf { it.delayMin } / n else 0
        val max = trains.maxOfOrNull { it.delayMin } ?: 0
        return when (type) {
            IssueType.CANCELLATION ->
                if (n == 1) "$src: treno ${trains[0].number} cancellato"
                else "$src: $n treni cancellati"
            IssueType.PARTIAL_CANCELLATION -> "$src: $n ${if (n == 1) "treno riprogrammato o parzialmente soppresso" else "treni riprogrammati o parzialmente soppressi"}"
            IssueType.HEAVY_DELAY -> "$src: $n ${if (n == 1) "treno" else "treni"} con ritardo elevato (max $max′)"
            IssueType.DELAY -> "$src: $n ${if (n == 1) "treno in ritardo di $max′" else "treni in ritardo (media $avg′)"}"
            IssueType.PLATFORM_CHANGE -> "$src: variazione di binario per $n ${if (n == 1) "treno" else "treni"}"
            IssueType.NETWORK_EVENT -> "Possibile problema di circolazione"
            IssueType.NO_DATA -> "Nessun dato realtime disponibile"
        }
    }
}
