from __future__ import annotations

import asyncio
import os
import time
from typing import Any

import httpx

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


import math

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


async def solve_round_trip(req: RoundTripRequest) -> RoundTripResponse:
    """
    Joint A <-> B Round-Trip Simplicity Solver:
    1. Validates endpoints & computes fastest baseline A -> B and B -> A.
    2. Generates diverse simple candidate routes in BOTH directions (A->B and B->A)
       at full simplicity strength and a gentler-detour strength.
    3. For each unique candidate, buffers its polyline into a GeoJSON corridor and
       solves the partner leg attracted to that corridor inside GraphHopper.
    4. Scores all pairs jointly on Simplicity + Symmetry + Time Budget.
    """
    t0 = time.perf_counter()
    prefs = req.preferences
    a, b = req.origin, req.destination

    beeline = _beeline_m(a, b)
    if beeline < 30.0:
        raise RouteValidationError("Starting point and destination are at the same spot — choose two different places.")

    # Use GraphHopper's A* epsilon heuristic on longer intercity drives (>40 km beeline)
    # to keep response times brisk (~2-5s instead of 15s+) with minimal optimality loss.
    eps = 1.35 if beeline > 80_000 else (1.2 if beeline > 40_000 else None)

    async with httpx.AsyncClient() as client:
        # Phase 1: Fastest baseline
        fast_out_paths, fast_ret_paths = await asyncio.gather(
            _gh_route(client, a, b),
            _gh_route(client, b, a),
        )
        fast_out = parse_and_score_leg(fast_out_paths[0], prefs)
        fast_ret = parse_and_score_leg(fast_ret_paths[0], prefs)
        fastest_total_s = fast_out.metrics.duration_s + fast_ret.metrics.duration_s

        fastest_pair = score_round_trip_pair(
            pair_id="fastest_baseline",
            strategy_label="Fastest Baseline",
            outbound=fast_out,
            return_leg=fast_ret,
            fastest_total_duration_s=fastest_total_s,
            prefs=prefs,
        )

        # Phase 2: Diverse simple candidate generation (outbound + reverse seeds)
        full_model = build_simplicity_custom_model(prefs, strength_scale=1.0)
        gentle_model = build_simplicity_custom_model(prefs, strength_scale=0.55)

        out_full_task = _safe_gh_route(client, a, b, custom_model=full_model, alternatives=True, max_paths=3, epsilon=eps)
        out_gentle_task = _safe_gh_route(client, a, b, custom_model=gentle_model, alternatives=False, epsilon=eps)
        ret_full_task = _safe_gh_route(client, b, a, custom_model=full_model, alternatives=True, max_paths=2, epsilon=eps)

        out_full_paths, out_gentle_paths, ret_full_paths = await asyncio.gather(
            out_full_task, out_gentle_task, ret_full_task
        )

        out_seeds_raw: list[tuple[str, LegRoute]] = []
        for idx, p in enumerate(out_full_paths):
            out_seeds_raw.append((f"Simple Outbound #{idx + 1}", parse_and_score_leg(p, prefs)))
        for p in out_gentle_paths:
            out_seeds_raw.append(("Balanced Outbound", parse_and_score_leg(p, prefs)))

        ret_seeds_raw: list[tuple[str, LegRoute]] = []
        for idx, p in enumerate(ret_full_paths):
            ret_seeds_raw.append((f"Return-Anchored #{idx + 1}", parse_and_score_leg(p, prefs)))

        out_seeds = _dedup_legs(out_seeds_raw)[:4]
        ret_seeds = _dedup_legs(ret_seeds_raw)[:2]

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
            paths = await _safe_gh_route(client, b, a, custom_model=ret_model, epsilon=eps)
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
            paths = await _safe_gh_route(client, a, b, custom_model=out_model, epsilon=eps)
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

        pair_tasks = [
            _pair_from_outbound(label, leg, 0.55 if "Balanced" in label else 1.0)
            for label, leg in out_seeds
        ] + [
            _pair_from_return(label, leg)
            for label, leg in ret_seeds
        ] + [
            _pair_from_outbound("Fastest Corridor", fast_out, 0.35),
        ]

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
    return RoundTripResponse(
        recommended=recommended,
        fastest_baseline=fastest_pair,
        alternatives=alternatives,
        compute_time_ms=elapsed_ms,
        evaluated_pairs=len(evaluated),
    )
