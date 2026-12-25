from __future__ import annotations

import os
import time
from typing import Any

import httpx

PHOTON_URL = os.environ.get("PHOTON_URL", "https://photon.komoot.io").rstrip("/")
NOMINATIM_URL = os.environ.get("NOMINATIM_URL", "https://nominatim.openstreetmap.org").rstrip("/")
USER_AGENT = "SimpleDrivingSandbox/0.1 (local-dev)"

# Default proximity center: Torino / Piemonte
PIEMONTE_LAT = 45.0703
PIEMONTE_LON = 7.6869
# Nord-Ovest / Piemonte bounding box: min_lon, min_lat, max_lon, max_lat
PIEMONTE_BBOX = "6.6,43.8,9.6,46.5"

_SEARCH_CACHE: dict[str, tuple[str, list[dict[str, Any]]]] = {}
_REVERSE_CACHE: dict[tuple[float, float], dict[str, Any]] = {}
_PHOTON_UNAVAILABLE_UNTIL: float = 0.0


def _photon_enabled() -> bool:
    return bool(PHOTON_URL) and time.monotonic() >= _PHOTON_UNAVAILABLE_UNTIL


def _mark_photon_down(cooldown_s: float = 300.0) -> None:
    global _PHOTON_UNAVAILABLE_UNTIL
    _PHOTON_UNAVAILABLE_UNTIL = time.monotonic() + cooldown_s


def format_photon_feature(feature: dict[str, Any]) -> dict[str, Any] | None:
    """Format a Photon GeoJSON feature into a clean Italian-friendly place result."""
    coords = feature.get("geometry", {}).get("coordinates")
    if not coords or len(coords) < 2:
        return None
    props = feature.get("properties", {})

    name = (props.get("name") or "").strip()
    street = (props.get("street") or "").strip()
    housenumber = (props.get("housenumber") or "").strip()
    city = (props.get("city") or props.get("town") or props.get("village") or props.get("locality") or "").strip()
    county = (props.get("county") or "").strip()
    state = (props.get("state") or "").strip()

    street_full = f"{street} {housenumber}".strip() if street else ""
    if name and street_full and name.lower() != street.lower():
        title = name
        sub_parts = [street_full, city, state]
    elif street_full:
        title = street_full
        sub_parts = [city, state]
    elif name:
        title = name
        sub_parts = [city if city.lower() != name.lower() else "", county if county.lower() != name.lower() else "", state]
    else:
        title = city or state or f"{coords[1]:.4f}, {coords[0]:.4f}"
        sub_parts = [state]

    # Deduplicate subtitle tokens while preserving order
    seen: set[str] = {title.lower()}
    clean_sub: list[str] = []
    for part in sub_parts:
        p = part.strip()
        if p and p.lower() not in seen:
            seen.add(p.lower())
            clean_sub.append(p)

    subtitle = ", ".join(clean_sub[:2])
    short_label = f"{title}, {city}" if city and city.lower() not in title.lower() else title
    full_label = f"{title}, {subtitle}" if subtitle else title

    return {
        "title": title,
        "subtitle": subtitle,
        "label": full_label,
        "short_label": short_label,
        "lat": float(coords[1]),
        "lon": float(coords[0]),
        "type": str(props.get("osm_value") or props.get("type") or ""),
        "provider": "photon",
    }


def format_nominatim_row(row: dict[str, Any]) -> dict[str, Any] | None:
    """Format a Nominatim JSONv2 row (with addressdetails=1) into a clean place result."""
    if "lat" not in row or "lon" not in row:
        return None
    addr = row.get("address") or {}
    name = (row.get("name") or "").strip()
    road = (addr.get("road") or addr.get("pedestrian") or addr.get("square") or "").strip()
    housenumber = (addr.get("house_number") or "").strip()
    city = (
        addr.get("city")
        or addr.get("town")
        or addr.get("village")
        or addr.get("municipality")
        or addr.get("hamlet")
        or ""
    ).strip()
    state = (addr.get("state") or "").strip()

    road_full = f"{road} {housenumber}".strip() if road else ""
    if name and road_full and name.lower() != road.lower():
        title = name
        sub_parts = [road_full, city, state]
    elif road_full:
        title = road_full
        sub_parts = [city, state]
    elif name:
        title = name
        sub_parts = [city, state]
    else:
        display = (row.get("display_name") or "").split(",")
        title = display[0].strip() if display else f"{float(row['lat']):.4f}, {float(row['lon']):.4f}"
        sub_parts = [city, state]

    seen: set[str] = {title.lower()}
    clean_sub: list[str] = []
    for part in sub_parts:
        p = part.strip()
        if p and p.lower() not in seen:
            seen.add(p.lower())
            clean_sub.append(p)

    subtitle = ", ".join(clean_sub[:2])
    short_label = f"{title}, {city}" if city and city.lower() not in title.lower() else title
    full_label = f"{title}, {subtitle}" if subtitle else title

    return {
        "title": title,
        "subtitle": subtitle,
        "label": full_label,
        "short_label": short_label,
        "lat": float(row["lat"]),
        "lon": float(row["lon"]),
        "type": str(row.get("type") or row.get("addresstype") or ""),
        "provider": "nominatim",
    }


