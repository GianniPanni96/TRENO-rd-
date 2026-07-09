package com.example.trenord.domain.graph

import com.example.trenord.domain.model.Edge
import com.example.trenord.domain.model.RailNetwork

/** Linea correlata a una tracciata, con il grado di sovrapposizione. */
data class RelatedLine(
    val lineId: String,
    /** |edge condivisi| / |edge della linea tracciata|, 0 se solo stazioni in comune. */
    val overlap: Double,
    val sharedEdges: Set<Edge>,
    val sharedStations: Set<String>,
)

/**
 * Query sul grafo di condivisione, tutte derivate da [RailNetwork].
 * I risultati sono memoizzati: il grafo è immutabile dopo l'import.
 */
class RailGraph(val network: RailNetwork) {

    private val relatedCache = mutableMapOf<String, List<RelatedLine>>()
    private val sampleCache = mutableMapOf<String, List<String>>()

    private val lineStations: Map<String, Set<String>> =
        network.lines.mapValues { (id, line) ->
            val fromEdges = network.lineEdges[id].orEmpty().flatMap { listOf(it.a, it.b) }
            (line.stationIds + fromEdges).toSet()
        }

    /** Quante linee toccano ciascuna stazione (grado di interscambio). */
    private val stationDegree: Map<String, Int> = buildMap<String, Int> {
        for ((_, stations) in lineStations) {
            for (s in stations) put(s, (get(s) ?: 0) + 1)
        }
    }

    fun relatedLines(trackedId: String): List<RelatedLine> = relatedCache.getOrPut(trackedId) {
        val trackedEdges = network.lineEdges[trackedId].orEmpty()
        val trackedStations = lineStations[trackedId].orEmpty()
        if (trackedEdges.isEmpty() && trackedStations.isEmpty()) return@getOrPut emptyList()
        network.lines.keys.filter { it != trackedId }.mapNotNull { other ->
            val otherEdges = network.lineEdges[other].orEmpty()
            val sharedEdges = trackedEdges intersect otherEdges
            val sharedStations = trackedStations intersect lineStations[other].orEmpty()
            if (sharedEdges.isEmpty() && sharedStations.isEmpty()) return@mapNotNull null
            RelatedLine(
                lineId = other,
                overlap = if (trackedEdges.isEmpty()) 0.0
                else sharedEdges.size.toDouble() / trackedEdges.size,
                sharedEdges = sharedEdges,
                sharedStations = sharedStations,
            )
        }.sortedByDescending { it.overlap * 1000 + it.sharedStations.size }
    }

    fun related(trackedId: String, otherId: String): RelatedLine? =
        relatedLines(trackedId).firstOrNull { it.lineId == otherId }

    /**
     * Stazioni campione da interrogare per una linea: i due capolinea più le
     * stazioni intermedie a maggior interscambio, così ogni tabellone osserva
     * anche il traffico delle linee correlate.
     */
    fun sampleStations(lineId: String, max: Int = 6): List<String> = sampleCache.getOrPut(lineId) {
        val seq = network.lines[lineId]?.stationIds.orEmpty()
        if (seq.isEmpty()) return@getOrPut emptyList()
        val endpoints = listOf(seq.first(), seq.last()).distinct()
        val intermediate = seq.drop(1).dropLast(1)
            .sortedByDescending { stationDegree[it] ?: 0 }
            .take((max - endpoints.size).coerceAtLeast(0))
        (endpoints + intermediate).distinct()
    }

    /** Grado di interscambio di una stazione (n. linee che la toccano). */
    fun degree(stationId: String): Int = stationDegree[stationId] ?: 0
}
