package com.example.trenord.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.trenord.MainActivity
import com.example.trenord.R
import com.example.trenord.data.prefs.Settings
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.RailNetwork
import com.example.trenord.domain.model.Severity
import kotlinx.serialization.json.Json
import java.io.File
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Notifiche locali sulle transizioni di stato: nuova Issue sopra soglia o
 * aggravamento di una già notificata. Le Issue già notificate (id → severità)
 * sono persistite su file per sopravvivere ai cicli del worker.
 */
class IssueNotifier(private val context: Context, filesDir: File) {

    companion object {
        const val CHANNEL_ALERTS = "line_alerts"
        const val CHANNEL_CRITICAL = "line_alerts_critical"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val notifiedFile = File(filesDir, "notified.json")

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERTS, "Problemi di linea", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Ritardi e problemi sulle linee tracciate" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CRITICAL, "Problemi gravi", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Cancellazioni e problemi gravi sulle linee tracciate" }
        )
    }

    /** Confronta lo stato con quanto già notificato e notifica solo il nuovo/peggiorato. */
    fun notifyNewIssues(healthByLine: Map<String, LineHealth>, network: RailNetwork, settings: Settings) {
        if (!settings.notificationsEnabled) return
        if (settings.peakHoursOnly && !isPeakTime()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val notified = loadNotified().toMutableMap()
        val active = mutableSetOf<String>()

        for ((lineId, health) in healthByLine) {
            val lineName = network.line(lineId)?.shortName ?: lineId
            val newIssues = health.issues.filter { issue ->
                active += issue.id
                issue.severity >= settings.minSeverity &&
                    (notified[issue.id]?.let { issue.severity > it } ?: true)
            }
            if (newIssues.isEmpty()) continue
            newIssues.forEach { notified[it.id] = it.severity }

            val worst = newIssues.maxBy { it.severity }
            val critical = worst.severity >= Severity.HIGH
            val text = newIssues.joinToString("\n") { it.description }
            val intent = PendingIntent.getActivity(
                context, lineId.hashCode(),
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(
                context, if (critical) CHANNEL_CRITICAL else CHANNEL_ALERTS
            )
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Linea $lineName — salute ${health.score}/100")
                .setContentText(newIssues.first().description)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(intent)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(lineId.hashCode(), notification)
        }

        // Dimentica le Issue rientrate: se si ripresentano vanno rinotificate.
        notified.keys.retainAll(active)
        saveNotified(notified)
    }

    private fun isPeakTime(): Boolean {
        val now = ZonedDateTime.now(ZoneId.of("Europe/Rome"))
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        return now.hour in 6..9 || now.hour in 16..19
    }

    private fun loadNotified(): Map<String, Severity> = runCatching {
        if (!notifiedFile.exists()) return emptyMap()
        json.decodeFromString<Map<String, Severity>>(notifiedFile.readText())
    }.getOrDefault(emptyMap())

    private fun saveNotified(map: Map<String, Severity>) {
        runCatching { notifiedFile.writeText(json.encodeToString(map)) }
    }
}
