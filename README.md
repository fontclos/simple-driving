# Simple Driving — Piemonte Round-Trip Sandbox (Phase 1)

**Simple Driving** is a navigation app prototype with two core ideas that differ from Google Maps and Waze:
1. **Simplest route, not fastest:** favors clear main roads (*strade statali / provinciali*), avoids autostrade/fast merges and narrow/winding backroads, and minimizes turns, left turns, and roundabouts.
2. **Joint A ↔ B round-trip planning:** plans the outbound (`A → B`) and return (`B → A`) legs together so the way back follows the same familiar corridor wherever legally possible.

## Architecture

- [`routing/config.yml`](routing/config.yml) — Self-hosted **GraphHopper 11.1** over Geofabrik's `nord-ovest-latest.osm.pbf` (Piemonte + Nord-Ovest Italy), configured with `turn_costs`, `orientation`, `curvature`, `roundabout`, `road_class`, `road_class_link`, `lanes`, and `max_width`.
- [`backend/`](backend/) — **FastAPI** joint round-trip solver:
  - [`custom_models.py`](backend/custom_models.py): translates simplicity preferences into GraphHopper 11.1 `priority` + `turn_penalty` rules and dynamic GeoJSON `areas` corridor attraction.
  - [`geometry_utils.py`](backend/geometry_utils.py): metric projection (`EPSG:32632` / UTM 32N) corridor buffering and spatial overlap splitting (shared corridor vs. outbound-only vs. return-only).
  - [`scorer.py`](backend/scorer.py): computes transparent Simplicity (0–100), Symmetry (%), and joint round-trip scores against the fastest baseline.
  - [`solver.py`](backend/solver.py): generates diverse simple seeds in *both* directions (`A → B` and `B → A`), solves corridor-attracted return legs in parallel, and picks the best joint pair.
  - [`geocoder.py`](backend/geocoder.py): Photon-first Italian address autocomplete and reverse geocoding (with automatic Nominatim fallback).
- [`sandbox/`](sandbox/) — Interactive **MapLibre GL JS** sandbox to test Piemonte drives, tune weights live, and inspect maneuvers & corridor symmetry vs. the fastest baseline.

## Running Locally

Requires **Java 17+** (tested with OpenJDK 21) and **Python 3.10+**.

```bash
# 1. Download GraphHopper 11.1, Nord-Ovest OSM extract (~570 MB), and Python deps
./scripts/setup.sh

# 2. Start GraphHopper (port 8989) + FastAPI & Sandbox UI (port 8000)
./scripts/start.sh
```

> First startup imports the Nord-Ovest OSM graph into `routing/graph-cache/` (~2–4 minutes). Subsequent startups load the cached graph in a few seconds.

Then open `http://localhost:8000` in your browser.

## Deploy Live Public Demo on GCP Cloud Run (Milan, `europe-west8`)

To get a public HTTPS URL you can open on your phone or laptop (with live A/B address search, GPS location, and interactive MapLibre map — scaling to zero when idle):

```bash
# In Google Cloud Shell (or anywhere with gcloud signed in):
git clone https://github.com/fontclos/simple-driving.git
cd simple-driving
./deploy/deploy-cloud-run.sh YOUR_GCP_PROJECT_ID
```

[`deploy/deploy-cloud-run.sh`](deploy/deploy-cloud-run.sh) uses [`cloudbuild.yaml`](cloudbuild.yaml) and [`Dockerfile`](Dockerfile) to pre-import the Piemonte/Nord-Ovest road graph in Cloud Build (~3–4 min) and deploy to Cloud Run (4 GiB RAM, 2 vCPU, `min-instances=0`, `max-instances=2`), printing your live `https://simple-driving-....run.app` URL when done.

