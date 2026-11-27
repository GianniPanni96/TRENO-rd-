package com.example.trenord.domain.model

import kotlinx.serialization.Serializable

/** Stazione ferroviaria. L'id coincide con il codice ViaggiaTreno (es. "S01037" = Rho). */
@Serializable
data class Station(
    val id: String,
    val name: String,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
)

/** Linea ferroviaria (route GTFS: ferro e linee marcate bus nel feed ma con trip ferroviario). */
@Serializable
data class Line(
    val id: String,
    val shortName: String,
    val longName: String,
    val colorHex: String? = null,
    /** Sequenza rappresentativa di stazioni (il trip con più fermate). */
    val stationIds: List<String> = emptyList(),
)

/** Coppia non ordinata di stazioni consecutive in almeno un trip. Normalizzata: a < b. */
@Serializable
data class Edge(val a: String, val b: String) {
    companion object {
        fun of(s1: String, s2: String): Edge =
            if (s1 <= s2) Edge(s1, s2) else Edge(s2, s1)
    }
}

/**
 * Anagrafica completa derivata dal GTFS: l'intero grafo sta in memoria
 * (~64 linee, ~450 stazioni) e viene persistito come JSON.
 */
@Serializable
data class RailNetwork(
    val stations: Map<String, Station>,
    val lines: Map<String, Line>,
    /** Per linea: insieme degli edge percorsi da almeno un suo trip. */
    val lineEdges: Map<String, Set<Edge>>,
    /** numeroTreno → lineId (da trip_short_name, es. "RE_2 - 2273"). */
    val trainToLine: Map<Int, String>,
    val importedAtMs: Long = 0L,
    /**
     * Versione del formato/logica di parsing. Snapshot con versione inferiore a
     * [CURRENT_SCHEMA] vengono scartati e ri-scaricati (default 0 = pre-versione).
     */
    val schemaVersion: Int = 0,
) {
    fun line(id: String): Line? = lines[id]
    fun stationName(id: String): String = stations[id]?.name ?: id

    companion object {
        /** Incrementare quando cambia la logica di parsing (es. ricostruzione sequenza linee). */
        const val CURRENT_SCHEMA = 3
    }
}

/** Riga di tabellone normalizzata: un treno osservato a una stazione. */
data class StationCall(
    val trainNumber: Int,
    val category: String?,
    /** Linea assegnata via GTFS; null se il numero non è di Trenord/noto. */
    val lineId: String?,
    val stationId: String,
    val destination: String?,
    val originCode: String?,
    val departureDateMs: Long,
    val scheduledTimeMs: Long,
    val delayMin: Int,
    /** provvedimento == 1: treno soppresso. */
    val cancelled: Boolean,
    /** provvedimento 2/3: parzialmente soppresso / riprogrammato. */
    val partiallyCancelled: Boolean,
    val departed: Boolean,
    val plannedPlatform: String? = null,
    val actualPlatform: String? = null,
    val observedAtMs: Long,
)

enum class IssueType { DELAY, HEAVY_DELAY, CANCELLATION, PARTIAL_CANCELLATION, PLATFORM_CHANGE, NETWORK_EVENT, NO_DATA }

enum class Severity { LOW, MEDIUM, HIGH, CRITICAL }

/** Rapporto tra il problema e la linea tracciata. */
enum class Relation { ON_TRACKED_LINE, SHARED_SEGMENT, SHARED_STATION }

@Serializable
data class TrainRef(
    val number: Int,
    val category: String? = null,
    val destination: String? = null,
    val delayMin: Int = 0,
    val cancelled: Boolean = false,
)

/** Problema rilevato, riferito a una linea tracciata. */
@Serializable
data class Issue(
    val id: String,
    val type: IssueType,
    val severity: Severity,
    val trackedLineId: String,
    /** Linea su cui il problema è stato osservato (null se ignota). */
    val sourceLineId: String?,
    val sourceLineName: String?,
    val relation: Relation,
    /** Frazione di percorso condiviso con la linea tracciata (0..1) per SHARED_SEGMENT. */
    val overlap: Double = 0.0,
    val affectedStationIds: List<String> = emptyList(),
    val evidence: List<TrainRef> = emptyList(),
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val description: String,
)

enum class Coverage { FULL, PARTIAL, NO_DATA }

enum class HealthBucket { REGULAR, MINOR_ISSUES, CRITICAL, COMPROMISED, UNKNOWN }

/** Stato di salute complessivo di una linea tracciata. */
data class LineHealth(
    val lineId: String,
    val score: Int,
    val bucket: HealthBucket,
    val coverage: Coverage,
    val issues: List<Issue>,
    val observedTrains: Int,
    val updatedAtMs: Long,
) {
    companion object {
        fun unknown(lineId: String): LineHealth =
            LineHealth(lineId, 100, HealthBucket.UNKNOWN, Coverage.NO_DATA, emptyList(), 0, 0L)
    }
}

/**
 * Stazione preferita all'interno di una linea tracciata: l'utente indica dove
 * sale, in quale direzione (verso quale capolinea) e a che ora abitualmente,
 * per seguire in tempo reale quel treno specifico.
 */
@Serializable
data class FavoriteStation(
    val lineId: String,
    val stationId: String,
    /** Capolinea che identifica la direzione (uno dei due estremi della linea). */
    val directionTerminusId: String,
    /** Orario di partenza preferito, formato "HH:mm". */
    val preferredTime: String,
) {
    /** Identificatore stabile (usato come chiave in UI e persistenza). */
    val id: String get() = "$lineId|$stationId|$directionTerminusId|$preferredTime"
}

/**
 * Stato realtime del treno preferito, calcolato dal tabellone della stazione
 * preferita + andamentoTreno. Effimero: non persistito.
 */
data class FavoriteStatus(
    val favorite: FavoriteStation,
    /** Es. "REG 24757 → Domodossola"; null se nessun treno individuato. */
    val trainLabel: String? = null,
    /** Orario programmato di partenza alla stazione preferita ("HH:mm"). */
    val plannedDeparture: String? = null,
    /** Orario previsto (programmato + ritardo). */
    val predictedDeparture: String? = null,
    val delayMin: Int = 0,
    val cancelled: Boolean = false,
    /** Dove si trova ora il treno, es. "Ora a Gallarate (rilevato 08:05)". */
    val positionText: String? = null,
    /** Riga di riepilogo/fallback sempre mostrabile. */
    val message: String,
    val hasTrain: Boolean = false,
)
