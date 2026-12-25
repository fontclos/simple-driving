from __future__ import annotations

import asyncio
import math
import os
from datetime import datetime, timezone
from typing import Any

import httpx

from cache import TTLCache
from models import (
    LatLon,
    LegRoute,
    LiveTrafficComparison,
    RoundTripPair,
    TrafficLegEstimate,
)

ROUTES_API_URL = "https://routes.googleapis.com/directions/v2:computeRoutes"
TRAFFIC_CACHE_TTL_S = float(os.environ.get("TRAFFIC_CACHE_TTL_S", "180"))
TRAFFIC_TIMEOUT_S = float(os.environ.get("TRAFFIC_TIMEOUT_S", "4.0"))

TRAFFIC_CACHE: TTLCache[LiveTrafficComparison] = TTLCache(
    max_size=512,
    ttl_s=TRAFFIC_CACHE_TTL_S,
)

_TRAFFIC_CLIENT: httpx.AsyncClient | None = None


def get_routes_api_key() -> str:
    return os.environ.get("GOOGLE_ROUTES_API_KEY", "").strip()


def is_traffic_enabled() -> bool:
    return bool(get_routes_api_key())


def _get_traffic_client() -> httpx.AsyncClient:
    global _TRAFFIC_CLIENT
    if _TRAFFIC_CLIENT is None or _TRAFFIC_CLIENT.is_closed:
        _TRAFFIC_CLIENT = httpx.AsyncClient(
            limits=httpx.Limits(max_connections=20, max_keepalive_connections=10),
            timeout=TRAFFIC_TIMEOUT_S,
        )
    return _TRAFFIC_CLIENT


def _parse_duration_s(raw: str | None) -> float:
    """Parse Google Routes protobuf duration string like '3486s' into float seconds."""
    if not raw:
        return 0.0
    s = raw.strip().rstrip("s")
    try:
        return max(0.0, float(s))
    except ValueError:
        return 0.0


def _classify_congestion(duration_s: float, static_duration_s: float) -> str:
    delay_s = max(0.0, duration_s - static_duration_s)
    ratio = duration_s / max(static_duration_s, 1.0)
    if ratio >= 1.22 or delay_s >= 600.0:
        return "heavy"
    if ratio >= 1.08 or delay_s >= 180.0:
        return "moderate"
    return "light"


