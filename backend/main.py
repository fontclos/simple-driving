from __future__ import annotations

import os
from pathlib import Path
from typing import Any

import httpx
from fastapi import FastAPI, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles

from geocoder import reverse_geocode, search_addresses
from models import RoundTripRequest, RoundTripResponse
from solver import (
    GRAPHHOPPER_URL,
    ROUTE_CACHE,
    GraphHopperError,
    RouteValidationError,
    solve_round_trip,
)
from traffic import TRAFFIC_CACHE, WEEKLY_BUDGET, is_traffic_enabled

ROOT_DIR = Path(__file__).resolve().parent.parent
SANDBOX_DIR = ROOT_DIR / "sandbox"

app = FastAPI(
    title="Simple Driving — Piemonte Round-Trip Solver",
    version="0.1.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.middleware("http")
async def no_cache_ui_assets(request, call_next):
    response = await call_next(request)
    path = request.url.path
    if path == "/" or path.endswith((".html", ".css", ".js")):
        response.headers["Cache-Control"] = "no-cache, must-revalidate"
    return response

# Curated Piemonte benchmark presets for instant testing in the sandbox
PIEMONTE_PRESETS = [
    {
        "id": "torino_alba",
        "name": "Torino → Alba (Langhe)",
        "description": "Classic city-to-hills trip: Tangenziale/A6 vs. calm SS/SP roads",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Piazza Castello)"},
        "destination": {"lat": 44.7009, "lon": 8.0357, "label": "Alba (Centro)"},
    },
    {
        "id": "torino_ivrea",
        "name": "Torino → Ivrea (Canavese)",
        "description": "A5 motorway vs. straight provincial corridor north of Torino",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Centro)"},
        "destination": {"lat": 45.4668, "lon": 7.8761, "label": "Ivrea"},
    },
    {
        "id": "torino_asti",
        "name": "Torino → Asti",
        "description": "A21 autostrada vs. SS10 Padana Inferiore across the hills",
        "origin": {"lat": 45.0631, "lon": 7.6788, "label": "Torino Porta Nuova"},
        "destination": {"lat": 44.9008, "lon": 8.2064, "label": "Asti"},
    },
    {
        "id": "torino_chieri",
        "name": "Torino → Chieri (Urban + Collina)",
        "description": "Short trip with one-way city streets & hill roads — great symmetry test",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Piazza Castello)"},
        "destination": {"lat": 45.0124, "lon": 7.8226, "label": "Chieri"},
    },
    {
        "id": "cuneo_saluzzo",
        "name": "Cuneo → Saluzzo",
        "description": "Flat Piemonte plain roads with roundabouts & provincial junctions",
        "origin": {"lat": 44.3845, "lon": 7.5427, "label": "Cuneo"},
        "destination": {"lat": 44.6457, "lon": 7.4931, "label": "Saluzzo"},
    },
    {
        "id": "torino_venaria",
        "name": "Torino Lingotto → Reggia di Venaria",
        "description": "Cross-city drive where one-way grids often split A→B and B→A",
        "origin": {"lat": 45.0319, "lon": 7.6656, "label": "Torino Lingotto"},
        "destination": {"lat": 45.1356, "lon": 7.6245, "label": "Reggia di Venaria"},
    },
]


@app.get("/api/health")
async def health() -> dict[str, Any]:
    traffic_status = "enabled" if is_traffic_enabled() else "disabled"
    cache_stats = {
        "routes": ROUTE_CACHE.stats(),
        "traffic": TRAFFIC_CACHE.stats(),
    }
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            r = await client.get(f"{GRAPHHOPPER_URL}/info")
            if r.status_code == 200:
                info = r.json()
                return {
                    "status": "ok",
                    "graphhopper": "ready",
                    "live_traffic": traffic_status,
                    "weekly_traffic_budget": WEEKLY_BUDGET.snapshot(),
                    "cache": cache_stats,
                    "bbox": info.get("bbox"),
                    "version": info.get("version"),
                    "profiles": [p.get("name") for p in info.get("profiles", [])],
                }
    except Exception as exc:
        return {
            "status": "degraded",
            "graphhopper": "unavailable",
            "live_traffic": traffic_status,
            "error": str(exc),
        }
    return {"status": "degraded", "graphhopper": "not_ready", "live_traffic": traffic_status}


