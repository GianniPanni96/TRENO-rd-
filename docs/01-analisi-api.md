# 01 — Analisi delle sorgenti dati (rivista)

Obiettivo dell'app: stato di salute di una **linea/tratta** (non del singolo treno), con
**elenco dettagliato dei problemi** — sia quelli della linea tracciata, sia quelli
provenienti da linee che condividono stazioni o tratti di binario con essa.

Questa analisi parte dalla risposta di GPT e la corregge/integra nei punti segnalati con ⚠️.

---

## 1. ⚠️ Correzione fondamentale: la rete lombarda è divisa in due infrastrutture

Punto completamente assente nell'analisi di GPT, ma decisivo per la scelta delle API:

| Infrastruttura | Gestore | Linee (esempi) | Visibile su ViaggiaTreno? |
|---|---|---|---|
| Rete RFI (statale) | RFI / FS | S1, S2, S5, S6, S8, S9, S11, S13, RE Milano–Venezia, Milano–Genova, ecc. | ✅ Sì |
| Rete FERROVIENORD (gruppo FNM) | FERROVIENORD | Ramo **Milano Cadorna**: S3, S4, Milano–Saronno–Varese–Laveno, Como Lago, Asso, Malpensa Express (via Cadorna), ramo Brescia–Iseo–Edolo | ❌ **No** |

Conseguenza pratica: **ViaggiaTreno da solo non copre una parte rilevante del traffico
Trenord**. Se l'utente traccia la Milano Cadorna–Varese Nord, ViaggiaTreno non restituisce
nulla. Alcune linee sono addirittura miste (il Malpensa Express da Centrale viaggia su RFI
fino a Busto, poi su FERROVIENORD).

Implicazione di design: il modello dati deve etichettare ogni tratta con l'infrastruttura
(`RFI` / `FERROVIENORD` / mista) e il layer sorgenti deve poter dire "per questa linea il
realtime è parziale o assente".

---

## 2. ViaggiaTreno (Trenitalia/RFI) — fonte realtime primaria

Non documentata ufficialmente ma stabile da oltre un decennio, usata da molti progetti
open source. Base URL **verificata funzionante a luglio 2026** (il vecchio path
`/infomobilita/resteasy/viaggiatreno/rest/` riportato dalle documentazioni storiche
risponde 404; il segmento `rest/` non esiste più):

```
http://www.viaggiatreno.it/infomobilitamobile/resteasy/viaggiatreno/
```

