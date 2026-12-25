# Simple Driving

**Calm, symmetric round-trip navigation for Northern Italy — on Android, Android Auto, and the Web.**

Simple Driving plans your outbound (`A → B`) and return (`B → A`) journeys *together* so that you drive the **simplest, calmest road** — not just the fastest shortcut — and come back along the **same familiar corridor** whenever road rules allow.

---

## Key Capabilities

- **Joint Round-Trip Symmetric Solver (`backend/solver.py`)**: Evaluates candidate routes with GraphHopper 11.1 custom models, scores cognitive simplicity (turns, left turns, sharp turns, roundabouts, road-class switches, curvature), and locks the return leg inside a buffered corridor around the outbound route (`backend/geometry_utils.py`).
- **Always-Calm Routing**: Prioritizes steady, predictable arterial roads over stressful backroad shortcuts while respecting real-time conditions.
- **Time-Aware Northern Italy ZTL Engine (`backend/ztl.py`)**: 51 verified ZTL and pedestrian zones across 30 Northern Italy cities with Italian weekday, public-holiday, and DST (`ora legale`) schedules. Active zones are avoided softly (so origins/destinations inside a ZTL still route cleanly with explicit warnings). See [`docs/ZTL_DATA.md`](docs/ZTL_DATA.md).
- **Live Traffic with Hard Weekly Budget Cap (`backend/traffic.py`)**: Uses Google Routes API v2 for live traffic ETA overlays with a persisted weekly call cap and automatic offline GraphHopper fallback.
- **Speed Cameras & Posted Speed Limits (`backend/cameras.py`)**: Spatial-grid lookup of OpenStreetMap *autovelox* cameras and GraphHopper `max_speed` segments along every leg.
- **Native Android & Android Auto App (`android/`)**:
  - Jetpack Compose + MapLibre GL vector maps with Google Maps-style UX
  - Foreground Turn-by-Turn Navigation Service with Italian/English TTS voice guidance, off-route corridor rerouting, and one-tap return trip persistence (Room + offline corridor tile cache)
  - Full **Android Auto** `CarAppService` (`CarHomeScreen`, `CarSearchScreen`, `CarRoutePreviewScreen`, `CarNavigationScreen`) with interactive map pan/zoom/recenter, route overview toggle, active ZTL overlays, and Car App API 1–7 compatibility
- **Invite-Only Bilingual Web Portal & Admin Dashboard (`web/`)**:
  - Italian / English landing page, invite registration (Google SSO or email/password), authenticated APK download, and owner KPI dashboard (MAU, trips, reroutes, feedback, release management)

---

## Architecture Overview

```text
simple-driving/
├── android/                  # Native Kotlin + Jetpack Compose + Android Auto app
│   └── app/src/main/java/com/simpledriving/app/
│       ├── car/              # Android Auto CarAppService, screens & surface renderer
│       ├── data/             # Retrofit API, JWT/refresh token store, Room DB, TripRepository
│       ├── nav/              # Turn-by-turn controller, NavigationService, voice & alerts
│       ├── offline/          # MapLibre offline A<->B corridor tile manager
│       └── ui/               # Login, Planner, Navigation HUD, Settings screens
├── backend/                  # FastAPI API server + round-trip routing engine
│   ├── main.py               # REST endpoints, auth routes, web portal & admin API
│   ├── solver.py             # Joint A<->B simplicity & symmetry optimizer
│   ├── graphhopper.py        # Async GraphHopper 11.1 client + custom model builder
│   ├── geometry_utils.py     # Vectorized UTM 32N (EPSG:32632) corridor buffering & overlap
│   ├── ztl.py                # Time/holiday/DST-aware ZTL evaluator + GraphHopper areas
│   ├── traffic.py            # Google Routes API live traffic + weekly budget limiter
│   ├── cameras.py            # OSM autovelox spatial grid matcher
│   ├── auth.py               # Invite-only users, JWT mobile tokens, Google SSO, sessions
│   ├── telemetry.py          # KPI aggregation, user feedback, release registry (GCS/local)
│   └── tests/                # Unit & integration test suites
├── routing/                  # GraphHopper configuration, custom models & ZTL catalog
│   ├── config.yml            # Local Nord-Ovest GraphHopper config
│   ├── config.cloudrun.yml   # Production Northern Italy (nord-ovest + nord-est) config
│   ├── custom_models/        # Calm & Fastest GraphHopper custom routing profiles
│   └── ztl_zones.json        # 51 GIS/OSM-verified Northern Italy ZTL polygons & schedules
├── web/                      # Bilingual landing page, invite registration & admin UI
├── scripts/                  # Local setup, startup, camera extractor, Android release tool
├── deploy/                   # Cloud Run one-command deploy helper
├── docs/                     # Reference docs (ZTL data provenance & maintenance)
├── Dockerfile                # Multi-stage build: merges Nord-Ovest + Nord-Est OSM graph
└── cloudbuild.yaml           # Cloud Build -> Artifact Registry -> Cloud Run pipeline
```