@app.get("/api/presets")
async def presets() -> list[dict[str, Any]]:
    return PIEMONTE_PRESETS


@app.post("/api/roundtrip", response_model=RoundTripResponse)
async def plan_round_trip(req: RoundTripRequest) -> RoundTripResponse:
    try:
        return await solve_round_trip(req)
    except RouteValidationError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except GraphHopperError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Solver error: {exc}") from exc


@app.get("/api/roundtrip", response_model=RoundTripResponse)
async def plan_round_trip_get(
    origin_lat: float = Query(..., ge=-90.0, le=90.0),
    origin_lon: float = Query(..., ge=-180.0, le=180.0),
    dest_lat: float = Query(..., ge=-90.0, le=90.0),
    dest_lon: float = Query(..., ge=-180.0, le=180.0),
    avoid_highways: float = Query(0.8, ge=0.0, le=1.0),
    avoid_backroads: float = Query(0.75, ge=0.0, le=1.0),
    avoid_turns: float = Query(0.7, ge=0.0, le=1.0),
    avoid_left_turns: float = Query(0.8, ge=0.0, le=1.0),
    avoid_roundabouts: float = Query(0.6, ge=0.0, le=1.0),
    symmetry_strength: float = Query(0.85, ge=0.0, le=1.0),
    max_detour_pct: float = Query(35.0, ge=5.0, le=150.0),
    corridor_radius_m: float = Query(80.0, ge=30.0, le=250.0),
    include_alternatives: bool = Query(True),
    include_traffic: bool = Query(True),
) -> RoundTripResponse:
    from models import LatLon, RoutePreferences

    req = RoundTripRequest(
        origin=LatLon(lat=origin_lat, lon=origin_lon),
        destination=LatLon(lat=dest_lat, lon=dest_lon),
        preferences=RoutePreferences(
            avoid_highways=avoid_highways,
            avoid_backroads=avoid_backroads,
            avoid_turns=avoid_turns,
            avoid_left_turns=avoid_left_turns,
            avoid_roundabouts=avoid_roundabouts,
            symmetry_strength=symmetry_strength,
            max_detour_pct=max_detour_pct,
            corridor_radius_m=corridor_radius_m,
        ),
        include_alternatives=include_alternatives,
        include_traffic=include_traffic,
    )
    return await plan_round_trip(req)


@app.get("/api/geocode")
async def geocode(
    q: str = Query(..., min_length=2, max_length=120),
    lat: float | None = Query(None, ge=-90.0, le=90.0),
    lon: float | None = Query(None, ge=-180.0, le=180.0),
) -> list[dict[str, Any]]:
    """Type-ahead Italian address search (Photon-first with Nominatim fallback)."""
    try:
        _, results = await search_addresses(q, lat=lat, lon=lon, limit=6)
        return results
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Geocoding error: {exc}") from exc


@app.get("/api/reverse")
async def reverse(
    lat: float = Query(..., ge=-90.0, le=90.0),
    lon: float = Query(..., ge=-180.0, le=180.0),
) -> dict[str, Any]:
    """Reverse geocode map tap / marker drag into a concise Italian street & town label."""
    try:
        return await reverse_geocode(lat, lon)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Reverse geocoding error: {exc}") from exc


# Serve interactive MapLibre sandbox at /
if SANDBOX_DIR.exists():
    app.mount("/", StaticFiles(directory=str(SANDBOX_DIR), html=True), name="sandbox")


if __name__ == "__main__":
    import uvicorn

    port = int(os.environ.get("PORT", "8000"))
    uvicorn.run("main:app", host="0.0.0.0", port=port, reload=False)
