package com.example.trenord.domain

import com.example.trenord.domain.Fixtures.NOW
import com.example.trenord.domain.Fixtures.call
import com.example.trenord.domain.graph.RailGraph
import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.HealthBucket
import com.example.trenord.domain.scoring.HealthScorer
import com.example.trenord.domain.scoring.IssueEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthScorerTest {

    private val graph = RailGraph(Fixtures.network())
    private val engine = IssueEngine()
    private val scorer = HealthScorer()

    private fun scoreOf(calls: List<com.example.trenord.domain.model.StationCall>): Int {
        val issues = engine.compute("lineA", calls, graph, NOW)
        return scorer.score("lineA", issues, Coverage.FULL, calls.size, NOW).score
    }

    @Test
    fun `nessun problema, punteggio pieno`() {
        val health = scorer.score("lineA", emptyList(), Coverage.FULL, 5, NOW)
        assertEquals(100, health.score)
        assertEquals(HealthBucket.REGULAR, health.bucket)
    }

    @Test
    fun `cancellazioni multiple portano in fascia critica`() {
        val score = scoreOf(listOf(
            call(100, "lineA", "s2", cancelled = true),
            call(101, "lineA", "s3", cancelled = true),
        ))
        assertTrue("score=$score", score < 70)
    }

    @Test
    fun `stesso problema sul tratto condiviso pesa meno che sulla linea`() {
        val onTracked = scoreOf(listOf(call(100, "lineA", "s2", delayMin = 35)))
        val onShared = scoreOf(listOf(call(200, "lineB", "s2", delayMin = 35)))
        assertTrue("tracked=$onTracked shared=$onShared", onShared > onTracked)
    }

    @Test
    fun `sola stazione condivisa pesa meno del tratto condiviso`() {
        val shared = scoreOf(listOf(call(200, "lineB", "s2", cancelled = true)))
        val stationOnly = scoreOf(listOf(call(300, "lineC", "s4", cancelled = true)))
        assertTrue("station=$stationOnly shared=$shared", stationOnly > shared)
    }

    @Test
    fun `senza dati il bucket e sconosciuto`() {
        val health = scorer.score("lineA", emptyList(), Coverage.NO_DATA, 0, NOW)
        assertEquals(HealthBucket.UNKNOWN, health.bucket)
    }

    @Test
    fun `il punteggio non scende sotto zero`() {
        val calls = (0..9).map { call(100 + it % 3, "lineA", "s2", cancelled = true) } +
            listOf(call(200, "lineB", "s2", cancelled = true), call(201, "lineB", "s3", delayMin = 50))
        val issues = engine.compute("lineA", calls, graph, NOW)
        val health = scorer.score("lineA", issues, Coverage.FULL, calls.size, NOW)
        assertTrue(health.score in 0..100)
        assertEquals(HealthBucket.COMPROMISED, health.bucket)
    }
}
