package com.example.trenord.data.gtfs

import com.example.trenord.domain.graph.RailGraph
import com.example.trenord.domain.model.RailNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

sealed interface GtfsState {
    data object NotImported : GtfsState
    data class Importing(val step: String) : GtfsState
    data class Ready(val network: RailNetwork, val graph: RailGraph) : GtfsState
    data class Error(val message: String) : GtfsState
}

/**
 * Anagrafica GTFS: download dal portale Open Data Lombardia (feed Trenord,
 * CC BY 4.0), parsing e persistenza come snapshot JSON in filesDir.
 * L'intera anagrafica ferro (~64 linee) sta comodamente in memoria.
 */
class GtfsRepository(
    private val filesDir: File,
    private val client: OkHttpClient,
) {
    companion object {
        const val GTFS_URL = "https://www.dati.lombardia.it/download/3z4k-mxz9/application/zip"
        private const val SNAPSHOT_FILE = "network.json"
        /** Oltre questa età lo snapshot è considerato stantio (il feed cambia ~mensilmente). */
        const val STALE_AFTER_MS = 30L * 24 * 60 * 60 * 1000
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow<GtfsState>(GtfsState.NotImported)
    val state: StateFlow<GtfsState> = _state

    val graphOrNull: RailGraph? get() = (_state.value as? GtfsState.Ready)?.graph

    /** True se esiste un file snapshot su disco (a prescindere dalla sua versione). */
    fun snapshotExists(): Boolean = File(filesDir, SNAPSHOT_FILE).exists()

    /** Carica lo snapshot locale se esiste. Da chiamare all'avvio (fuori dal main thread). */
    suspend fun loadLocal(): Boolean = withContext(Dispatchers.IO) {
        val file = File(filesDir, SNAPSHOT_FILE)
        if (!file.exists()) return@withContext false
        runCatching {
            val network = json.decodeFromString<RailNetwork>(file.readText())
            // Snapshot prodotto da una versione precedente del parser: scartalo,
            // così l'app ri-scarica l'anagrafica con la logica aggiornata.
            if (network.schemaVersion < RailNetwork.CURRENT_SCHEMA) {
                file.delete()
                return@runCatching false
            }
            _state.value = GtfsState.Ready(network, RailGraph(network))
            true
        }.getOrDefault(false)
    }

    fun isStale(): Boolean {
        val ready = _state.value as? GtfsState.Ready ?: return true
        return System.currentTimeMillis() - ready.network.importedAtMs > STALE_AFTER_MS
    }

    /** Scarica e importa il GTFS, aggiornando [state] con il progresso. */
    suspend fun import(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            _state.value = GtfsState.Importing("Download orari da Open Data Lombardia…")
            val request = Request.Builder().url(GTFS_URL).build()
            val network = client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Download GTFS fallito: HTTP ${response.code}" }
                _state.value = GtfsState.Importing("Lettura linee e fermate…")
                GtfsParser.parse(response.body!!.byteStream(), System.currentTimeMillis())
            }
            check(network.lines.isNotEmpty()) { "Nessuna linea ferroviaria nel feed" }
            _state.value = GtfsState.Importing("Salvataggio anagrafica…")
            File(filesDir, SNAPSHOT_FILE).writeText(json.encodeToString(RailNetwork.serializer(), network))
            _state.value = GtfsState.Ready(network, RailGraph(network))
        }.onFailure { e ->
            // Se avevamo già una rete valida, non degradare lo stato.
            val prev = _state.value
            _state.value = if (prev is GtfsState.Ready) prev
            else GtfsState.Error(e.message ?: "Errore sconosciuto durante l'import")
        }.map { }
    }
}