def _dedup_results(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    unique: list[dict[str, Any]] = []
    seen_labels: set[str] = set()
    for item in items:
        key = item["label"].lower()
        if key not in seen_labels:
            seen_labels.add(key)
            unique.append(item)
    return unique


async def search_addresses(
    query: str,
    *,
    lat: float | None = None,
    lon: float | None = None,
    limit: int = 6,
) -> tuple[str, list[dict[str, Any]]]:
    """
    Search addresses/places biased toward Piemonte & proximity (lat, lon).
    Tries Photon first (best for live type-ahead autocomplete) and falls back
    seamlessly to Nominatim if Photon is unreachable.
    """
    bias_lat = lat if lat is not None else PIEMONTE_LAT
    bias_lon = lon if lon is not None else PIEMONTE_LON
    cache_key = f"{query.strip().lower()}|{round(bias_lat, 2)}|{round(bias_lon, 2)}|{limit}"
    if cache_key in _SEARCH_CACHE:
        return _SEARCH_CACHE[cache_key]

    headers = {"User-Agent": USER_AGENT}
    results: list[dict[str, Any]] = []
    provider = "photon"

    if _photon_enabled():
        try:
            async with httpx.AsyncClient(timeout=3.5) as client:
                r = await client.get(
                    f"{PHOTON_URL}/api/",
                    params={
                        "q": query.strip(),
                        "lat": round(bias_lat, 4),
                        "lon": round(bias_lon, 4),
                        "bbox": PIEMONTE_BBOX,
                        "lang": "default",
                        "limit": limit,
                    },
                    headers=headers,
                )
                r.raise_for_status()
                features = r.json().get("features", [])
                for feat in features:
                    props = feat.get("properties", {})
                    cc = str(props.get("countrycode") or "").upper()
                    if cc and cc != "IT":
                        continue
                    item = format_photon_feature(feat)
                    if item:
                        results.append(item)
                # Retry without strict bbox if user typed something just outside Nord-Ovest
                if not results:
                    r2 = await client.get(
                        f"{PHOTON_URL}/api/",
                        params={
                            "q": query.strip(),
                            "lat": round(bias_lat, 4),
                            "lon": round(bias_lon, 4),
                            "lang": "default",
                            "limit": limit,
                        },
                        headers=headers,
                    )
                    r2.raise_for_status()
                    for feat in r2.json().get("features", []):
                        cc = str(feat.get("properties", {}).get("countrycode") or "").upper()
                        if cc and cc != "IT":
                            continue
                        item = format_photon_feature(feat)
                        if item:
                            results.append(item)
        except Exception:
            _mark_photon_down()
            results = []

    if not results:
        provider = "nominatim"
        async with httpx.AsyncClient(timeout=6.0) as client:
            r = await client.get(
                f"{NOMINATIM_URL}/search",
                params={
                    "q": query.strip(),
                    "format": "jsonv2",
                    "addressdetails": 1,
                    "limit": limit,
                    "countrycodes": "it",
                    # Nominatim viewbox order: left(min_lon), top(max_lat), right(max_lon), bottom(min_lat)
                    "viewbox": "6.6,46.5,9.6,43.8",
                    "bounded": 0,
                    "accept-language": "it,en",
                },
                headers=headers,
            )
            r.raise_for_status()
            for row in r.json():
                item = format_nominatim_row(row)
                if item:
                    results.append(item)

    deduped = _dedup_results(results)[:limit]
    _SEARCH_CACHE[cache_key] = (provider, deduped)
    return provider, deduped


async def reverse_geocode(lat: float, lon: float) -> dict[str, Any]:
    """Resolve map coordinates into a concise human-readable Italian street/town label."""
    key = (round(lat, 4), round(lon, 4))
    if key in _REVERSE_CACHE:
        return _REVERSE_CACHE[key]

    headers = {"User-Agent": USER_AGENT}
    result: dict[str, Any] | None = None

    if _photon_enabled():
        try:
            async with httpx.AsyncClient(timeout=3.0) as client:
                r = await client.get(
                    f"{PHOTON_URL}/reverse",
                    params={"lat": lat, "lon": lon, "lang": "default"},
                    headers=headers,
                )
                r.raise_for_status()
                feats = r.json().get("features", [])
                if feats:
                    result = format_photon_feature(feats[0])
        except Exception:
            _mark_photon_down()

    if result is None:
        async with httpx.AsyncClient(timeout=6.0) as client:
            r = await client.get(
                f"{NOMINATIM_URL}/reverse",
                params={
                    "lat": lat,
                    "lon": lon,
                    "format": "jsonv2",
                    "addressdetails": 1,
                    "zoom": 17,
                    "accept-language": "it,en",
                },
                headers=headers,
            )
            r.raise_for_status()
            result = format_nominatim_row(r.json())

    if result is None:
        fallback = f"{lat:.4f}, {lon:.4f}"
        result = {
            "title": fallback,
            "subtitle": "",
            "label": fallback,
            "short_label": fallback,
            "lat": lat,
            "lon": lon,
            "type": "coordinate",
            "provider": "fallback",
        }

    _REVERSE_CACHE[key] = result
    return result