---

## Local Development

### Prerequisites

- **Java 21+** (for GraphHopper 11.1)
- **Python 3.12+**
- **Android SDK + Gradle 8+** (only if building the Android app)

### 1. Download GraphHopper & Local OSM Extract

```bash
./scripts/setup.sh
```

This downloads GraphHopper 11.1, the Geofabrik `nord-ovest` Italy OSM extract (for fast local startup), and creates `backend/.venv`.

### 2. Start GraphHopper + FastAPI Portal

```bash
./scripts/start.sh
```

- Web Portal: `http://localhost:8000`
- Admin Dashboard: `http://localhost:8000/admin`
- Health Check: `http://localhost:8000/api/health`
- GraphHopper: `http://127.0.0.1:8989`

*(First launch imports the OSM graph into `routing/graph-cache` and takes ~2–4 minutes; subsequent launches start in seconds.)*

---

## Running Tests

### Backend (Python)

```bash
backend/.venv/bin/python backend/tests/test_solver_units.py
backend/.venv/bin/python backend/tests/test_phase1_v2.py
```

### Android (Kotlin Unit Tests)

```bash
cd android
gradle testDebugUnitTest --no-daemon
```

---

## Production Deployment (Google Cloud Run)

Cloud Run runs both the pre-imported **Northern Italy (`nord-ovest` + `nord-est`)** GraphHopper engine and the FastAPI backend inside a single container (`8 GiB RAM / 4 vCPU`, `europe-west8` Milan).

```bash
./deploy/deploy-cloud-run.sh <GCP_PROJECT_ID> europe-west8
```

### Key Runtime Environment Variables

| Variable | Purpose |
| --- | --- |
| `AUTH_ENABLED` | Enable invite-only authentication (`true` in production) |
| `AUTH_OWNER_EMAIL` | Admin owner email address |
| `AUTH_SESSION_SECRET` | HMAC signing secret for web sessions & mobile JWTs |
| `GOOGLE_OAUTH_CLIENT_ID` | Google SSO Web Client ID |
| `GOOGLE_ROUTES_API_KEY` | Google Routes API v2 key for live traffic ETAs |
| `TRAFFIC_WEEKLY_BUDGET_USD` | Weekly live-traffic spend cap (default `6.25` USD/week ≈ `$25/month`) |
| `DATA_GCS_BUCKET` | Private GCS bucket for persisted users, invites, KPIs, and budget state |
| `APK_GCS_BUCKET` | Private GCS bucket hosting signed `.apk` / `.aab` releases |

---

## Publishing a Signed Android Release

```bash
export APP_VERSION_CODE=4
export APP_VERSION_NAME=1.0.3
export KEYSTORE_FILE=/path/to/simple-driving-release.jks
export KEYSTORE_PASSWORD=...
export KEY_ALIAS=simpledriving
export KEY_PASSWORD=...
export APK_BUCKET=<your-private-apk-bucket>
export API_BASE_URL=https://<your-cloud-run-url>
export ADMIN_BEARER_TOKEN=<owner-jwt>
export CHANGELOG_EN="Release notes in English"
export CHANGELOG_IT="Note di rilascio in italiano"

./scripts/publish_android_release.sh
```

The script runs unit tests, builds & signs a fast `arm64-v8a` release `app-release.apk` (skipping R8 shrinking by default), verifies the signature with `apksigner`, uploads the APK to GCS, and registers the new version via `POST /api/admin/releases`. Set `BUILD_AAB=true` to also build a full R8-minified, multi-ABI `.aab` for Google Play Console.

---

## Data Attribution

- Map & routing data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors (ODbL), extracts via [Geofabrik](https://download.geofabrik.de/).
- Official municipal ZTL open-data layers — see [`docs/ZTL_DATA.md`](docs/ZTL_DATA.md) for full city-by-city provenance and schedule sources.
