# 03 — Roadmap di implementazione

> **Stato (9 luglio 2026)**: M0–M5 implementate. Deviazioni rispetto al piano
> (motivate in doc. 02 §6 as-built): niente Room/Hilt/Retrofit → snapshot JSON +
> DI manuale + OkHttp; mapping stazioni GTFS↔ViaggiaTreno non necessario
> (gli `stop_id` del feed sono già codici ViaggiaTreno); base URL ViaggiaTreno
> aggiornata a `/infomobilitamobile/resteasy/viaggiatreno/` (verificata live).

Milestone pensate per essere ciascuna **verificabile con l'app in mano** a fine milestone.
Ordine scelto per abbattere prima i rischi esterni (dati) e lasciare per ultime le parti
sotto il nostro pieno controllo (UI, notifiche).

---

## M0 — Fondamenta del progetto
- Aggiornare version catalog e `app/build.gradle.kts`: Retrofit, kotlinx-serialization,
  Room (+ ksp), WorkManager, Hilt, DataStore, Navigation Compose.
- Struttura package come da doc. 02 §2; `domain` senza dipendenze Android.
- Permessi manifest: `INTERNET`, `POST_NOTIFICATIONS`.
- (Consigliato) `git init` + primo commit.

**Fatto quando**: il progetto compila con tutte le dipendenze e la struttura vuota.

## M1 — Anagrafica: GTFS → Room + grafo di condivisione
Rischio da abbattere: qualità/reperibilità del GTFS Trenord e mapping stazioni.
- Individuare e scaricare il GTFS Trenord (verifica URL corrente, doc. 01 §3); parser CSV
  per `routes/trips/stop_times/stops`.
- Popolare Room: `Station`, `Line`, `Edge`, `LineEdge`; precalcolo linee correlate con
  grado di overlap (doc. 02 §3).
- Tabella mapping stop GTFS ↔ codici ViaggiaTreno (`elencoStazioni` regione Lombardia +
  matching per nome/coordinate, correzioni manuali dove serve).
- UI minima di verifica: lista linee, dettaglio con sequenza fermate e linee correlate.

**Fatto quando**: scelgo "S5" nell'app e vedo fermate corrette e linee correlate plausibili
(es. S6 con overlap alto su Rho–Pregnana).

## M2 — Realtime: client ViaggiaTreno a tabelloni
- `ViaggiaTrenoSource` (Retrofit): `partenze`, `arrivi`, `andamentoTreno`,
  `cercaNumeroTrenoTrenoAutocomplete`; parsing difensivo (campi che cambiano, null).
- Selezione stazioni campione per linea (capolinea + stazioni a maggior interscambio).
- Normalizzazione in `StationCall` + assegnazione treno→linea via GTFS.
- Rate limiting, cache breve (30–60 s), backoff su errori; log ispezionabile in debug.

**Fatto quando**: per una linea RFI vedo in una schermata di debug l'elenco treni reali
con ritardi/soppressioni aggiornati.

## M3 — Motore problemi + score (cuore dell'app)
- `domain.scoring`: `StationCall[] + grafo → Issue[]` con `relation`
  (ON_TRACKED_LINE / SHARED_SEGMENT / SHARED_STATION) e localizzazione su edge.
- Aggregazione eventi di rete inferiti (≥ N treni in difficoltà sullo stesso edge → un
  unico `NETWORK_EVENT`), persistenza `firstSeen/lastSeen` in Room.
- Calcolo `LineHealth` dalla lista Issue (formula doc. 02 §4), incluso stato NO_DATA.
- Test JUnit con fixture: linea in orario → 100; cancellazioni multiple → fascia critica;
  ritardi solo su linea correlata nel tratto condiviso → score ridotto con Issue
  SHARED_SEGMENT visibile.

**Fatto quando**: i test passano e con dati live lo score reagisce in modo sensato a una
giornata reale (confronto manuale con l'app Trenord).

## M4 — UI principale
- Onboarding/gestione linee tracciate (ricerca, multi-selezione, DataStore).
- Home: card per linea tracciata con score, trend e conteggio problemi.
- Dettaglio linea: score + **elenco problemi raggruppato per relazione** (requisito
  chiave), ogni Issue espandibile con evidenze (treni, ritardi, tratto interessato);
  schema linea con fermate ed edge problematici evidenziati; pull-to-refresh + auto-poll
  in foreground.
- Stato "copertura parziale" ben visibile per linee/tratte FERROVIENORD.

**Fatto quando**: uso quotidiano possibile: apro l'app e capisco in 5 secondi come sta la
mia tratta e perché.

## M5 — Background e alert
- WorkManager periodico (~15 min) sulle sole linee tracciate; poll ridotto (meno stazioni
  campione) per contenere le richieste.
- Notifiche locali su transizioni: nuova Issue ≥ soglia, aggravamento, rientro del
  problema. Soglie e fasce orarie configurabili (es. solo 7–9 e 17–19 nei feriali).
- Canali di notifica per severità; rispetto Doze (constraint rete, backoff).

**Fatto quando**: con l'app chiusa ricevo una notifica sensata quando la linea degrada,
senza spam.

## M6 — Estensioni (post-MVP, in ordine di valore)
1. **E015 / circolazione Trenord**: accreditamento e `E015Source` → copertura rete
   FERROVIENORD (ramo Cadorna). Elimina il principale buco dati dell'MVP.
2. **Feed eventi RFI + avvisi Trenord per direttrice**: etichettare i NETWORK_EVENT
   inferiti con la causa reale (guasto, sciopero, ecc.).
3. **Backend + FCM** (Fase B, doc. 02 §1): alert push a bassa latenza, storico
   affidabilità per fascia oraria ("l'8:12 arriva in orario il 40% delle volte").
4. **Estensione Italia**: import GTFS di altre regioni/Trenitalia; ViaggiaTreno copre già
   il realtime nazionale su rete RFI, quindi il grosso è solo anagrafica + mapping stazioni.

---

## Rischi principali e mitigazioni

| Rischio | Impatto | Mitigazione |
|---|---|---|
| ViaggiaTreno cambia formato o blocca | Perdita realtime | Interfaccia `RealtimeSource`, parsing difensivo, stato NO_DATA in UI, E015 come seconda fonte (M6) |
| GTFS Trenord non reperibile/aggiornato | Anagrafica errata | Fallback GTFS Open Data Lombardia; refresh periodico con validazione |
| Mapping GTFS↔ViaggiaTreno ambiguo | Treni assegnati alla linea sbagliata | Tabella di mapping correggibile + test sulle stazioni principali |
| Limiti background Android | Alert lenti | Comunicare la latenza in UI; backend+FCM in M6 se serve di più |
| Troppo traffico verso ViaggiaTreno | Ban/etica | Strategia a tabelloni, cache, poll solo su linee tracciate e in fasce attive |
