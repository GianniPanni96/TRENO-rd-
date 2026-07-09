package com.example.trenord.domain

import com.example.trenord.domain.Fixtures.NOW
import com.example.trenord.domain.Fixtures.call
import com.example.trenord.domain.graph.RailGraph
import com.example.trenord.domain.model.IssueType
import com.example.trenord.domain.model.Relation
import com.example.trenord.domain.scoring.IssueEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueEngineTest {

    private val graph = RailGraph(Fixtures.network())
    private val engine = IssueEngine()

    @Test
    fun `linea in orario, nessun problema`() {
        val calls = listOf(
            call(100, "lineA", "s1", delayMin = 0),
            call(101, "lineA", "s2", delayMin = 2),
        )
        assertTrue(engine.compute("lineA", calls, graph, NOW).isEmpty())
    }

    @Test
    fun `cancellazione sulla linea tracciata`() {
        val issues = engine.compute("lineA", listOf(call(100, "lineA", "s2", cancelled = true)), graph, NOW)
        assertEquals(1, issues.size)
        assertEquals(IssueType.CANCELLATION, issues[0].type)
        assertEquals(Relation.ON_TRACKED_LINE, issues[0].relation)
        assertEquals(listOf(100), issues[0].evidence.map { it.number })
    }

    @Test
    fun `ritardo su linea correlata classificato come tratto condiviso`() {
        val issues = engine.compute("lineA", listOf(call(200, "lineB", "s2", delayMin = 25)), graph, NOW)
        assertEquals(1, issues.size)
        assertEquals(Relation.SHARED_SEGMENT, issues[0].relation)
        assertEquals("lineB", issues[0].sourceLineId)
        assertEquals(1.0 / 3.0, issues[0].overlap, 1e-6)
    }

    @Test
    fun `problema su linea con sola stazione in comune pesa come stazione condivisa`() {
        val issues = engine.compute("lineA", listOf(call(300, "lineC", "s4", cancelled = true)), graph, NOW)
        assertEquals(1, issues.size)
        assertEquals(Relation.SHARED_STATION, issues[0].relation)
    }

    @Test
    fun `treno sconosciuto poco in ritardo viene ignorato`() {
        val issues = engine.compute("lineA", listOf(call(999, null, "s2", delayMin = 8)), graph, NOW)
        assertTrue(issues.isEmpty())
    }

    @Test
    fun `lo stesso treno su piu tabelloni conta una volta con il ritardo peggiore`() {
        val calls = listOf(
            call(100, "lineA", "s1", delayMin = 10),
            call(100, "lineA", "s3", delayMin = 35),
        )
        val issues = engine.compute("lineA", calls, graph, NOW)
        assertEquals(1, issues.size)
        assertEquals(IssueType.HEAVY_DELAY, issues[0].type)
        assertEquals(1, issues[0].evidence.size)
        assertEquals(35, issues[0].evidence[0].delayMin)
    }

    @Test
    fun `evento di rete inferito con piu linee in forte difficolta`() {
        val calls = listOf(
            call(100, "lineA", "s2", delayMin = 40),
            call(101, "lineA", "s3", cancelled = true),
            call(200, "lineB", "s2", delayMin = 45),
        )
        val issues = engine.compute("lineA", calls, graph, NOW)
        val event = issues.first { it.type == IssueType.NETWORK_EVENT }
        assertTrue(event.evidence.size >= 3)
        // Localizzato sul tratto condiviso s2—s3.
        assertTrue(event.affectedStationIds.containsAll(listOf("s2", "s3")))
    }

    @Test
    fun `firstSeen preservato tra refresh successivi`() {
        val first = engine.compute("lineA", listOf(call(100, "lineA", "s2", cancelled = true)), graph, NOW)
        val later = engine.compute(
            "lineA", listOf(call(100, "lineA", "s2", cancelled = true)), graph,
            NOW + 600_000, previousIssues = first.associateBy { it.id },
        )
        assertEquals(NOW, later[0].firstSeenMs)
        assertEquals(NOW + 600_000, later[0].lastSeenMs)
    }

    @Test
    fun `cambio binario rilevato solo sulla linea tracciata`() {
        val calls = listOf(
            call(100, "lineA", "s2", plannedPlatform = "3", actualPlatform = "5", departed = false),
            call(200, "lineB", "s2", plannedPlatform = "1", actualPlatform = "2", departed = false),
        )
        val issues = engine.compute("lineA", calls, graph, NOW)
        assertEquals(1, issues.count { it.type == IssueType.PLATFORM_CHANGE })
        assertEquals("lineA", issues.first { it.type == IssueType.PLATFORM_CHANGE }.sourceLineId)
    }
}
