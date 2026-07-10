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
import com.example.trenord.domain.model.Coverage
import com.example.trenord.domain.model.IssueType
import com.example.trenord.domain.model.LineHealth
import com.example.trenord.domain.model.RailNetwork
import com.example.trenord.domain.model.Relation
import com.example.trenord.domain.model.TrainRef
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

/** Stato persistito tra i cicli del worker per evitare notifiche ripetute. */
@Serializable
private data class NotifierState(
    /** Linee attualmente sotto soglia: si notifica solo alla transizione in ingresso. */
    val belowThreshold: Set<String> = emptySet(),
    /** Per linea, i numeri dei treni cancellati già notificati. */
    val notifiedCancellations: Map<String, List<Int>> = emptyMap(),
)

/**
 * Notifiche locali guidate da due soli eventi, per evitare spam:
 *  1. la salute di una linea tracciata scende **sotto la soglia** impostata;
 *  2. un treno della linea tracciata risulta **cancellato**.
 * Lo stato è persistito su file così da notificare solo le transizioni.
 */
class IssueNotifier(private val context: Context, filesDir: File) {

    companion object {
        const val CHANNEL_SCORE = "line_score"
        const val CHANNEL_CANCELLATION = "line_cancellation"
        /** Isteresi: una volta sotto soglia, si esce solo risalendo di questo margine. */
        private const val HYSTERESIS = 5
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val stateFile = File(filesDir, "notifier_state.json")

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SCORE, "Salute linea sotto soglia", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Avviso quando la salute di una linea tracciata scende sotto la soglia impostata" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CANCELLATION, "Treni cancellati", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Avviso quando un treno della linea tracciata viene cancellato" }
        )
    }

    /** Valuta lo stato corrente e invia solo le notifiche dovute a transizioni. */
    fun evaluate(healthByLine: Map<String, LineHealth>, network: RailNetwork, settings: Settings) {
        if (!settings.notificationsEnabled) return
        if (settings.peakHoursOnly && !isPeakTime()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val state = loadState()
        val newBelow = mutableSetOf<String>()
        val newNotifiedCancellations = mutableMapOf<String, List<Int>>()

        for ((lineId, health) in healthByLine) {
            val lineName = network.line(lineId)?.shortName ?: lineId

            // 1) Soglia di salute. Ignora le linee senza dati (score non affidabile).
            if (health.coverage != Coverage.NO_DATA) {
                val wasBelow = lineId in state.belowThreshold
                // Con isteresi: se ero già sotto, resto "sotto" finché non risalgo oltre soglia+margine.
                val exitLevel = if (wasBelow) settings.scoreThreshold + HYSTERESIS else settings.scoreThreshold
                val isBelow = health.score < exitLevel
                if (isBelow) {
                    newBelow += lineId
                    if (!wasBelow) notifyScore(lineId, lineName, health, settings.scoreThreshold)
                }
            }

            // 2) Cancellazioni sulla linea tracciata.
            val cancelledNow: List<TrainRef> = health.issues
                .filter { it.relation == Relation.ON_TRACKED_LINE && it.type == IssueType.CANCELLATION }
                .flatMap { it.evidence }
                .filter { it.cancelled }
                .distinctBy { it.number }
            val already = state.notifiedCancellations[lineId].orEmpty().toSet()
            val fresh = cancelledNow.filter { it.number !in already }
            if (settings.notifyOnCancellation && fresh.isNotEmpty()) {
                notifyCancellation(lineId, lineName, fresh)
            }
            // Conserva solo i treni ancora cancellati (auto-prune → re-notifica se ricompaiono).
            if (cancelledNow.isNotEmpty()) {
                newNotifiedCancellations[lineId] = cancelledNow.map { it.number }
            }
        }

        saveState(NotifierState(newBelow, newNotifiedCancellations))
    }

    private fun notifyScore(lineId: String, lineName: String, health: LineHealth, threshold: Int) {
        val topIssues = health.issues.take(4).joinToString("\n") { "• ${it.description}" }
        val body = "Salute ${health.score}/100 (soglia $threshold).\n$topIssues"
        notify(
            channelId = CHANNEL_SCORE,
            notificationId = lineId.hashCode(),
            title = "Linea $lineName in difficoltà",
            shortText = "Salute ${health.score}/100 — sotto la soglia di $threshold",
            longText = body,
        )
    }

    private fun notifyCancellation(lineId: String, lineName: String, trains: List<TrainRef>) {
        val lines = trains.joinToString("\n") { t ->
            buildString {
                append("• Treno ${t.number}")
                t.destination?.let { append(" → $it") }
            }
        }
        val title = if (trains.size == 1) "Linea $lineName — treno cancellato"
        else "Linea $lineName — ${trains.size} treni cancellati"
        notify(
            channelId = CHANNEL_CANCELLATION,
            notificationId = lineId.hashCode() + 1,
            title = title,
            shortText = trains.firstOrNull()?.let { "Treno ${it.number}${it.destination?.let { d -> " → $d" } ?: ""} cancellato" }
                ?: "Treno cancellato",
            longText = lines,
        )
    }

    private fun notify(
        channelId: String,
        notificationId: Int,
        title: String,
        shortText: String,
        longText: String,
    ) {
        val intent = PendingIntent.getActivity(
            context, notificationId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(longText))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }

    private fun isPeakTime(): Boolean {
        val now = ZonedDateTime.now(ZoneId.of("Europe/Rome"))
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        return now.hour in 6..9 || now.hour in 16..19
    }

    private fun loadState(): NotifierState = runCatching {
        if (!stateFile.exists()) return NotifierState()
        json.decodeFromString<NotifierState>(stateFile.readText())
    }.getOrDefault(NotifierState())

    private fun saveState(state: NotifierState) {
        runCatching { stateFile.writeText(json.encodeToString(state)) }
    }
}
