package com.example.trenord.data

import com.example.trenord.data.gtfs.GtfsParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GtfsParserTest {

    @Test
    fun `split csv gestisce campi tra virgolette`() {
        assertEquals(listOf("a", "b,c", "d\"e"), GtfsParser.splitCsv("a,\"b,c\",\"d\"\"e\""))
        assertEquals(listOf("x", "", "z"), GtfsParser.splitCsv("x,,z"))
    }

    @Test
    fun `sequenza linea fonde due segmenti parziali sovrapposti`() {
        // Nessun trip percorre A..F: uno fa A-D, l'altro C-F (come la R23).
        val seq = GtfsParser.buildLineSequence(
            listOf(
                listOf("A", "B", "C", "D"),
                listOf("C", "D", "E", "F"),
            )
        )
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), seq)
    }

    @Test
    fun `sequenza linea orienta i trip nel verso opposto`() {
        val seq = GtfsParser.buildLineSequence(
            listOf(
                listOf("A", "B", "C", "D"),
                listOf("F", "E", "D", "C"), // stesso segmento, direzione invertita
            )
        )
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), seq)
    }

    @Test
    fun `espresso skip-stop non altera l'ordine ne perde fermate`() {
        val seq = GtfsParser.buildLineSequence(
            listOf(
                listOf("A", "B", "C", "D", "E"),
                listOf("A", "C", "E"), // espresso che salta B e D
            )
        )
        assertEquals(listOf("A", "B", "C", "D", "E"), seq)
    }

    @Test
    fun `parse costruisce rete con edge e numeri treno`() {
        val zip = buildGtfsZip(
            routes = """
                route_id,agency_id,route_short_name,route_long_name,route_color,route_text_color,route_type
                S5,1,S5,Varese-Milano,f39123,FFFFFF,2
                TN_Bus,1,TN Bus,Bus sostitutivi,006633,FFFFFF,3
            """.trimIndent(),
            trips = """
                trip_id,route_id,trip_short_name,service_id
                t1,S5,S5 - 11813,sv1
                t2,TN_Bus,1001A,sv2
            """.trimIndent(),
            stops = """
                stop_id,stop_name,stop_lat,stop_lon
                S001,Alfa,45.0,9.0
                S002,Beta,45.1,9.1
                S003,Gamma,45.2,9.2
                S009,SoloBus,45.9,9.9
            """.trimIndent(),
            stopTimes = """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence
                t1,06:00:00,06:00:00,S001,1
                t1,06:10:00,06:11:00,S002,2
                t1,06:20:00,06:20:00,S003,3
                t2,07:00:00,07:00:00,S009,1
                t2,07:30:00,07:30:00,S001,2
            """.trimIndent(),
        )

        val network = GtfsParser.parse(zip.inputStream(), nowMs = 42L)

        assertEquals(setOf("S5"), network.lines.keys)               // bus esclusi
        assertEquals(listOf("S001", "S002", "S003"), network.lines["S5"]!!.stationIds)
        assertEquals(2, network.lineEdges["S5"]!!.size)
        assertEquals("S5", network.trainToLine[11813])              // numero estratto
        assertEquals(setOf("S001", "S002", "S003"), network.stations.keys) // stazione solo-bus esclusa
    }

    private fun buildGtfsZip(routes: String, trips: String, stops: String, stopTimes: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            mapOf(
                "routes.txt" to routes, "trips.txt" to trips,
                "stops.txt" to stops, "stop_times.txt" to stopTimes,
            ).forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
