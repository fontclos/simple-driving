from __future__ import annotations

import asyncio
import math
import os
import time
from typing import Any

import httpx

from cache import TTLCache
from custom_models import build_simplicity_custom_model
from geometry_utils import build_corridor_feature_collection, routes_nearly_identical
from models import (
    LatLon,
    LegRoute,
    RoutePreferences,
    RoundTripPair,
    RoundTripRequest,
    RoundTripResponse,
)
from scorer import parse_and_score_leg, score_round_trip_pair

GRAPHHOPPER_URL = os.environ.get("GRAPHHOPPER_URL", "http://127.0.0.1:8989")

PATH_DETAILS = ["road_class", "curvature", "roundabout", "street_name"]

# Short-TTL in-memory cache for GraphHopper round-trip results (10 min TTL, 256 trips)
ROUTE_CACHE_TTL_S = float(os.environ.get("ROUTE_CACHE_TTL_S", "600"))
ROUTE_CACHE: TTLCache[RoundTripResponse] = TTLCache(max_size=256, ttl_s=ROUTE_CACHE_TTL_S)

# Reusable connection-pooled client for localhost GraphHopper calls
_GH_CLIENT: httpx.AsyncClient | None = None


def _get_gh_client() -> httpx.AsyncClient:
    global _GH_CLIENT
    if _GH_CLIENT is None or _GH_CLIENT.is_closed:
        _GH_CLIENT = httpx.AsyncClient(
            limits=httpx.Limits(max_connections=32, max_keepalive_connections=16),
            timeout=30.0,
        )
    return _GH_CLIENT


def _build_route_cache_key(req: RoundTripRequest) -> str:
    """Quantize coordinates to ~11 m (4 decimals) and prefs to 2 decimals for stable cache hits."""
    a, b, p = req.origin, req.destination, req.preferences
    return (
        f"{a.lat:.4f},{a.lon:.4f}|{b.lat:.4f},{b.lon:.4f}|"
        f"{p.avoid_highways:.2f},{p.avoid_backroads:.2f},{p.avoid_turns:.2f},"
        f"{p.avoid_left_turns:.2f},{p.avoid_roundabouts:.2f},{p.symmetry_strength:.2f},"
        f"{p.max_detour_pct:.1f},{p.corridor_radius_m:.0f}|{int(req.include_alternatives)}"
    )


class RouteValidationError(ValueError):
    """User-facing validation / out-of-coverage routing error (HTTP 422)."""
    pass


class GraphHopperError(RuntimeError):
    pass


def _beeline_m(a: LatLon, b: LatLon) -> float:
    r = 6371000.0
    p1, p2 = math.radians(a.lat), math.radians(b.lat)
    dp = p2 - p1
    dl = math.radians(b.lon - a.lon)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.atan2(math.sqrt(h), math.sqrt(max(0.0, 1.0 - h)))


def _friendly_gh_error(status_code: int, body_text: str) -> Exception:
    low = body_text.lower()
    if "pointoutofbounds" in low or "pointnotfound" in low or "cannot find point" in low:
        return RouteValidationError(
            "One of those points is outside the current Piemonte / Nord-Ovest map area (or not near a drivable road)."
        )
    if "connectionnotfound" in low or "connection between locations not found" in low:
        return RouteValidationError(
            "No drivable car route connects those two points. Try moving the pins onto main roads."
        )
    return GraphHopperError(f"Routing engine error (HTTP {status_code}): {body_text[:200]}")


async def _gh_route(
    client: httpx.AsyncClient,
    start: LatLon,
    end: LatLon,
    *,
    custom_model: dict[str, Any] | None = None,
    alternatives: bool = False,
    max_paths: int = 3,
    epsilon: float | None = None,
) -> list[dict[str, Any]]:
    """Query GraphHopper POST /route and return list of path objects."""
    payload: dict[str, Any] = {
        "profile": "car",
        "points": [[start.lon, start.lat], [end.lon, end.lat]],
        "points_encoded": False,
        "instructions": True,
        "locale": "en",
        "details": PATH_DETAILS,
    }

    if custom_model is not None:
        payload["ch.disable"] = True
        payload["lm.disable"] = True
        payload["custom_model"] = custom_model
        if epsilon is not None and epsilon > 1.0:
            payload["astarbi.epsilon"] = epsilon
        if alternatives:
            payload["algorithm"] = "alternative_route"
            payload["alternative_route.max_paths"] = max_paths
            payload["alternative_route.max_weight_factor"] = 1.65
            payload["alternative_route.max_share_factor"] = 0.72
    elif alternatives:
        payload["ch.disable"] = True
        payload["algorithm"] = "alternative_route"
        payload["alternative_route.max_paths"] = max_paths
    elif epsilon is not None and epsilon > 1.0:
        # Apply A* epsilon acceleration on long fastest-baseline queries too
        payload["ch.disable"] = True
        payload["lm.disable"] = True
        payload["astarbi.epsilon"] = epsilon

    resp = await client.post(f"{GRAPHHOPPER_URL}/route", json=payload, timeout=30.0)
    if resp.status_code != 200:
        raise _friendly_gh_error(resp.status_code, resp.text)

    data = resp.json()
    paths = data.get("paths", [])
    if not paths:
        raise RouteValidationError("No drivable route found between those two locations.")
    return paths


