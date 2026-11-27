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
 *  - route_type = 2 per il ferro, 3 per bus e sostitutivi; alcune linee ferroviarie
 *    reali (es. R23, RE_4) sono erroneamente marcate route_type = 3 nel feed: vanno
 *    incluse se hanno trip in formato "<route> - <numeroTreno>" (i bus TN_Bus hanno
 *    trip_short_name senza " - ");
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

        // route_type è poco affidabile: il feed marca alcune linee ferroviarie reali
        // come bus (route_type = 3). Una route è ferroviaria se è route_type = 2
        // oppure se ha almeno un trip in formato "<route> - <numeroTreno>".
        val trainTripRoutes = trips
            .filter { col(tripsHeader, it, "trip_short_name").contains(" - ") }
            .map { col(tripsHeader, it, "route_id") }
            .toSet()
        val railRoutes = routes.filter {
            col(routesHeader, it, "route_type") == "2" ||
            col(routesHeader, it, "route_id") in trainTripRoutes
        }
        val routeIds = railRoutes.map { col(routesHeader, it, "route_id") }.toSet()

        val lineEdges = HashMap<String, MutableSet<Edge>>()
        val routeTripSeqs = HashMap<String, MutableList<List<String>>>()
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
            routeTripSeqs.getOrPut(routeId) { mutableListOf() }.add(seq)
        }

        // La sequenza rappresentativa della linea NON è il trip più lungo: su molte
        // linee nessun singolo trip la percorre tutta (corse limitate, capolinea
        // intermedi, espressi che saltano fermate). Va ricostruita fondendo tutti
        // i trip in un ordine di consenso (vedi buildLineSequence).
        val bestSequence = routeTripSeqs.mapValues { buildLineSequence(it.value) }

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
            schemaVersion = RailNetwork.CURRENT_SCHEMA,
        )
    }

    /**
     * Ricostruisce l'ordine completo delle stazioni di una linea a partire da
     * tutti i suoi trip (spesso parziali). Metodo a consenso:
     *  - parte dal trip più lungo come sistema di riferimento delle posizioni;
     *  - per ogni altro trip che condivide ≥2 stazioni con le posizioni note, lo
     *    orienta nella stessa direzione e proietta (fit lineare indice→posizione)
     *    le sue stazioni, mediando con eventuali posizioni già assegnate;
     *  - itera più volte così i segmenti lato Milano entrano nel riferimento e i
     *    trip che li toccano si agganciano nei giri successivi;
     *  - infine ordina le stazioni per posizione.
     * Gli espressi che saltano fermate (archi "scorciatoia") restano coerenti con
     * l'ordine e non introducono stazioni sbagliate.
     */
    internal fun buildLineSequence(trips: List<List<String>>): List<String> {
        val clean = trips.filter { it.size >= 2 }
        if (clean.isEmpty()) return trips.flatten().distinct()
        if (clean.size == 1) return clean[0]

        val pos = HashMap<String, Double>()
        clean.maxByOrNull { it.size }!!.forEachIndexed { i, s -> pos[s] = i.toDouble() }

        val ordered = clean.sortedByDescending { it.size }
        repeat(8) {
            for (trip in ordered) {
                val sharedIdx = trip.mapIndexedNotNull { idx, s -> pos[s]?.let { idx to it } }
                if (sharedIdx.size < 2) continue
                // Se le posizioni note lungo il trip sono decrescenti, il trip va
                // nel verso opposto al riferimento: invertilo.
                val spanTooFlat = kotlin.math.abs(sharedIdx.first().second - sharedIdx.last().second) < 1e-6
                if (spanTooFlat) continue
                val descending = sharedIdx.first().second > sharedIdx.last().second
                val t = if (descending) trip.asReversed() else trip
                val sh = t.mapIndexedNotNull { idx, s -> pos[s]?.let { idx.toDouble() to it } }
                val fit = linearFit(sh) ?: continue
                t.forEachIndexed { idx, s ->
                    val projected = fit.first * idx + fit.second
                    pos[s] = pos[s]?.let { (it + projected) / 2.0 } ?: projected
                }
            }
        }

        // Ultima risorsa: stazioni di trip mai orientati (1 sola in comune),
        // agganciate vicino alla loro ancora nota mantenendo l'ordine interno.
        for (trip in ordered) {
            if (trip.all { it in pos } || trip.none { it in pos }) continue
            val anchorIdx = trip.indexOfFirst { it in pos }
            val base = pos[trip[anchorIdx]]!!
            trip.forEachIndexed { idx, s -> if (s !in pos) pos[s] = base + (idx - anchorIdx) * 0.01 }
        }

        return pos.entries.sortedBy { it.value }.map { it.key }
    }

    /** Minimi quadrati: ritorna (pendenza, intercetta) di pos ≈ a·indice + b, o null. */
    private fun linearFit(points: List<Pair<Double, Double>>): Pair<Double, Double>? {
        val n = points.size
        if (n < 2) return null
        val sx = points.sumOf { it.first }
        val sy = points.sumOf { it.second }
        val sxx = points.sumOf { it.first * it.first }
        val sxy = points.sumOf { it.first * it.second }
        val denom = n * sxx - sx * sx
        if (kotlin.math.abs(denom) < 1e-9) return null
        val a = (n * sxy - sx * sy) / denom
        val b = (sy - a * sx) / n
        return a to b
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
