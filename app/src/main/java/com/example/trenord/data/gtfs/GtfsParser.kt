package com.example.trenord.data.gtfs

import com.example.trenord.domain.model.Edge
import com.example.trenord.domain.model.Line
import com.example.trenord.domain.model.RailNetwork
import com.example.trenord.domain.model.Station
import java.io.BufferedReader
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Parser del GTFS "Orario Ferroviario Regionale" (Open Data Lombardia, feed Trenord).
 * Fatti verificati sul feed reale (giugno 2026):
 *  - stop_id = codice ViaggiaTreno (es. S01037 = Rho) → nessuna tabella di mapping;
 *  - trip_short_name = "<route> - <numeroTreno>" (es. "RE_2 - 2273") per i treni,
 *    alfanumerico (es. "1001A") per i bus sostitutivi;
 *  - route_type = 2 per il ferro, 3 per i bus (esclusi);
 *  - calendar_dates.txt (13 MB) non serve al matching → viene saltato.
 */
object GtfsParser {

    fun parse(zipStream: InputStream, nowMs: Long): RailNetwork {
        var routes: List<List<String>> = emptyList()
        var routesHeader: Map<String, Int> = emptyMap()
        var trips: List<List<String>> = emptyList()
        var tripsHeader: Map<String, Int> = emptyMap()
        var stops: List<List<String>> = emptyList()
        var stopsHeader: Map<String, Int> = emptyMap()
        val tripStops = HashMap<String, MutableList<Pair<Int, String>>>()

        ZipInputStream(zipStream.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when (entry.name.substringAfterLast('/')) {
                    "routes.txt" -> readCsv(zip).let { (h, r) -> routesHeader = h; routes = r }
                    "trips.txt" -> readCsv(zip).let { (h, r) -> tripsHeader = h; trips = r }
                    "stops.txt" -> readCsv(zip).let { (h, r) -> stopsHeader = h; stops = r }
                    "stop_times.txt" -> readStopTimes(zip, tripStops)
                    // calendar_dates.txt e gli altri file non servono: skip implicito
                }
            }
        }
        require(routes.isNotEmpty() && trips.isNotEmpty() && stops.isNotEmpty()) {
            "GTFS incompleto: file richiesti mancanti"
        }
        return build(routesHeader, routes, tripsHeader, trips, stopsHeader, stops, tripStops, nowMs)
    }

    private fun build(
        routesHeader: Map<String, Int>, routes: List<List<String>>,
        tripsHeader: Map<String, Int>, trips: List<List<String>>,
        stopsHeader: Map<String, Int>, stops: List<List<String>>,
        tripStops: Map<String, List<Pair<Int, String>>>,
        nowMs: Long,
    ): RailNetwork {
        fun col(h: Map<String, Int>, row: List<String>, name: String): String =
            h[name]?.let { row.getOrNull(it) }?.trim().orEmpty()

        val railRoutes = routes.filter { col(routesHeader, it, "route_type") == "2" }
        val routeIds = railRoutes.map { col(routesHeader, it, "route_id") }.toSet()

        val lineEdges = HashMap<String, MutableSet<Edge>>()
        val bestSequence = HashMap<String, List<String>>()
        val trainToLine = HashMap<Int, String>()
        val trainNumberRegex = Regex("(\\d+)\\s*$")

        for (trip in trips) {
            val routeId = col(tripsHeader, trip, "route_id")
            if (routeId !in routeIds) continue
            val tripId = col(tripsHeader, trip, "trip_id")
            val shortName = col(tripsHeader, trip, "trip_short_name")

            trainNumberRegex.find(shortName)?.groupValues?.get(1)?.toIntOrNull()?.let { num ->
                trainToLine[num] = routeId
            }

            val seq = tripStops[tripId]?.sortedBy { it.first }?.map { it.second } ?: continue
            if (seq.size < 2) continue
            val edges = lineEdges.getOrPut(routeId) { HashSet() }
            for (i in 0 until seq.size - 1) edges += Edge.of(seq[i], seq[i + 1])
            if (seq.size > (bestSequence[routeId]?.size ?: 0)) bestSequence[routeId] = seq
        }

        val lines = railRoutes.associate { r ->
            val id = col(routesHeader, r, "route_id")
            id to Line(
                id = id,
                shortName = col(routesHeader, r, "route_short_name").ifEmpty { id },
                longName = col(routesHeader, r, "route_long_name"),
                colorHex = col(routesHeader, r, "route_color").ifEmpty { null },
                stationIds = bestSequence[id].orEmpty(),
            )
        }

        // Tieni solo le stazioni toccate da linee ferroviarie.
        val usedStations = lineEdges.values.flatten().flatMap { listOf(it.a, it.b) }.toSet() +
            lines.values.flatMap { it.stationIds }
        val stations = stops.mapNotNull { s ->
            val id = col(stopsHeader, s, "stop_id")
            if (id !in usedStations) return@mapNotNull null
            id to Station(
                id = id,
                name = col(stopsHeader, s, "stop_name"),
                lat = col(stopsHeader, s, "stop_lat").toDoubleOrNull() ?: 0.0,
                lon = col(stopsHeader, s, "stop_lon").toDoubleOrNull() ?: 0.0,
            )
        }.toMap()

        return RailNetwork(
            stations = stations,
            lines = lines,
            lineEdges = lineEdges.mapValues { it.value.toSet() },
            trainToLine = trainToLine,
            importedAtMs = nowMs,
        )
    }

    /** Legge un intero file CSV (piccolo) in memoria: header + righe. */
    private fun readCsv(input: InputStream): Pair<Map<String, Int>, List<List<String>>> {
        val reader = input.bufferedReader()
        val headerLine = reader.readLine() ?: return emptyMap<String, Int>() to emptyList()
        val header = splitCsv(headerLine).mapIndexed { i, name -> name.trim().removePrefix("﻿") to i }.toMap()
        val rows = ArrayList<List<String>>()
        reader.forEachLineNoClose { line -> if (line.isNotBlank()) rows += splitCsv(line) }
        return header to rows
    }

    /** stop_times.txt è grande (~3 MB): streaming senza materializzare le righe. */
    private fun readStopTimes(input: InputStream, out: HashMap<String, MutableList<Pair<Int, String>>>) {
        val reader = input.bufferedReader()
        val headerLine = reader.readLine() ?: return
        val header = splitCsv(headerLine).mapIndexed { i, n -> n.trim().removePrefix("﻿") to i }.toMap()
        val iTrip = header["trip_id"] ?: return
        val iStop = header["stop_id"] ?: return
        val iSeq = header["stop_sequence"] ?: return
        reader.forEachLineNoClose { line ->
            if (line.isBlank()) return@forEachLineNoClose
            val f = splitCsv(line)
            val tripId = f.getOrNull(iTrip) ?: return@forEachLineNoClose
            val stopId = f.getOrNull(iStop) ?: return@forEachLineNoClose
            val seq = f.getOrNull(iSeq)?.trim()?.toIntOrNull() ?: return@forEachLineNoClose
            out.getOrPut(tripId) { ArrayList(16) } += seq to stopId
        }
    }

    /** forEachLine chiuderebbe il reader e con esso l'intero ZipInputStream. */
    private inline fun BufferedReader.forEachLineNoClose(action: (String) -> Unit) {
        while (true) action(readLine() ?: break)
    }

    /** Split CSV con supporto ai campi tra virgolette (RFC 4180 minimo). */
    fun splitCsv(line: String): List<String> {
        if ('"' !in line) return line.split(',')
        val fields = ArrayList<String>(8)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { fields += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        fields += sb.toString()
        return fields
    }
}
