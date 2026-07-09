# TRENOrd

A modern Android application for monitoring the health of Lombardy's railway lines in real-time.

Unlike traditional apps that focus on individual trains, **TRENOrd** analyzes the **entire line/route**. it identifies issues not just on the user's specific line, but also on correlated lines that share stations or tracks, providing a predictive view of potential service disruptions.

## 🚀 Key Features

*   **Line Health Score:** A 0-100 score that instantly summarizes the regularity of the line.
*   **Shared Segment Analysis:** Detects if a problem on a different line (e.g., S6) might affect yours (e.g., S5) due to shared tracks or nodes.
*   **Detailed Issue List:** Aggregated reports of service disruptions (delays, cancellations, platform changes) classified by relevance and relationship.
*   **Background Monitoring:** Smart notifications triggered only when line health drops below a certain threshold, with configurable time windows (e.g., only during commuting hours).
*   **Offline-First Architecture:** Uses local GTFS data for the railway registry and efficient cache management for real-time updates.

## 🛠️ Tech Stack

The app follows Modern Android Development (MAD) principles:
*   **UI:** Jetpack Compose with Material 3.
*   **Language:** Kotlin with Coroutines and Flow.
*   **Networking:** OkHttp + Kotlinx Serialization (interfacing with ViaggiaTreno APIs).
*   **Persistence:** Local storage via JSON snapshots for GTFS data (optimized for registry efficiency).
*   **Background:** WorkManager for periodic polling of key "sample" stations.
*   **Architecture:** Clean Architecture with clear separation between `data`, `domain` (pure Kotlin), and `ui` layers.

## 📊 Data Sources

1.  **GTFS Trenord (Static):** Used to reconstruct the railway graph and identify correlated lines/shared segments.
2.  **ViaggiaTreno (Real-time):** A "station board" strategy based on key interchange nodes to maximize coverage with minimal requests.
3.  **E015 (Roadmap):** Future integration for full coverage of the FERROVIENORD network (Cadorna branch).

## 📂 Project Structure

Designed to facilitate a future migration to a centralized backend:
*   `domain`: Contains scoring logic and the Issue model. Pure Kotlin, no Android dependencies.
*   `data`: Handles data retrieval from APIs and railway graph management.
*   `ui`: Implementation of Compose screens (Home, Picker, Detail, Settings).
*   `work`: Manages background tasks and notification triggers.

## 🗺️ Development Roadmap

The project is currently at the **Advanced MVP stage (M5)**:
- [x] **M1:** GTFS import and shared graph calculation.
- [x] **M2:** ViaggiaTreno real-time integration (RFI network).
- [x] **M3:** Scoring engine and network event inference.
- [x] **M4:** Full UI (Home/Detail/Settings).
- [x] **M5:** Background notifications and monitoring.
- [ ] **M6:** E015 API integration and textual event feeds.

---
*Developed as a tool for commuters to improve awareness of railway circulation in Lombardy.*