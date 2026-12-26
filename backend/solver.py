from __future__ import annotations

import asyncio
import math
import os
import time
from datetime import timedelta
from typing import Any

import httpx

from cache import TTLCache
from custom_models import build_simplicity_custom_model
from geometry_utils import (
    build_corridor_feature_collection,
    compute_spatial_symmetry,
    routes_nearly_identical,
)
from models import (
    LatLon,
    LegRoute,
    RerouteRequest,
    RerouteResponse,
    RoutePreferences,
    RoundTripPair,
    RoundTripRequest,
    RoundTripResponse,
)
from scorer import parse_and_score_leg, score_one_way_pair, score_round_trip_pair
from ztl import evaluate_active_ztls, parse_rome_time

GRAPHHOPPER_URL = os.environ.get("GRAPHHOPPER_URL", "http://127.0.0.1:8989")

PATH_DETAILS = ["road_class", "curvature", "roundabout", "street_name", "max_speed"]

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


def _build_route_cache_key(
    req: RoundTripRequest,
    out_ztl_ids: list[str] | None = None,
    ret_ztl_ids: list[str] | None = None,
) -> str:
    """Quantize coordinates to ~11 m (4 decimals) and prefs to 2 decimals for stable cache hits."""
    a, b, p = req.origin, req.destination, req.preferences
    ztl_sig = f"{','.join(sorted(out_ztl_ids or []))};{','.join(sorted(ret_ztl_ids or []))}"
    return (
        f"{a.lat:.4f},{a.lon:.4f}|{b.lat:.4f},{b.lon:.4f}|"
        f"{p.avoid_highways:.2f},{p.avoid_backroads:.2f},{p.avoid_turns:.2f},"
        f"{p.avoid_left_turns:.2f},{p.avoid_roundabouts:.2f},"
        f"{p.avoid_narrow_and_hairpins:.2f},{p.avoid_unpaved_and_ferries:.2f},"
        f"{int(p.avoid_ztl)},{p.symmetry_strength:.2f},"
        f"{p.max_detour_pct:.1f},{p.corridor_radius_m:.0f}|"
        f"{int(req.include_return)}|{int(req.include_alternatives)}|{req.locale}|{ztl_sig}"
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


def _friendly_gh_error(status_code: int, body_text: str, locale: str = "en") -> Exception:
    low = body_text.lower()
    is_it = locale == "it"
    if "pointoutofbounds" in low or "pointnotfound" in low or "cannot find point" in low:
        return RouteValidationError(
            "Uno dei punti selezionati è fuori dall'area del Nord Italia (o non è vicino a una strada carrabile)."
            if is_it
            else "One of those points is outside the Northern Italy map area (or not near a drivable road)."
        )
    if "connectionnotfound" in low or "connection between locations not found" in low:
        return RouteValidationError(
            "Nessun percorso carrabile collega questi due punti. Prova a spostare i segnaposto su strade principali."
            if is_it
            else "No drivable car route connects those two points. Try moving the pins onto main roads."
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
    locale: str = "en",
) -> list[dict[str, Any]]:
    """Query GraphHopper POST /route and return list of path objects."""
    payload: dict[str, Any] = {
        "profile": "car",
        "points": [[start.lon, start.lat], [end.lon, end.lat]],
        "points_encoded": False,
        "instructions": True,
        "locale": locale if locale in ("en", "it") else "en",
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
        raise _friendly_gh_error(resp.status_code, resp.text, locale=locale)

    data = resp.json()
    paths = data.get("paths", [])
    if not paths:
        raise RouteValidationError(
            "Nessun percorso carrabile trovato tra questi due punti."
            if locale == "it"
            else "No drivable route found between those two locations."
        )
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
    locale: str = "en",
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
            locale=locale,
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
    1. Evaluates active Northern Italy ZTLs for outbound departure_time and return_time.
    2. Runs Fastest Baseline (A->B, B->A) AND Simple Candidate Seeds in ONE parallel wave.
       On long intercity trips (>65 km beeline), replaces costly alternative_route tree searches
       with fast multi-strength single-path seeds + adaptive A* epsilon.
    3. Buffers unique seeds into simplified GeoJSON corridors and solves partner legs in parallel,
       preserving active ZTL polygon avoidance on every leg.
    4. Scores all pairs jointly on Simplicity + Symmetry + Time Budget and deduplicates alternatives.
    """
    t0 = time.perf_counter()
    prefs = req.preferences
    a, b = req.origin, req.destination
    locale = req.locale if req.locale in ("en", "it") else "en"

    beeline = _beeline_m(a, b)
    if beeline < 30.0:
        raise RouteValidationError(
            "Partenza e destinazione coincidono — scegli due punti diversi."
            if locale == "it"
            else "Starting point and destination are at the same spot — choose two different places."
        )

    # Evaluate time-dependent ZTLs for outbound and return legs (Europe/Rome + Italian holidays)
    out_dt = parse_rome_time(req.departure_time)
    est_drive_min = max(20, int(round((beeline / 1000.0) * 1.35)))
    ret_dt = (
        parse_rome_time(req.return_time)
        if req.return_time
        else (out_dt + timedelta(minutes=est_drive_min + 120))
    )

    if prefs.avoid_ztl:
        out_ztl_feats, out_ztl_names, out_ztl_warns = evaluate_active_ztls(
            a, b, leg_name="outbound", travel_time_rome=out_dt, locale=locale
        )
        if req.include_return:
            ret_ztl_feats, ret_ztl_names, ret_ztl_warns = evaluate_active_ztls(
                b, a, leg_name="return", travel_time_rome=ret_dt, locale=locale
            )
        else:
            ret_ztl_feats, ret_ztl_names, ret_ztl_warns = [], [], []
    else:
        out_ztl_feats, out_ztl_names, out_ztl_warns = [], [], []
        ret_ztl_feats, ret_ztl_names, ret_ztl_warns = [], [], []

    all_ztl_warnings = out_ztl_warns + ret_ztl_warns
    all_blocked_names = sorted(set(out_ztl_names + ret_ztl_names))
    out_ztl_ids = [f["id"] for f in out_ztl_feats]
    ret_ztl_ids = [f["id"] for f in ret_ztl_feats]

    cache_key = _build_route_cache_key(req, out_ztl_ids, ret_ztl_ids)
    if not bypass_cache:
        cached_resp = ROUTE_CACHE.get(cache_key)
        if cached_resp is not None:
            elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
            return cached_resp.model_copy(update={"cached": True, "compute_time_ms": elapsed_ms})

    # Adaptive A* epsilon: keeps long intercity drives fast (<3-5s) while staying exact on short city trips.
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
    # Fastest baseline (respecting active ZTLs if present) + diverse simplicity seeds
    out_ztl_only_model = (
        build_simplicity_custom_model(
            RoutePreferences(
                avoid_highways=0.0,
                avoid_backroads=0.0,
                avoid_turns=0.0,
                avoid_left_turns=0.0,
                avoid_roundabouts=0.0,
                avoid_narrow_and_hairpins=0.0,
                avoid_unpaved_and_ferries=0.0,
                avoid_ztl=True,
                symmetry_strength=0.0,
            ),
            strength_scale=0.0,
            ztl_block_features=out_ztl_feats,
        )
        if out_ztl_feats
        else None
    )
    out_full_model = build_simplicity_custom_model(prefs, strength_scale=1.0, ztl_block_features=out_ztl_feats)
    out_gentle_model = build_simplicity_custom_model(prefs, strength_scale=0.55, ztl_block_features=out_ztl_feats)

    # Fast One-Way A -> B path (skip return-leg GraphHopper queries & corridor matching)
    if not req.include_return:
        fast_out_task = _gh_route(client, a, b, custom_model=out_ztl_only_model, epsilon=fast_eps, locale=locale)
        if is_long:
            out_light_model = build_simplicity_custom_model(prefs, strength_scale=0.25, ztl_block_features=out_ztl_feats)
            ow_seed_tasks = [
                _safe_gh_route(client, a, b, custom_model=out_full_model, alternatives=False, epsilon=seed_eps, locale=locale),
                _safe_gh_route(client, a, b, custom_model=out_gentle_model, alternatives=False, epsilon=seed_eps, locale=locale),
                _safe_gh_route(client, a, b, custom_model=out_light_model, alternatives=False, epsilon=seed_eps, locale=locale),
            ]
        else:
            ow_seed_tasks = [
                _safe_gh_route(client, a, b, custom_model=out_full_model, alternatives=True, max_paths=3, epsilon=seed_eps, locale=locale),
                _safe_gh_route(client, a, b, custom_model=out_gentle_model, alternatives=False, epsilon=seed_eps, locale=locale),
            ]
        ow_results = await asyncio.gather(fast_out_task, *ow_seed_tasks, return_exceptions=True)
        fast_out_res = ow_results[0]
        if isinstance(fast_out_res, BaseException):
            raise fast_out_res
        fast_out = parse_and_score_leg(fast_out_res[0], prefs)
        fastest_out_s = fast_out.metrics.duration_s
        fastest_pair = score_one_way_pair(
            pair_id="fastest_baseline",
            strategy_label="Fastest One-Way",
            outbound=fast_out,
            fastest_outbound_duration_s=fastest_out_s,
            prefs=prefs,
        )
        ow_seeds_raw: list[tuple[str, LegRoute]] = []
        for s_idx, res in enumerate(ow_results[1:]):
            paths = res if not isinstance(res, BaseException) else []
            for p_idx, path in enumerate(paths):
                lbl = f"Simple One-Way #{p_idx + 1}" if s_idx == 0 else ("Balanced One-Way" if s_idx == 1 else "Direct One-Way")
                ow_seeds_raw.append((lbl, parse_and_score_leg(path, prefs)))
        unique_ow = _dedup_legs(ow_seeds_raw)
        evaluated_ow: list[RoundTripPair] = [
            score_one_way_pair(
                pair_id=f"ow_{label.lower().replace(' ', '_').replace('#', '')}",
                strategy_label=label,
                outbound=leg,
                fastest_outbound_duration_s=fastest_out_s,
                prefs=prefs,
            )
            for label, leg in unique_ow
        ]
        evaluated_ow.append(fastest_pair)
        evaluated_ow.sort(key=lambda p: p.combined_score, reverse=True)
        recommended_ow = evaluated_ow[0]
        alternatives_ow: list[RoundTripPair] = []
        if req.include_alternatives:
            chosen = [recommended_ow, fastest_pair]
            for cand in evaluated_ow[1:]:
                if cand.id == "fastest_baseline":
                    continue
                cand_out = cand.outbound.geometry.get("coordinates", [])
                if not any(
                    routes_nearly_identical(cand_out, c.outbound.geometry.get("coordinates", []), threshold_pct=90.0)
                    for c in chosen
                ):
                    alternatives_ow.append(cand)
                    chosen.append(cand)
                if len(alternatives_ow) >= 2:
                    break
        elapsed_ms = int((time.perf_counter() - t0) * 1000)
        response_ow = RoundTripResponse(
            recommended=recommended_ow,
            fastest_baseline=fastest_pair,
            alternatives=alternatives_ow,
            include_return=False,
            compute_time_ms=elapsed_ms,
            evaluated_pairs=len(evaluated_ow),
            cached=False,
            ztl_warnings=all_ztl_warnings,
            ztl_blocked_zones=all_blocked_names,
        )
        ROUTE_CACHE.set(cache_key, response_ow)
        return response_ow

    ret_ztl_only_model = (
        build_simplicity_custom_model(
            RoutePreferences(
                avoid_highways=0.0,
                avoid_backroads=0.0,
                avoid_turns=0.0,
                avoid_left_turns=0.0,
                avoid_roundabouts=0.0,
                avoid_narrow_and_hairpins=0.0,
                avoid_unpaved_and_ferries=0.0,
                avoid_ztl=True,
                symmetry_strength=0.0,
            ),
            strength_scale=0.0,
            ztl_block_features=ret_ztl_feats,
        )
        if ret_ztl_feats
        else None
    )

    ret_full_model = build_simplicity_custom_model(prefs, strength_scale=1.0, ztl_block_features=ret_ztl_feats)

    fast_out_task = _gh_route(client, a, b, custom_model=out_ztl_only_model, epsilon=fast_eps, locale=locale)
    fast_ret_task = _gh_route(client, b, a, custom_model=ret_ztl_only_model, epsilon=fast_eps, locale=locale)

    if is_long:
        out_light_model = build_simplicity_custom_model(prefs, strength_scale=0.25, ztl_block_features=out_ztl_feats)
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=out_full_model, alternatives=False, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, a, b, custom_model=out_gentle_model, alternatives=False, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, a, b, custom_model=out_light_model, alternatives=False, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, b, a, custom_model=ret_full_model, alternatives=False, epsilon=seed_eps, locale=locale),
        ]
    elif is_medium:
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=out_full_model, alternatives=True, max_paths=2, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, a, b, custom_model=out_gentle_model, alternatives=False, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, b, a, custom_model=ret_full_model, alternatives=False, epsilon=seed_eps, locale=locale),
        ]
    else:
        seed_tasks = [
            _safe_gh_route(client, a, b, custom_model=out_full_model, alternatives=True, max_paths=3, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, a, b, custom_model=out_gentle_model, alternatives=False, epsilon=seed_eps, locale=locale),
            _safe_gh_route(client, b, a, custom_model=ret_full_model, alternatives=True, max_paths=2, epsilon=seed_eps, locale=locale),
        ]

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
            ztl_block_features=ret_ztl_feats,
        )
        paths = await _safe_gh_route(client, b, a, custom_model=ret_model, epsilon=corr_eps, locale=locale)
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
            ztl_block_features=out_ztl_feats,
        )
        paths = await _safe_gh_route(client, a, b, custom_model=out_model, epsilon=corr_eps, locale=locale)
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

    if fastest_pair.symmetry.spatial_overlap_pct < 95.5:
        pair_tasks.append(_pair_from_outbound("Fastest Corridor", fast_out, 0.35))

    raw_pairs = await asyncio.gather(*pair_tasks)
    evaluated: list[RoundTripPair] = [p for p in raw_pairs if p is not None]
    evaluated.append(fastest_pair)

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
        ztl_warnings=all_ztl_warnings,
        ztl_blocked_zones=all_blocked_names,
    )
    ROUTE_CACHE.set(cache_key, response)
    return response


async def solve_round_trip(req: RoundTripRequest) -> RoundTripResponse:
    """
    Public solver entry point:
    - Resolves symmetric simple round trips via cached GraphHopper solver (10 min TTL).
    - Always enriches displayed pairs with calibrated Google Routes live traffic ETAs
      (3 min TTL), falling back to GraphHopper estimated times only when traffic is
      unreachable or over quota (populating traffic_status + traffic_notice for the UI).
    """
    t0 = time.perf_counter()
    resp = await solve_round_trip_core(req)

    if req.include_traffic:
        from traffic import enrich_response_with_live_traffic

        enriched = await enrich_response_with_live_traffic(
            req.origin,
            req.destination,
            resp,
            locale=req.locale,
        )
        elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
        return enriched.model_copy(update={"compute_time_ms": elapsed_ms})

    return resp


def _slice_remaining_corridor(current: LatLon, corridor_coords: list[list[float]]) -> list[list[float]]:
    """Slice original route from the closest vertex to current GPS onward toward destination."""
    if len(corridor_coords) < 2:
        return corridor_coords
    best_idx = 0
    best_d = float("inf")
    for i, pt in enumerate(corridor_coords):
        if len(pt) < 2:
            continue
        d = _beeline_m(current, LatLon(lat=pt[1], lon=pt[0]))
        if d < best_d:
            best_d = d
            best_idx = i
    # Keep at least the final 2 vertices so the corridor polygon stays valid
    start_idx = min(best_idx, len(corridor_coords) - 2)
    return corridor_coords[start_idx:]


async def solve_simple_reroute(req: RerouteRequest) -> RerouteResponse:
    """
    Off-route rerouting for Android turn-by-turn navigation:
    Rejoins the driver's original simple/familiar corridor ASAP rather than snapping onto
    a sudden motorway shortcut, while honoring active time-dependent ZTLs.
    """
    t0 = time.perf_counter()
    a, b = req.current_position, req.destination
    prefs = req.preferences
    locale = req.locale if req.locale in ("en", "it") else "en"

    beeline = _beeline_m(a, b)
    if beeline < 25.0:
        raise RouteValidationError(
            "Sei già arrivato a destinazione."
            if locale == "it"
            else "Already at destination."
        )

    travel_dt = parse_rome_time(req.departure_time)
    if prefs.avoid_ztl:
        ztl_feats, ztl_names, ztl_warns = evaluate_active_ztls(
            a, b, leg_name="reroute", travel_time_rome=travel_dt, locale=locale
        )
    else:
        ztl_feats, ztl_names, ztl_warns = [], [], []

    remaining = _slice_remaining_corridor(a, req.original_corridor_coords)
    corridor = (
        build_corridor_feature_collection(remaining, radius_m=max(prefs.corridor_radius_m, 95.0))
        if len(remaining) >= 2
        else None
    )

    model = build_simplicity_custom_model(
        prefs,
        strength_scale=0.9,
        corridor_areas=corridor,
        corridor_attraction=0.88 if corridor else 0.0,
        ztl_block_features=ztl_feats,
    )

    eps = 1.25 if beeline > 45_000 else None
    client = _get_gh_client()
    paths = await _gh_route(client, a, b, custom_model=model, epsilon=eps, locale=locale)
    leg = parse_and_score_leg(paths[0], prefs)

    rejoined_pct = 0.0
    if len(remaining) >= 2:
        sym = compute_spatial_symmetry(
            leg.geometry.get("coordinates", []),
            remaining,
            radius_m=max(prefs.corridor_radius_m, 95.0),
        )
        rejoined_pct = sym["outbound_in_return_pct"]

    elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
    return RerouteResponse(
        leg=leg,
        rejoined_corridor_pct=round(rejoined_pct, 1),
        compute_time_ms=elapsed_ms,
        ztl_warnings=ztl_warns,
        ztl_blocked_zones=sorted(set(ztl_names)),
    )
