# 02 — Architettura

## 1. ⚠️ Miglioria principale rispetto a GPT: niente backend nell'MVP

GPT propone subito un backend aggregatore. È la destinazione giusta a lungo termine, ma
per l'MVP è un costo (hosting, ops, sicurezza) che non serve: tutto ciò che fa
l'aggregatore — scaricare tabelloni, incrociarli col grafo, calcolare lo score — può
girare **on-device**. La strategia a tabelloni (doc. 01 §2) tiene il numero di richieste
basso, quindi anche il polling dal telefono è sostenibile.

Approccio a fasi:

- **Fase A (MVP, on-device)**: repository Android che interroga direttamente le sorgenti,
  Room come cache/storage, WorkManager per il polling in background, notifiche locali.
  Limite noto e accettato: Android non garantisce polling sotto i ~15 minuti in
  background (Doze/App Standby) → gli alert hanno latenza fino a ~15–20 min. Con l'app in
  foreground il refresh è invece frequente.
- **Fase B (backend opzionale)**: quando servono alert push rapidi, storico
  multi-giorno o si supera la scala che il polling on-device sostiene, la stessa logica di
  aggregazione (già isolata in un modulo Kotlin puro) si sposta server-side + FCM.
  L'app cambia solo l'implementazione del repository.

Regola architetturale che rende possibile la Fase B: **il motore di aggregazione/scoring
non deve dipendere da Android** (modulo Kotlin puro, testabile su JVM).

## 2. Struttura a layer (single-module con package separati, per ora)

```
com.example.trenord
├── data
│   ├── gtfs        # import GTFS statico → Room (anagrafica + grafo)
│   ├── realtime    # RealtimeSource: ViaggiaTrenoSource (poi E015Source, ...)
│   ├── db          # Room: entità, DAO
│   └── repo        # LineStatusRepository: orchestrazione fonti → dominio
├── domain          # ← Kotlin puro, nessuna dipendenza Android
│   ├── model       # Line, Segment, StationCall, Issue, LineHealth
│   ├── graph       # costruzione/query grafo di condivisione
│   └── scoring     # motore problemi + indice di salute
├── work            # WorkManager: polling periodico, trigger notifiche
├── notifications
└── ui              # Compose: onboarding, home linee, dettaglio linea, impostazioni
```

(Se il progetto cresce, `domain` diventa un modulo Gradle `:core` separato.)

## 3. Modello di dominio

### Anagrafica (da GTFS, semi-statica, in Room)

- `Station(id, nome, lat, lon)` — **verificato in M1**: nel feed GTFS Trenord gli
  `stop_id` sono già i codici ViaggiaTreno (`S0xxxx`), quindi la tabella di mapping
  prevista non serve: l'id è unico e condiviso tra le due fonti.
- `Line(id, nome, es. "S5", "RE Milano–Varese")` con sequenza ordinata di stazioni.
- `Edge(stazioneA, stazioneB)` — coppia di stazioni **consecutive** in almeno un trip.
- `LineEdge(lineId, edgeId, ordine)` — quali edge compongono ogni linea.

### Grafo di condivisione (precalcolato all'import GTFS)

- **Tratto condiviso**: `Edge` appartenente a ≥ 2 linee.
- **Stazione condivisa**: stazione toccata da ≥ 2 linee.
- Per ogni linea si precalcolano le **linee correlate** con il rispettivo grado di
  sovrapposizione: `overlap(A,B) = |edges(A) ∩ edges(B)| / |edges(A)|`, più il flag
  "solo stazioni in comune" (interscambio senza binari condivisi, peso minore).

### Stato realtime (dal polling, effimero + breve storico)

- `StationCall(treno, categoria/lineaInferita, stazione, orarioProgrammato,
  ritardoMin, binarioProgrammato/Effettivo, soppresso, timestampRilevazione)`
  — una riga di tabellone normalizzata.
- L'assegnazione treno→linea si fa incrociando numero/categoria/destinazione del
  tabellone con i trip GTFS (per orario e percorso).

### Problemi (il cuore del requisito "elenco dettagliato")

Ogni problema è un oggetto esplicito, ispirato a GTFS-RT `Alert`:

