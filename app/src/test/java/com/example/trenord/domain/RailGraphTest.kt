package com.example.trenord.domain

import com.example.trenord.domain.graph.RailGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RailGraphTest {

    private val graph = RailGraph(Fixtures.network())

    @Test
    fun `lineB condivide un terzo degli edge di lineA`() {
        val related = graph.relatedLines("lineA")
        val b = related.first { it.lineId == "lineB" }
        assertEquals(1.0 / 3.0, b.overlap, 1e-6)
        assertEquals(1, b.sharedEdges.size)
        assertTrue("s2" in b.sharedStations && "s3" in b.sharedStations)
    }

    @Test
    fun `lineC condivide solo una stazione con lineA`() {
        val c = graph.relatedLines("lineA").first { it.lineId == "lineC" }
        assertEquals(0.0, c.overlap, 1e-6)
        assertEquals(setOf("s4"), c.sharedStations)
    }

    @Test
    fun `le stazioni campione includono i capolinea`() {
        val samples = graph.sampleStations("lineA")
        assertTrue("s1" in samples)
        assertTrue("s4" in samples)
    }

    @Test
    fun `le stazioni intermedie a maggior interscambio sono privilegiate`() {
        // s2 e s3 sono toccate anche da lineB → grado 2.
        val samples = graph.sampleStations("lineA", max = 3)
        assertTrue(samples.containsAll(listOf("s1", "s4")))
        assertTrue(samples.any { it in setOf("s2", "s3") })
    }
}