Nota: il servizio è raggiungibile solo in HTTP (l'HTTPS reindirizza a HTTP) → su Android
serve una network security config che consenta il cleartext per quel solo dominio.

Endpoint utili per noi:

| Endpoint | Uso |
|---|---|
| `partenze/{codStazione}/{dataOra}` | **Tabellone partenze** di una stazione: per ogni treno ritardo, binario, cancellazione. È l'endpoint chiave del progetto (v. sotto) |
| `arrivi/{codStazione}/{dataOra}` | Tabellone arrivi |
| `andamentoTreno/{codOrigine}/{numTreno}/{tsPartenzaMezzanotte}` | Dettaglio corsa: ritardo per fermata, fermate soppresse, provvedimenti |
| `cercaNumeroTrenoTrenoAutocomplete/{numTreno}` | Risolve numero treno → stazione origine + timestamp |
| `elencoStazioni/{idRegione}` / `autocompletaStazione/{testo}` | Anagrafica stazioni (codici tipo `S01700` = Milano Centrale) |

### ⚠️ Miglioria strategica rispetto a GPT: interrogare le stazioni, non i treni

GPT ragiona per-treno (`andamentoTreno`). Per un'app che valuta la **tratta** conviene
invece interrogare i **tabelloni delle stazioni chiave della linea** (`partenze`):

- 1 richiesta per stazione restituisce lo stato di *tutti* i treni che la toccano;
- include automaticamente anche i treni **delle altre linee** che condividono quella
  stazione → è esattamente il requisito "problemi su tratte con stazioni in condivisione",
  ottenuto gratis senza dover tracciare N linee;
- molte meno richieste (5–8 stazioni campione per linea vs. decine di treni), importante
  perché il servizio non ha SLA e va usato con gentilezza (rate limiting, cache, backoff).

`andamentoTreno` si usa solo come drill-down: quando un treno dal tabellone risulta molto
in ritardo o soppresso, si recupera il dettaglio per capire *dove* sulla linea è il problema.

Limiti/avvertenze:
- API non ufficiale: nessuna garanzia, possibile cambio formato → isolare dietro
  un'interfaccia `RealtimeSource` e prevedere fallback.
- Copre solo rete RFI (v. §1).
- I treni Trenord su rete RFI **compaiono** (la circolazione è gestita da RFI), quindi la
  copertura del passante e delle linee S su RFI è buona.

---

## 3. ⚠️ Trenord: non solo API private — E015 e Open Data

GPT liquida Trenord con "solo API private reverse-engineerizzate". Incompleto:

1. **GTFS statico Trenord** — verificato in fase M1: il dataset attivo è
   **"Orario Ferroviario Regionale GTFS"** su Open Data Lombardia (agency: Trenord,
   licenza CC BY 4.0, aggiornato ~mensilmente), download diretto:
   `https://www.dati.lombardia.it/download/3z4k-mxz9/application/zip`.
   Due proprietà decisive verificate sul feed reale:
   - **`stop_id` = codice ViaggiaTreno** (es. `S01037` = Rho) → il mapping stazioni
     previsto è un'identità, nessuna tabella di conversione;
   - **`trip_short_name` = "<route> - <numeroTreno>"** (es. `RE_2 - 2273`) → il numero
     treno dei tabelloni ViaggiaTreno si risolve direttamente nella linea GTFS.
2. **Ecosistema E015 (Regione Lombardia)** — espone API di infomobilità, inclusa la
   **circolazione treni Trenord**, a sviluppatori accreditati. Richiede registrazione e
   accettazione di un accordo, ma è un canale *legittimo e supportato*, a differenza delle
   API private dell'app. È l'unica via realistica per il realtime sulla rete FERROVIENORD.
   → candidata per una fase successiva (richiede pratica di accreditamento).
3. API private dell'app Trenord — confermato: da evitare come dipendenza principale.

---

## 4. GTFS statico — base dell'anagrafica e del grafo di condivisione

Confermata l'analisi di GPT, con precisazioni:

- **Fonte preferita**: GTFS Trenord (solo ferro, già filtrato). In alternativa/integrazione
  il GTFS del TPL su Open Data Regione Lombardia.
- Il GTFS contiene `routes`, `trips`, `stop_times`, `stops`: da qui si deriva **tutto il
  grafo di condivisione** (v. doc. 02): due linee condividono un tratto se i loro trip
  contengono la stessa coppia ordinata di fermate consecutive.
- ⚠️ GPT propone OpenStreetMap per ricostruire i binari: per il nostro scopo è
  **sovradimensionato**. La condivisione a livello di *coppie di stazioni consecutive* è
  sufficiente e derivabile dal solo GTFS. OSM eventualmente solo per disegnare la mappa.
- Per l'estensione a tutta Italia: GTFS Trenitalia nazionale è disponibile in forme varie
  (aggregatori come TransitLand/Transitous); non serve deciderlo ora, basta che il layer
  di import GTFS sia generico.

## 5. GTFS-Realtime

Confermato: in Italia quasi assente per il ferro. Non ci si costruisce sopra, ma il
modello interno dei problemi conviene modellarlo **ispirandosi alle entità GTFS-RT**
(`TripUpdate`, `Alert` con `informed_entity`): se un domani un feed RT compare, si aggancia
senza rifare il dominio.

## 6. RFI Infomobilità / eventi di rete

- RFI pubblica notizie di circolazione (guasti, maltempo, scioperi, interruzioni) su
  pagine infomobilità e feed; **non** è una API strutturata.
- Trenord pubblica avvisi per **direttrice** sul proprio sito (le "circolari" di linea).
- Entrambe richiedono scraping/parsing fragile → utili, ma in fase avanzata e sempre come
  arricchimento, mai come fonte primaria. In MVP gli "eventi di rete" si *inferiscono* dai
  pattern di ritardo (v. doc. 02, sezione inferenza).

## 7. Fonti scartate (concordo con GPT, in sintesi)

- **Google Maps API**: routing, non stato della rete. No.
- **Navitia / transport.rest**: copertura Italia insufficiente/incostante.
- **TransitLand / Transitous**: utili solo come *fallback di distribuzione GTFS*, non come
  fonte realtime per l'Italia.
- **OpenTripPlanner**: motore di routing, fuori scope.

---

## 8. Matrice finale delle sorgenti (rivista)

| Sorgente | Ruolo nel progetto | Copertura | Fase |
|---|---|---|---|
| GTFS Trenord (statico) | Anagrafica linee/fermate/orari + grafo condivisione | Lombardia ferro completa | **M1** |
| ViaggiaTreno `partenze`/`arrivi` | Realtime primario (ritardi, soppressioni) via tabelloni stazione | Rete RFI (≈ tutte le S su RFI + regionali Trenitalia) | **M2** |
| ViaggiaTreno `andamentoTreno` | Drill-down localizzazione problema sulla tratta | Rete RFI | **M3** |
| E015 circolazione Trenord | Realtime rete FERROVIENORD (ramo Cadorna) | Lombardia completa | M6 (richiede accreditamento) |
| Avvisi Trenord per direttrice / RFI infomobilità | Eventi di rete testuali | Lombardia / Italia | M6, opzionale |
| GTFS Trenitalia / aggregatori | Estensione ad altre regioni | Italia | Futuro |

**Decisione**: MVP costruito su **GTFS Trenord + ViaggiaTreno (strategia a tabelloni)**,
dominio modellato in stile GTFS-RT, sorgenti dietro interfacce per aggiungere E015 e feed
eventi senza toccare UI e motore di scoring.
