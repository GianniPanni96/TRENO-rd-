package com.example.trenord.domain

import com.example.trenord.domain.model.Edge
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.RailNetwork
import com.example.trenord.domain.model.StationCall
import com.example.trenord.domain.model.Station

/**
 * Rete di test:
 *  - lineA: s1—s2—s3—s4
 *  - lineB: s2—s3—s5           (condivide il tratto s2—s3 con lineA)
 *  - lineC: s4—s6              (condivide solo la stazione s4 con lineA)
 */
object Fixtures {

    val NOW = 1_700_000_000_000L

    fun network(): RailNetwork {
        val stations = listOf("s1", "s2", "s3", "s4", "s5", "s6")
            .associateWith { Station(it, it.uppercase()) }
        val lines = mapOf(
            "lineA" to Line("lineA", "A", "Linea A", stationIds = listOf("s1", "s2", "s3", "s4")),
            "lineB" to Line("lineB", "B", "Linea B", stationIds = listOf("s2", "s3", "s5")),
            "lineC" to Line("lineC", "C", "Linea C", stationIds = listOf("s4", "s6")),
        )
        val lineEdges = mapOf(
            "lineA" to setOf(Edge.of("s1", "s2"), Edge.of("s2", "s3"), Edge.of("s3", "s4")),
            "lineB" to setOf(Edge.of("s2", "s3"), Edge.of("s3", "s5")),
            "lineC" to setOf(Edge.of("s4", "s6")),
        )
        val trainToLine = mapOf(
            100 to "lineA", 101 to "lineA", 102 to "lineA",
            200 to "lineB", 201 to "lineB",
            300 to "lineC",
        )
        return RailNetwork(stations, lines, lineEdges, trainToLine, NOW)
    }

    fun call(
        trainNumber: Int,
        lineId: String?,
        stationId: String,
        delayMin: Int = 0,
        cancelled: Boolean = false,
        partiallyCancelled: Boolean = false,
        plannedPlatform: String? = null,
        actualPlatform: String? = null,
        departed: Boolean = true,
    ): StationCall = StationCall(
        trainNumber = trainNumber,
        category = "REG",
        lineId = lineId,
        stationId = stationId,
        destination = "DEST",
        originCode = "s1",
        departureDateMs = NOW,
        scheduledTimeMs = NOW,
        delayMin = delayMin,
        cancelled = cancelled,
        partiallyCancelled = partiallyCancelled,
        departed = departed,
        plannedPlatform = plannedPlatform,
        actualPlatform = actualPlatform,
        observedAtMs = NOW,
    )
}
