package com.example.trenord.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.trenord.TrenordApp
import java.util.concurrent.TimeUnit

/**
 * Polling in background delle linee tracciate (~15′, il minimo consentito da
 * Android). Il refresh in foreground resta più frequente; le notifiche partono
 * solo da qui e dalle transizioni rilevate da IssueNotifier.
 */
class LineMonitorWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as TrenordApp
        val container = app.container

        val settings = container.settingsRepository.current()
        if (settings.trackedLineIds.isEmpty()) return Result.success()

        // L'anagrafica deve essere disponibile (import fatto dall'app in foreground).
        if (container.gtfsRepository.graphOrNull == null &&
            !container.gtfsRepository.loadLocal()
        ) return Result.success()

        val health = runCatching { container.lineStatusRepository.refresh(settings.trackedLineIds) }
            .getOrElse { return Result.retry() }

        container.gtfsRepository.graphOrNull?.let { graph ->
            container.issueNotifier.notifyNewIssues(health, graph.network, settings)
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "line-monitor"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<LineMonitorWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
