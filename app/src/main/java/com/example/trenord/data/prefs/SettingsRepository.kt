package com.example.trenord.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.trenord.domain.model.FavoriteStation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class Settings(
    val trackedLineIds: Set<String> = emptySet(),
    val notificationsEnabled: Boolean = true,
    /** Notifica quando la salute della linea scende sotto questo valore (0–100). */
    val scoreThreshold: Int = 70,
    /** Notifica quando un treno della linea tracciata viene cancellato. */
    val notifyOnCancellation: Boolean = true,
    /** Se attivo, notifiche solo in fascia pendolare (6–10 e 16–20, lun–ven). */
    val peakHoursOnly: Boolean = false,
    val favorites: List<FavoriteStation> = emptyList(),
)

class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val TRACKED = stringSetPreferencesKey("tracked_line_ids")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val SCORE_THRESHOLD = intPreferencesKey("score_threshold")
        val NOTIFY_CANCELLATION = booleanPreferencesKey("notify_on_cancellation")
        val PEAK_ONLY = booleanPreferencesKey("peak_hours_only")
        val FAVORITES = stringPreferencesKey("favorites_json")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            trackedLineIds = p[Keys.TRACKED] ?: emptySet(),
            notificationsEnabled = p[Keys.NOTIFICATIONS] ?: true,
            scoreThreshold = (p[Keys.SCORE_THRESHOLD] ?: 70).coerceIn(0, 100),
            notifyOnCancellation = p[Keys.NOTIFY_CANCELLATION] ?: true,
            peakHoursOnly = p[Keys.PEAK_ONLY] ?: false,
            favorites = decodeFavorites(p[Keys.FAVORITES]),
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun setTracked(lineId: String, tracked: Boolean) {
        context.dataStore.edit { p ->
            val cur = p[Keys.TRACKED] ?: emptySet()
            p[Keys.TRACKED] = if (tracked) cur + lineId else cur - lineId
            // Se smetto di tracciare una linea, rimuovo anche i suoi preferiti.
            if (!tracked) {
                val favs = decodeFavorites(p[Keys.FAVORITES]).filterNot { it.lineId == lineId }
                p[Keys.FAVORITES] = json.encodeToString(favs)
            }
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setScoreThreshold(threshold: Int) {
        context.dataStore.edit { it[Keys.SCORE_THRESHOLD] = threshold.coerceIn(0, 100) }
    }

    suspend fun setNotifyOnCancellation(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFY_CANCELLATION] = enabled }
    }

    suspend fun setPeakHoursOnly(peakOnly: Boolean) {
        context.dataStore.edit { it[Keys.PEAK_ONLY] = peakOnly }
    }

    suspend fun addFavorite(favorite: FavoriteStation) {
        context.dataStore.edit { p ->
            val cur = decodeFavorites(p[Keys.FAVORITES]).toMutableList()
            cur.removeAll { it.id == favorite.id }
            cur += favorite
            p[Keys.FAVORITES] = json.encodeToString(cur)
        }
    }

    suspend fun removeFavorite(favoriteId: String) {
        context.dataStore.edit { p ->
            val cur = decodeFavorites(p[Keys.FAVORITES]).filterNot { it.id == favoriteId }
            p[Keys.FAVORITES] = json.encodeToString(cur)
        }
    }

    private fun decodeFavorites(raw: String?): List<FavoriteStation> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<FavoriteStation>>(raw) }.getOrDefault(emptyList())
    }
}