async def _safe_gh_route(
    client: httpx.AsyncClient,
    start: LatLon,
    end: LatLon,
    *,
    custom_model: dict[str, Any] | None = None,
    alternatives: bool = False,
    max_paths: int = 3,
    epsilon: float | None = None,
) -> list[dict[str, Any]]:
    try:
        return await _gh_route(
            client,
            start,
            end,
            custom_model=custom_model,
            alternatives=alternatives,
            max_paths=max_paths,
            epsilon=epsilon,
        )
    except Exception as exc:
        print(f"[solver] candidate route query failed: {exc}", flush=True)
        return []


def _dedup_legs(legs: list[tuple[str, LegRoute]]) -> list[tuple[str, LegRoute]]:
    unique: list[tuple[str, LegRoute]] = []
    for label, leg in legs:
        coords = leg.geometry.get("coordinates", [])
        if not any(
            routes_nearly_identical(coords, existing.geometry.get("coordinates", []))
            for _, existing in unique
        ):
            unique.append((label, leg))
    return unique


async def solve_round_trip_core(req: RoundTripRequest, *, bypass_cache: bool = False) -> RoundTripResponse:
    """
    Core GraphHopper Joint A <-> B Round-Trip Simplicity Solver (cached for 10 min):
    1. Validates endpoints & checks short-TTL route cache.
    2. Runs Fastest Baseline (A->B, B->A) AND Simple Candidate Seeds in ONE parallel wave.
       On long intercity trips (>65 km beeline), replaces costly alternative_route tree searches
       with fast multi-strength single-path seeds + adaptive A* epsilon.
    3. Buffers unique seeds into simplified GeoJSON corridors and solves partner legs in parallel.
    4. Scores all pairs jointly on Simplicity + Symmetry + Time Budget and deduplicates alternatives.
    """
    t0 = time.perf_counter()
    prefs = req.preferences
    a, b = req.origin, req.destination

    beeline = _beeline_m(a, b)
    if beeline < 30.0:
        raise RouteValidationError("Starting point and destination are at the same spot — choose two different places.")

    cache_key = _build_route_cache_key(req)
    if not bypass_cache:
        cached_resp = ROUTE_CACHE.get(cache_key)
        if cached_resp is not None:
            elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
            return cached_resp.model_copy(update={"cached": True, "compute_time_ms": elapsed_ms})

    # Adaptive A* epsilon: keeps long intercity drives fast (<3-5s) while staying exact on short city trips.
    # Corridor-attracted partner queries can safely use a slightly higher epsilon since the polygon guides search.
    if beeline > 80_000:
        fast_eps, seed_eps, corr_eps = 1.30, 1.35, 1.55
    elif beeline > 40_000:
        fast_eps, seed_eps, corr_eps = 1.15, 1.20, 1.35
    else:
        fast_eps, seed_eps, corr_eps = None, None, None

    is_long = beeline > 65_000
    is_medium = 45_000 < beeline <= 65_000

    client = _get_gh_client()

    # Phase 1 + 2 COMBINED in one parallel wave:
    # Fastest baseline (A->B, B->A) + diverse simplicity seeds
    full_model = build_simplicity_custom_model(prefs, strength_scale=1.0)
    gentle_model = build_simplicity_custom_model(prefs, strength_scale=0.55)

    fast_out_task = _gh_route(client, a, b, epsilon=fast_eps)
    fast_ret_task = _gh_route(client, b, a, epsilon=fast_eps)

    if is_long:
        # On >65 km trips, 4 fast single-path seeds at different strengths beat alternative_route by ~5x
        light_model = build_simplicity_custom_model(prefs, strength_scale=0.25)
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=full_model, alternatives=False, epsilon=seed_eps),
            _safe_gh_route(client, a, b, custom_model=gentle_model, alternatives=False, epsilon=seed_eps),
            _safe_gh_route(client, a, b, custom_model=light_model, alternatives=False, epsilon=seed_eps),
            _safe_gh_route(client, b, a, custom_model=full_model, alternatives=False, epsilon=seed_eps),
        ]
    elif is_medium:
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=full_model, alternatives=True, max_paths=2, epsilon=seed_eps),
            _safe_gh_route(client, a, b, custom_model=gentle_model, alternatives=False, epsilon=seed_eps),
            _safe_gh_route(client, b, a, custom_model=full_model, alternatives=False, epsilon=seed_eps),
        ]
    else:
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=full_model, alternatives=True, max_paths=3, epsilon=seed_eps),
            _safe_gh_route(client, a, b, custom_model=gentle_model, alternatives=False, epsilon=seed_eps),
            _safe_gh_route(client, b, a, custom_model=full_model, alternatives=True, max_paths=2, epsilon=seed_eps),
        ]

    # Run fastest baseline + all seed queries concurrently; surface baseline validation errors cleanly
    results = await asyncio.gather(fast_out_task, fast_ret_task, *seed_tasks, return_exceptions=True)
    fast_out_res, fast_ret_res = results[0], results[1]
    if isinstance(fast_out_res, BaseException):
        raise fast_out_res
    if isinstance(fast_ret_res, BaseException):
        raise fast_ret_res

    fast_out = parse_and_score_leg(fast_out_res[0], prefs)
    fast_ret = parse_and_score_leg(fast_ret_res[0], prefs)
    fastest_total_s = fast_out.metrics.duration_s + fast_ret.metrics.duration_s

    fastest_pair = score_round_trip_pair(
        pair_id="fastest_baseline",
        strategy_label="Fastest Baseline",
        outbound=fast_out,
        return_leg=fast_ret,
        fastest_total_duration_s=fastest_total_s,
        prefs=prefs,
    )

    seed_results = [r if not isinstance(r, BaseException) else [] for r in results[2:]]
    out_seeds_raw: list[tuple[str, LegRoute]] = []
    ret_seeds_raw: list[tuple[str, LegRoute]] = []

    if is_long:
        out_full_paths, out_gentle_paths, out_light_paths, ret_full_paths = seed_results
        for idx, p in enumerate(out_full_paths):
            out_seeds_raw.append((f"Simple Outbound #{idx + 1}", parse_and_score_leg(p, prefs)))
        for p in out_gentle_paths:
            out_seeds_raw.append(("Balanced Outbound", parse_and_score_leg(p, prefs)))
        for p in out_light_paths:
            out_seeds_raw.append(("Direct Outbound", parse_and_score_leg(p, prefs)))
        for idx, p in enumerate(ret_full_paths):
            ret_seeds_raw.append((f"Return-Anchored #{idx + 1}", parse_and_score_leg(p, prefs)))
    else:
        out_full_paths, out_gentle_paths, ret_full_paths = seed_results
        for idx, p in enumerate(out_full_paths):
            out_seeds_raw.append((f"Simple Outbound #{idx + 1}", parse_and_score_leg(p, prefs)))
        for p in out_gentle_paths:
            out_seeds_raw.append(("Balanced Outbound", parse_and_score_leg(p, prefs)))
        for idx, p in enumerate(ret_full_paths):
            ret_seeds_raw.append((f"Return-Anchored #{idx + 1}", parse_and_score_leg(p, prefs)))

    max_out_seeds = 3 if is_long else (3 if is_medium else 4)
    max_ret_seeds = 1 if (is_long or is_medium) else 2
    out_seeds = _dedup_legs(out_seeds_raw)[:max_out_seeds]
    ret_seeds = _dedup_legs(ret_seeds_raw)[:max_ret_seeds]

    # Phase 3: Corridor-attracted partner legs solved in parallel
    async def _pair_from_outbound(label: str, out_leg: LegRoute, scale: float) -> RoundTripPair | None:
        corridor = build_corridor_feature_collection(
            out_leg.geometry.get("coordinates", []),
            radius_m=prefs.corridor_radius_m,
        )
        ret_model = build_simplicity_custom_model(
            prefs,
            strength_scale=scale,
            corridor_areas=corridor,
            corridor_attraction=prefs.symmetry_strength,
        )
        paths = await _safe_gh_route(client, b, a, custom_model=ret_model, epsilon=corr_eps)
        if not paths:
            return None
        ret_leg = parse_and_score_leg(paths[0], prefs)
        return score_round_trip_pair(
            pair_id=f"out_{label.lower().replace(' ', '_')}",
            strategy_label=f"Simple Symmetric ({label})",
            outbound=out_leg,
            return_leg=ret_leg,
            fastest_total_duration_s=fastest_total_s,
            prefs=prefs,
        )

    async def _pair_from_return(label: str, ret_leg: LegRoute) -> RoundTripPair | None:
        corridor = build_corridor_feature_collection(
            ret_leg.geometry.get("coordinates", []),
            radius_m=prefs.corridor_radius_m,
        )
        out_model = build_simplicity_custom_model(
            prefs,
            strength_scale=1.0,
            corridor_areas=corridor,
            corridor_attraction=prefs.symmetry_strength,
        )
        paths = await _safe_gh_route(client, a, b, custom_model=out_model, epsilon=corr_eps)
        if not paths:
            return None
        out_leg = parse_and_score_leg(paths[0], prefs)
        return score_round_trip_pair(
            pair_id=f"ret_{label.lower().replace(' ', '_')}",
            strategy_label=f"Simple Symmetric ({label})",
            outbound=out_leg,
            return_leg=ret_leg,
            fastest_total_duration_s=fastest_total_s,
            prefs=prefs,
        )

    def _scale_for_label(label: str) -> float:
        if "Direct" in label:
            return 0.25
        if "Balanced" in label:
            return 0.55
        return 1.0

    pair_tasks = [
        _pair_from_outbound(label, leg, _scale_for_label(label))
        for label, leg in out_seeds
    ] + [
        _pair_from_return(label, leg)
        for label, leg in ret_seeds
    ]

    # Only run an extra Fastest-Corridor symmetry query if the fastest baseline isn't already symmetric
    if fastest_pair.symmetry.spatial_overlap_pct < 95.5:
        pair_tasks.append(_pair_from_outbound("Fastest Corridor", fast_out, 0.35))

    raw_pairs = await asyncio.gather(*pair_tasks)
    evaluated: list[RoundTripPair] = [p for p in raw_pairs if p is not None]
    evaluated.append(fastest_pair)

    # Phase 4: Rank & pick distinct alternatives (excluding duplicates of BOTH recommended and fastest_baseline)
    evaluated.sort(key=lambda p: p.combined_score, reverse=True)
    recommended = evaluated[0]

    alternatives: list[RoundTripPair] = []
    if req.include_alternatives:
        chosen = [recommended, fastest_pair]
        for cand in evaluated[1:]:
            if cand.id == "fastest_baseline":
                continue
            cand_out = cand.outbound.geometry.get("coordinates", [])
            cand_ret = cand.return_leg.geometry.get("coordinates", [])
            is_dup = any(
                routes_nearly_identical(cand_out, c.outbound.geometry.get("coordinates", []), threshold_pct=90.0)
                and routes_nearly_identical(cand_ret, c.return_leg.geometry.get("coordinates", []), threshold_pct=90.0)
                for c in chosen
            )
            if not is_dup:
                alternatives.append(cand)
                chosen.append(cand)
            if len(alternatives) >= 2:
                break

    elapsed_ms = int((time.perf_counter() - t0) * 1000)
    response = RoundTripResponse(
        recommended=recommended,
        fastest_baseline=fastest_pair,
        alternatives=alternatives,
        compute_time_ms=elapsed_ms,
        evaluated_pairs=len(evaluated),
        cached=False,
    )
    ROUTE_CACHE.set(cache_key, response)
    return response


async def solve_round_trip(req: RoundTripRequest) -> RoundTripResponse:
    """
    Public solver entry point:
    - Resolves symmetric simple round trips via cached GraphHopper solver (10 min TTL).
    - Optionally enriches with Google Routes API live traffic comparison (3 min TTL),
      gracefully skipped if GOOGLE_ROUTES_API_KEY is unset or include_traffic=False.
    """
    t0 = time.perf_counter()
    resp = await solve_round_trip_core(req)

    if req.include_traffic:
        from traffic import fetch_live_traffic_comparison, is_traffic_enabled

        if is_traffic_enabled():
            traffic = await fetch_live_traffic_comparison(
                req.origin,
                req.destination,
                resp.recommended,
                resp.fastest_baseline,
            )
            if traffic is not None:
                elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
                return resp.model_copy(update={"traffic": traffic, "compute_time_ms": elapsed_ms})

    return resp
