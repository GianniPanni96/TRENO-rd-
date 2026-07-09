package com.example.trenord.domain.scoring

import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.HealthBucket
import com.example.trenord.domain.model.Issue
import com.example.trenord.domain.model.IssueType
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.Relation
import kotlin.math.roundToInt

/**
 * Deriva l'indice di salute (0–100) dall'elenco dei problemi — mai il
 * contrario: ogni punto perso è riconducibile a una [Issue] visibile in UI.
 */
class HealthScorer {

    fun score(
        lineId: String,
        issues: List<Issue>,
        coverage: Coverage,
        observedTrains: Int,
        nowMs: Long,
    ): LineHealth {
        var penalty = 0.0
        for (issue in issues) {
            penalty += penaltyOf(issue)
        }
        val score = (100.0 - penalty).roundToInt().coerceIn(0, 100)
        val bucket = when {
            coverage == Coverage.NO_DATA -> HealthBucket.UNKNOWN
            score >= 90 -> HealthBucket.REGULAR
            score >= 70 -> HealthBucket.MINOR_ISSUES
            score >= 40 -> HealthBucket.CRITICAL
            else -> HealthBucket.COMPROMISED
        }
        return LineHealth(
            lineId = lineId,
            score = score,
            bucket = bucket,
            coverage = coverage,
            issues = issues,
            observedTrains = observedTrains,
            updatedAtMs = nowMs,
        )
    }

    private fun penaltyOf(issue: Issue): Double {
        // Peso per singolo treno coinvolto; oltre 5 evidenze l'informazione è
        // già "linea compromessa", non serve far crollare lo score linearmente.
        val perTrain = when (issue.type) {
            IssueType.CANCELLATION -> 22.0
            IssueType.PARTIAL_CANCELLATION -> 10.0
            IssueType.HEAVY_DELAY -> 12.0
            IssueType.DELAY -> {
                val avg = issue.evidence.map { it.delayMin }.average().takeIf { !it.isNaN() } ?: 0.0
                if (avg >= 15) 6.0 else 2.0
            }
            IssueType.PLATFORM_CHANGE -> 1.0
            IssueType.NETWORK_EVENT -> 15.0
            IssueType.NO_DATA -> 0.0
        }
        val count = if (issue.type == IssueType.NETWORK_EVENT) 1
        else issue.evidence.size.coerceIn(1, 5)

        val relationFactor = when (issue.relation) {
            Relation.ON_TRACKED_LINE -> 1.0
            Relation.SHARED_SEGMENT -> issue.overlap.coerceIn(0.2, 0.8)
            Relation.SHARED_STATION -> 0.15
        }
        val persistenceHours = ((issue.lastSeenMs - issue.firstSeenMs).coerceAtLeast(0)) / 3_600_000.0
        val persistenceFactor = 1.0 + persistenceHours.coerceAtMost(1.0) * 0.5

        return perTrain * count * relationFactor * persistenceFactor
    }
}
