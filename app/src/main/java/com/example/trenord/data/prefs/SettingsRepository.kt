package com.example.trenord.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.trenord.domain.model.Severity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class Settings(
    val trackedLineIds: Set<String> = emptySet(),
    val notificationsEnabled: Boolean = true,
    /** Severità minima per notificare. */
    val minSeverity: Severity = Severity.MEDIUM,
    /** Se attivo, notifiche solo in fascia pendolare (6–10 e 16–20, lun–ven). */
    val peakHoursOnly: Boolean = false,
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val TRACKED = stringSetPreferencesKey("tracked_line_ids")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val MIN_SEVERITY = stringPreferencesKey("min_severity")
        val PEAK_ONLY = booleanPreferencesKey("peak_hours_only")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            trackedLineIds = p[Keys.TRACKED] ?: emptySet(),
            notificationsEnabled = p[Keys.NOTIFICATIONS] ?: true,
            minSeverity = p[Keys.MIN_SEVERITY]?.let { runCatching { Severity.valueOf(it) }.getOrNull() }
                ?: Severity.MEDIUM,
            peakHoursOnly = p[Keys.PEAK_ONLY] ?: false,
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun setTracked(lineId: String, tracked: Boolean) {
        context.dataStore.edit { p ->
            val cur = p[Keys.TRACKED] ?: emptySet()
            p[Keys.TRACKED] = if (tracked) cur + lineId else cur - lineId
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setMinSeverity(severity: Severity) {
        context.dataStore.edit { it[Keys.MIN_SEVERITY] = severity.name }
    }

    suspend fun setPeakHoursOnly(peakOnly: Boolean) {
        context.dataStore.edit { it[Keys.PEAK_ONLY] = peakOnly }
    }
}