def _haversine_m(lon1: float, lat1: float, lon2: float, lat2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.atan2(math.sqrt(h), math.sqrt(max(0.0, 1.0 - h)))


def sample_via_points(coords_lonlat: list[list[float]], max_points: int = 4) -> list[LatLon]:
    """
    Sample evenly spaced intermediate shaping points along a GeoJSON polyline,
    staying clear of the first/last 14% to avoid snagging city one-way junctions.
    """
    if len(coords_lonlat) < 4 or max_points <= 0:
        return []

    cum = [0.0]
    for i in range(1, len(coords_lonlat)):
        d = _haversine_m(
            coords_lonlat[i - 1][0],
            coords_lonlat[i - 1][1],
            coords_lonlat[i][0],
            coords_lonlat[i][1],
        )
        cum.append(cum[-1] + d)

    total = cum[-1]
    if total < 2500.0:
        return []

    count = 2 if total < 12_000.0 else max_points
    # Fractions between 0.16 and 0.84
    if count == 1:
        fracs = [0.5]
    else:
        step = (0.84 - 0.16) / (count - 1)
        fracs = [0.16 + i * step for i in range(count)]

    sampled: list[LatLon] = []
    idx = 0
    for f in fracs:
        target = total * f
        while idx < len(cum) - 1 and cum[idx] < target:
            idx += 1
        lon, lat = coords_lonlat[idx][0], coords_lonlat[idx][1]
        sampled.append(LatLon(lat=round(lat, 5), lon=round(lon, 5)))
    return sampled


async def _compute_route_leg(
    client: httpx.AsyncClient,
    api_key: str,
    start: LatLon,
    end: LatLon,
    *,
    via_points: list[LatLon] | None = None,
    avoid_highways: bool = False,
    expected_distance_m: float | None = None,
    fallback_static_s: float | None = None,
) -> TrafficLegEstimate | None:
    body: dict[str, Any] = {
        "origin": {"location": {"latLng": {"latitude": start.lat, "longitude": start.lon}}},
        "destination": {"location": {"latLng": {"latitude": end.lat, "longitude": end.lon}}},
        "travelMode": "DRIVE",
        "routingPreference": "TRAFFIC_AWARE",
    }
    if via_points:
        body["intermediates"] = [
            {
                "via": True,
                "location": {"latLng": {"latitude": pt.lat, "longitude": pt.lon}},
            }
            for pt in via_points
        ]
    if avoid_highways:
        body["routeModifiers"] = {"avoidHighways": True}

    headers = {
        "Content-Type": "application/json",
        "X-Goog-Api-Key": api_key,
        "X-Goog-FieldMask": "routes.duration,routes.staticDuration,routes.distanceMeters",
    }

    try:
        resp = await client.post(ROUTES_API_URL, json=body, headers=headers, timeout=TRAFFIC_TIMEOUT_S)
        if resp.status_code != 200:
            print(f"[traffic] Google Routes API HTTP {resp.status_code}: {resp.text[:180]}", flush=True)
            return None
        data = resp.json()
        routes = data.get("routes") or []
        if not routes:
            return None
        r0 = routes[0]
        dur_s = _parse_duration_s(r0.get("duration"))
        static_s = _parse_duration_s(r0.get("staticDuration")) or dur_s
        dist_m = float(r0.get("distanceMeters") or 0.0)
        if dur_s <= 0.0:
            return None

        # Sanity-check distance when probing our custom Simplest corridor
        matched = True
        if expected_distance_m and expected_distance_m > 500.0 and dist_m > 0.0:
            rel_diff = abs(dist_m - expected_distance_m) / expected_distance_m
            if rel_diff > 0.22 and fallback_static_s and fallback_static_s > 0.0:
                matched = False
                factor = max(0.95, min(1.85, dur_s / max(static_s, 1.0)))
                static_s = fallback_static_s
                dur_s = round(fallback_static_s * factor, 1)
                dist_m = expected_distance_m

        delay_s = max(0.0, dur_s - static_s)
        return TrafficLegEstimate(
            duration_s=round(dur_s, 1),
            static_duration_s=round(static_s, 1),
            delay_s=round(delay_s, 1),
            distance_m=round(dist_m, 1),
            congestion_level=_classify_congestion(dur_s, static_s),
            matched_corridor=matched,
        )
    except Exception as exc:
        print(f"[traffic] Google Routes API call failed: {exc}", flush=True)
        return None


def _fmt_mins_int(total_mins: int) -> str:
    m = max(1, total_mins)
    if m < 60:
        return f"{m} min"
    h, rem = divmod(m, 60)
    return f"{h} hr {rem} min" if rem else f"{h} hr"


def _leg_pair_mins(out_s: float, ret_s: float) -> int:
    return max(1, round(out_s / 60.0)) + max(1, round(ret_s / 60.0))


def _build_summary(
    rec_total_s: float | None,
    fast_total_s: float,
    same_route: bool,
    *,
    rec_total_mins: int | None = None,
    fast_total_mins: int | None = None,
) -> tuple[float | None, str]:
    fast_m = fast_total_mins if fast_total_mins is not None else max(1, round(fast_total_s / 60.0))
    if rec_total_s is None:
        return None, f"Fastest with live traffic: {_fmt_mins_int(fast_m)}"
    rec_m = rec_total_mins if rec_total_mins is not None else max(1, round(rec_total_s / 60.0))
    diff_s = round(rec_total_s - fast_total_s, 1)
    diff_min = rec_m - fast_m
    if same_route or diff_min == 0:
        return diff_s, f"Simplest matches fastest in live traffic ({_fmt_mins_int(fast_m)})"
    if diff_min < 0:
        return diff_s, (
            f"Simplest ({_fmt_mins_int(rec_m)}) is {abs(diff_min)} min faster "
            f"than highway baseline ({_fmt_mins_int(fast_m)}) in live traffic"
        )
    return diff_s, (
        f"Simplest: {_fmt_mins_int(rec_m)} vs. Fastest with live traffic: "
        f"{_fmt_mins_int(fast_m)} (+{diff_min} min)"
    )


def _traffic_cache_key(a: LatLon, b: LatLon, rec: RoundTripPair, same_route: bool) -> str:
    dist_bucket = round(rec.total_distance_m / 250.0)
    return f"{a.lat:.4f},{a.lon:.4f}|{b.lat:.4f},{b.lon:.4f}|{rec.id}|{dist_bucket}|{int(same_route)}"


async def fetch_live_traffic_comparison(
    origin: LatLon,
    destination: LatLon,
    recommended: RoundTripPair,
    fastest_baseline: RoundTripPair,
    *,
    bypass_cache: bool = False,
) -> LiveTrafficComparison | None:
    """
    Query Google Routes API v2 (TRAFFIC_AWARE) for live traffic comparison between:
    - Fastest baseline (A -> B and B -> A)
    - Recommended Simplest corridor (guided via 2-4 `via: true` shaping points)
    Gracefully returns None if GOOGLE_ROUTES_API_KEY is unset or the API fails/times out.
    """
    api_key = get_routes_api_key()
    if not api_key:
        return None

    same_route = recommended.id == fastest_baseline.id
    cache_key = _traffic_cache_key(origin, destination, recommended, same_route)
    if not bypass_cache:
        cached = TRAFFIC_CACHE.get(cache_key)
        if cached is not None:
            return cached.model_copy(update={"cached": True})

    client = _get_traffic_client()

    fast_out_task = _compute_route_leg(client, api_key, origin, destination)
    fast_ret_task = _compute_route_leg(client, api_key, destination, origin)

    if same_route:
        fast_out, fast_ret = await asyncio.gather(fast_out_task, fast_ret_task)
        rec_out, rec_ret = fast_out, fast_ret
    else:
        out_leg: LegRoute = recommended.outbound
        ret_leg: LegRoute = recommended.return_leg
        out_via = sample_via_points(out_leg.geometry.get("coordinates", []), max_points=4)
        ret_via = sample_via_points(ret_leg.geometry.get("coordinates", []), max_points=4)

        rec_out_task = _compute_route_leg(
            client,
            api_key,
            origin,
            destination,
            via_points=out_via,
            avoid_highways=out_leg.metrics.highway_pct < 5.0,
            expected_distance_m=out_leg.metrics.distance_m,
            fallback_static_s=out_leg.metrics.duration_s,
        )
        rec_ret_task = _compute_route_leg(
            client,
            api_key,
            destination,
            origin,
            via_points=ret_via,
            avoid_highways=ret_leg.metrics.highway_pct < 5.0,
            expected_distance_m=ret_leg.metrics.distance_m,
            fallback_static_s=ret_leg.metrics.duration_s,
        )
        fast_out, fast_ret, rec_out, rec_ret = await asyncio.gather(
            fast_out_task, fast_ret_task, rec_out_task, rec_ret_task
        )

    if fast_out is None or fast_ret is None:
        return None

    fast_total_s = round(fast_out.duration_s + fast_ret.duration_s, 1)
    fast_static_s = round(fast_out.static_duration_s + fast_ret.static_duration_s, 1)
    fast_delay_s = round(max(0.0, fast_total_s - fast_static_s), 1)
    fast_cong = _classify_congestion(fast_total_s, fast_static_s)
    fast_total_mins = _leg_pair_mins(fast_out.duration_s, fast_ret.duration_s)

    rec_total_s: float | None = None
    rec_delay_s: float | None = None
    rec_cong: str | None = None
    rec_total_mins: int | None = None
    if rec_out is not None and rec_ret is not None:
        rec_total_s = round(rec_out.duration_s + rec_ret.duration_s, 1)
        rec_static_s = round(rec_out.static_duration_s + rec_ret.static_duration_s, 1)
        rec_delay_s = round(max(0.0, rec_total_s - rec_static_s), 1)
        rec_cong = _classify_congestion(rec_total_s, rec_static_s)
        rec_total_mins = _leg_pair_mins(rec_out.duration_s, rec_ret.duration_s)

    diff_s, summary = _build_summary(
        rec_total_s,
        fast_total_s,
        same_route,
        rec_total_mins=rec_total_mins,
        fast_total_mins=fast_total_mins,
    )

    result = LiveTrafficComparison(
        provider="google_routes",
        fetched_at_utc=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        cached=False,
        fastest_outbound=fast_out,
        fastest_return=fast_ret,
        fastest_total_s=fast_total_s,
        fastest_static_total_s=fast_static_s,
        fastest_delay_s=fast_delay_s,
        fastest_congestion=fast_cong,
        recommended_outbound=rec_out,
        recommended_return=rec_ret,
        recommended_total_s=rec_total_s,
        recommended_delay_s=rec_delay_s,
        recommended_congestion=rec_cong,
        diff_vs_fastest_s=diff_s,
        summary_text=summary,
    )
    TRAFFIC_CACHE.set(cache_key, result)
    return result
