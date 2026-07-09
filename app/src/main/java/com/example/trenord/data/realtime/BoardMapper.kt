package com.example.trenord.data.realtime

import com.example.trenord.domain.model.RailNetwork
import com.example.trenord.domain.model.StationCall

object BoardMapper {

    /** Finestra di rilevanza: treni programmati da -45′ a +90′ rispetto a ora. */
    private const val WINDOW_BEFORE_MS = 45 * 60 * 1000L
    private const val WINDOW_AFTER_MS = 90 * 60 * 1000L

    fun toCalls(
        entries: List<BoardEntryDto>,
        stationId: String,
        network: RailNetwork,
        nowMs: Long,
    ): List<StationCall> = entries.mapNotNull { e ->
        val number = e.numeroTreno ?: return@mapNotNull null
        val scheduled = e.orarioPartenza ?: e.orarioArrivo ?: return@mapNotNull null
        if (scheduled < nowMs - WINDOW_BEFORE_MS || scheduled > nowMs + WINDOW_AFTER_MS) return@mapNotNull null
        StationCall(
            trainNumber = number,
            category = e.categoria,
            lineId = network.trainToLine[number],
            stationId = stationId,
            destination = e.destinazione,
            originCode = e.codOrigine,
            departureDateMs = e.dataPartenzaTreno ?: 0L,
            scheduledTimeMs = scheduled,
            delayMin = e.ritardo ?: 0,
            cancelled = e.provvedimento == 1,
            partiallyCancelled = (e.provvedimento ?: 0) >= 2,
            departed = e.nonPartito == false,
            plannedPlatform = e.binarioProgrammatoPartenzaDescrizione,
            actualPlatform = e.binarioEffettivoPartenzaDescrizione,
            observedAtMs = nowMs,
        )
    }
}
