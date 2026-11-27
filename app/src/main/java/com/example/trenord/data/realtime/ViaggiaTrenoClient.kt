package com.example.trenord.data.realtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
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

/** Esito dell'ultima interazione con ViaggiaTreno, per spiegare in UI l'assenza di dati. */
enum class RealtimeStatus {
    /** Nessuna richiesta ancora effettuata. */
    UNKNOWN,
    OK,
    /** HTTP 403: il WAF del servizio respinge le richieste dell'app. */
    ACCESS_DENIED,
    /** Errore di rete (DNS, timeout, connessione assente). */
    UNREACHABLE,
    /** Altra risposta non valida (es. 404, 5xx). */
    ERROR,
}

data class RealtimeSourceState(
    val status: RealtimeStatus = RealtimeStatus.UNKNOWN,
    val httpCode: Int? = null,
    val atMs: Long = 0L,
)

/**
 * Client per le API non ufficiali di ViaggiaTreno.
 * Base URL attuale (senza il segmento "rest/" delle vecchie documentazioni):
 * http://www.viaggiatreno.it/infomobilitamobile/resteasy/viaggiatreno
 * Nessuna SLA: max 2 richieste concorrenti, cache breve per tabellone.
 *
 * Da novembre 2026 il servizio è protetto da un WAF Akamai che risponde 403 ai
 * client non-browser. L'app si presenta come un browser Chrome per superare il
 * filtro; se il WAF cambia politica lo stato in [state] lo segnala comunque.
 */
class ViaggiaTrenoClient(
    private val client: OkHttpClient,
    private val baseUrl: String = "http://www.viaggiatreno.it/infomobilitamobile/resteasy/viaggiatreno",
    private val cacheTtlMs: Long = 45_000,
) {
    private val _state = MutableStateFlow(RealtimeSourceState())
    val state: StateFlow<RealtimeSourceState> = _state

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val semaphore = Semaphore(2)
    private val boardCache = HashMap<String, Pair<Long, List<BoardEntryDto>>>()
    private val zone: ZoneId = ZoneId.of("Europe/Rome")
    private val dateFormatter = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss", Locale.US)

    /** Header che fanno apparire la richiesta come una normale pagina Chrome. */
    private fun browserRequest(url: okhttp3.HttpUrl): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "it-IT,it;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Connection", "keep-alive")
            .header("Upgrade-Insecure-Requests", "1")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-User", "?1")
            .build()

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
                client.newCall(browserRequest(url)).execute().use { resp ->
                    val now = System.currentTimeMillis()
                    when {
                        resp.code == 403 -> {
                            _state.value = RealtimeSourceState(RealtimeStatus.ACCESS_DENIED, 403, now)
                            null
                        }
                        resp.isSuccessful -> {
                            // 204 (andamentoTreno senza dettagli) è un esito normale.
                            _state.value = RealtimeSourceState(RealtimeStatus.OK, resp.code, now)
                            val text = resp.body?.string()
                            if (text.isNullOrBlank()) null else text
                        }
                        else -> {
                            _state.value = RealtimeSourceState(RealtimeStatus.ERROR, resp.code, now)
                            null
                        }
                    }
                }
            }.onFailure { e ->
                if (e is IOException) {
                    _state.value = RealtimeSourceState(RealtimeStatus.UNREACHABLE, null, System.currentTimeMillis())
                }
            }.getOrNull()
        }
    }
}
