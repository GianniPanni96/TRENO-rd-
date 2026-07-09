package com.example.trenord.data.realtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Riga del tabellone partenze/arrivi di ViaggiaTreno.
 * Campi verificati sulla risposta reale dell'endpoint (luglio 2026);
 * tutto nullable con default: il formato non ha contratto.
 */
@Serializable
data class BoardEntryDto(
    val numeroTreno: Int? = null,
    val categoria: String? = null,
    val destinazione: String? = null,
    val origine: String? = null,
    val codOrigine: String? = null,
    val dataPartenzaTreno: Long? = null,
    val orarioPartenza: Long? = null,
    val orarioArrivo: Long? = null,
    val ritardo: Int? = null,
    /** 0 = regolare, 1 = soppresso, ≥2 = riprogrammato/parzialmente soppresso. */
    val provvedimento: Int? = null,
    val nonPartito: Boolean? = null,
    val circolante: Boolean? = null,
    val binarioProgrammatoPartenzaDescrizione: String? = null,
    val binarioEffettivoPartenzaDescrizione: String? = null,
)

@Serializable
data class FermataDto(
    val stazione: String? = null,
    val id: String? = null,
    val programmata: Long? = null,
    val effettiva: Long? = null,
    val ritardo: Int? = null,
    /** 0 = regolare; 3 = fermata soppressa (osservato). */
    val actualFermataType: Int? = null,
    val tipoFermata: String? = null,
)

@Serializable
data class AndamentoDto(
    val fermate: List<FermataDto> = emptyList(),
    val provvedimento: Int? = null,
    val subTitle: String? = null,
    val oraUltimoRilevamento: Long? = null,
    val stazioneUltimoRilevamento: String? = null,
    val ritardo: Int? = null,
)

/**
 * Client per le API non ufficiali di ViaggiaTreno.
 * Base URL attuale (senza il segmento "rest/" delle vecchie documentazioni):
 * http://www.viaggiatreno.it/infomobilitamobile/resteasy/viaggiatreno
 * Nessuna SLA: max 2 richieste concorrenti, cache breve per tabellone.
 */
class ViaggiaTrenoClient(
    private val client: OkHttpClient,
    private val baseUrl: String = "http://www.viaggiatreno.it/infomobilitamobile/resteasy/viaggiatreno",
    private val cacheTtlMs: Long = 45_000,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val semaphore = Semaphore(2)
    private val boardCache = HashMap<String, Pair<Long, List<BoardEntryDto>>>()
    private val zone: ZoneId = ZoneId.of("Europe/Rome")
    private val dateFormatter = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss", Locale.US)

    /** Formato data dei tabelloni: "Thu Jul 09 2026 16:30:00 GMT+0200". */
    internal fun boardDate(now: ZonedDateTime = ZonedDateTime.now(zone)): String {
        val offset = now.offset.id.replace(":", "") // "+02:00" → "+0200"
        return "${now.format(dateFormatter)} GMT$offset"
    }

    suspend fun departures(stationCode: String): List<BoardEntryDto> =
        board("partenze", stationCode)

    suspend fun arrivals(stationCode: String): List<BoardEntryDto> =
        board("arrivi", stationCode)

    private suspend fun board(kind: String, stationCode: String): List<BoardEntryDto> {
        val cacheKey = "$kind/$stationCode"
        synchronized(boardCache) {
            boardCache[cacheKey]?.let { (ts, data) ->
                if (System.currentTimeMillis() - ts < cacheTtlMs) return data
            }
        }
        val body = get("$kind/$stationCode/${boardDate()}") ?: return emptyList()
        val entries = runCatching { json.decodeFromString<List<BoardEntryDto>>(body) }
            .getOrDefault(emptyList())
        synchronized(boardCache) { boardCache[cacheKey] = System.currentTimeMillis() to entries }
        return entries
    }

    /**
     * Risolve un numero treno in (codice stazione origine, timestamp partenza),
     * necessari per andamentoTreno. Risposta testuale:
     * "2273 - MILANO PORTA GARIBALDI - 09/07/26|2273-S01645-1783548000000"
     */
    suspend fun resolveTrain(trainNumber: Int): Pair<String, Long>? {
        val body = get("cercaNumeroTrenoTrenoAutocomplete/$trainNumber") ?: return null
        val payload = body.lineSequence()
            .firstOrNull { '|' in it }?.substringAfter('|')?.trim() ?: return null
        val bits = payload.split('-')
        if (bits.size < 3) return null
        val originCode = bits[1].trim()
        val departureMs = bits[2].trim().toLongOrNull() ?: return null
        return originCode to departureMs
    }

    /** Dettaglio corsa, per drill-down: dove si trova il treno e i ritardi per fermata. */
    suspend fun trainDetail(originCode: String, trainNumber: Int, departureDateMs: Long): AndamentoDto? {
        val body = get("andamentoTreno/$originCode/$trainNumber/$departureDateMs") ?: return null
        return runCatching { json.decodeFromString<AndamentoDto>(body) }.getOrNull()
    }

    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        semaphore.withPermit {
            runCatching {
                // encodedPath: le date contengono spazi (→ %20) ma '+' va lasciato letterale.
                val url = baseUrl.toHttpUrl().newBuilder()
                    .addEncodedPathSegments(
                        path.split('/').joinToString("/") { seg -> seg.replace(" ", "%20") }
                    )
                    .build()
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val text = resp.body?.string()
                    if (text.isNullOrBlank()) null else text
                }
            }.getOrNull()
        }
    }
}