```kotlin
data class Issue(
    val id: String,
    val type: IssueType,          // DELAY, HEAVY_DELAY, CANCELLATION,
                                  // PLATFORM_CHANGE, NETWORK_EVENT (inferito), NO_DATA
    val severity: Severity,       // LOW / MEDIUM / HIGH / CRITICAL
    val sourceLine: LineRef,      // linea su cui è stato osservato
    val relation: Relation,       // ON_TRACKED_LINE | SHARED_SEGMENT | SHARED_STATION
    val affectedEdges: List<EdgeRef>,   // localizzazione sulla tratta (se nota)
    val affectedStations: List<StationRef>,
    val evidence: List<TrainRef>, // treni osservati (numero, ritardo, soppresso)
    val firstSeen: Instant,
    val lastSeen: Instant,        // persistenza → pesa nello score
    val description: String       // testo leggibile per la UI
)
```

La UI del dettaglio linea mostra questa lista raggruppata per `relation`:
1. **Problemi sulla linea tracciata** (relation = ON_TRACKED_LINE)
2. **Problemi su tratti condivisi** ("la S6 accumula +25' tra Rho e Pregnana, tratto che
   percorri anche tu") — relation = SHARED_SEGMENT
3. **Problemi in stazioni condivise** (peso minore) — relation = SHARED_STATION

### Inferenza degli eventi di rete (senza feed RFI, in MVP)

Regola: se su uno stesso `Edge` ≥ N treni (anche di linee diverse) mostrano ritardo
crescente o soppressione nella stessa finestra temporale → si genera un unico
`Issue(type = NETWORK_EVENT, affectedEdges = [quel tratto])` che aggrega le evidenze,
invece di N problemi separati. Questo dà "probabile guasto/rallentamento tra X e Y" senza
alcuna fonte testuale. I feed RFI/Trenord (M6) andranno solo a confermare/etichettare
meglio questi eventi.

## 4. Indice di salute della linea

Calcolato **dalla lista dei problemi** (mai il contrario), così lo score è sempre
spiegabile riga per riga:

```
score = 100 − Σ peso(issue)
peso(issue) = base(type, severity)
            × fattoreRelazione (1.0 tracked / overlap per shared segment / 0.2 shared station)
            × fattorePersistenza (durata del problema)
            × fattoreQuota (frazione dei treni della linea coinvolti)
```

Fasce: 90–100 regolare · 70–89 rallentamenti · 40–69 criticità · <40 servizio compromesso.
`NO_DATA` (es. linea FERROVIENORD senza fonte realtime in MVP) non dà 100: dà stato
"copertura parziale" esplicito in UI.

## 5. Flusso dati

```
GTFS Trenord (import una tantum + refresh periodico)
        │
        ▼
   Room: anagrafica + grafo condivisione (precalcolato)
        │
        ▼                       poll 1–3 min foreground / ~15 min background
LineStatusRepository ◄───────── ViaggiaTrenoSource (tabelloni stazioni campione
        │                        della linea tracciata + drill-down andamentoTreno)
        ▼
 domain.scoring: StationCall → Issue[] → LineHealth
        │
        ├──► UI Compose (score + elenco problemi raggruppato)
        └──► work/notifications (alert su nuove Issue ≥ soglia utente)
```

Scelta delle **stazioni campione**: capolinea + 3–6 stazioni intermedie a maggior
interscambio (derivate dal grafo: le stazioni con più linee passanti), così ogni poll
osserva anche il traffico delle linee correlate.

## 6. Stack tecnico

| Area | Scelta di progetto | Scelta as-built (motivazione) |
|---|---|---|
| UI | Jetpack Compose + Material 3 | Invariata |
| Rete | Retrofit + kotlinx-serialization | **OkHttp puro** + kotlinx-serialization: gli URL ViaggiaTreno hanno path non convenzionali (date con spazi), un client sottile dà pieno controllo e una dipendenza in meno |
| DB | Room | **Snapshot JSON in filesDir + modello in memoria**: l'anagrafica ferro è minuscola (~64 linee, ~450 stazioni) e immutabile dopo l'import; si evita il codegen KSP su AGP 9.2 (molto recente) senza perdere nulla. Room resta la scelta giusta se in M6 arriva lo storico |
| Background | WorkManager (PeriodicWorkRequest) | Invariata |
| DI | Hilt | **Container manuale** (`AppContainer` in `Application`): a questa scala un framework DI con codegen è solo rischio di build in più |
| Preferenze | DataStore | Invariata |
| Notifiche | NotificationCompat, canali per severità | Invariata |
| Test | JUnit su `domain` con fixture | Invariata |

Il `minSdk` è stato alzato da 24 a 26 per usare `java.time` senza desugaring
(Android 8+, copertura pressoché totale nel 2026).
