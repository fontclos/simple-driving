from __future__ import annotations

import math
from typing import Any

from models import (
    LegMetrics,
    LegRoute,
    ManeuverItem,
    RoutePreferences,
    RoundTripPair,
    SymmetryMetrics,
)
from cameras import find_cameras_along_route
from geometry_utils import compute_spatial_symmetry

HIGHWAY_CLASSES = {"motorway", "trunk"}
MAIN_ROAD_CLASSES = {"primary", "secondary", "tertiary"}
BACKROAD_CLASSES = {"residential", "unclassified", "service", "living_street", "track", "other"}

# GraphHopper instruction sign codes
TURN_SIGNS = {-3, -2, -1, 1, 2, 3, 6, -8, 8, -98}
LEFT_TURN_SIGNS = {-3, -2, -8}
SHARP_TURN_SIGNS = {-3, 3, -8, 8, -98}


def _haversine_m(c1: list[float], c2: list[float]) -> float:
    lon1, lat1 = c1[0], c1[1]
    lon2, lat2 = c2[0], c2[1]
    r = 6371000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def _cumulative_distances(coords: list[list[float]]) -> list[float]:
    cum = [0.0]
    for i in range(1, len(coords)):
        cum.append(cum[-1] + _haversine_m(coords[i - 1], coords[i]))
    return cum


def _span_length(cum: list[float], start_idx: int, end_idx: int) -> float:
    s = max(0, min(start_idx, len(cum) - 1))
    e = max(0, min(end_idx, len(cum) - 1))
    return max(0.0, cum[e] - cum[s])


def parse_and_score_leg(gh_path: dict[str, Any], prefs: RoutePreferences) -> LegRoute:
    """Convert a GraphHopper path object into a scored LegRoute with speed limits and cameras."""
    points = gh_path.get("points", {})
    coords: list[list[float]] = points.get("coordinates", [])
    cum = _cumulative_distances(coords)
    total_geom_m = cum[-1] if cum else max(float(gh_path.get("distance", 1.0)), 1.0)
    distance_m = float(gh_path.get("distance", total_geom_m))
    duration_s = float(gh_path.get("time", 0.0)) / 1000.0

    raw_instructions = gh_path.get("instructions", [])
    maneuvers: list[ManeuverItem] = []
    total_turns = 0
    left_turns = 0
    sharp_turns = 0
    roundabouts = 0

    for ins in raw_instructions:
        sign = int(ins.get("sign", 0))
        interval = ins.get("interval", [0, 0])
        pt_idx = interval[0] if interval else 0
        lat = coords[pt_idx][1] if 0 <= pt_idx < len(coords) else None
        lon = coords[pt_idx][0] if 0 <= pt_idx < len(coords) else None
        exit_num_raw = ins.get("exit_number")
        exit_number = int(exit_num_raw) if exit_num_raw is not None else None

        maneuvers.append(
            ManeuverItem(
                text=str(ins.get("text", "")),
                sign=sign,
                distance_m=round(float(ins.get("distance", 0.0)), 1),
                time_s=round(float(ins.get("time", 0.0)) / 1000.0, 1),
                street_name=str(ins.get("street_name", "") or ""),
                lat=lat,
                lon=lon,
                exit_number=exit_number,
                interval=[int(interval[0]), int(interval[1])] if len(interval) >= 2 else None,
            )
        )

        if sign in TURN_SIGNS:
            total_turns += 1
        if sign in LEFT_TURN_SIGNS:
            left_turns += 1
        if sign in SHARP_TURN_SIGNS:
            sharp_turns += 1
        if sign == 6:
            roundabouts += 1

    details = gh_path.get("details", {})

    # Road class breakdown & transitions
    hw_m = 0.0
    main_m = 0.0
    back_m = 0.0
    road_class_switches = 0
    prev_cls: str | None = None

    for seg in details.get("road_class", []):
        s_idx, e_idx, val = seg[0], seg[1], str(seg[2]).lower()
        seg_len = _span_length(cum, s_idx, e_idx)
        if val in HIGHWAY_CLASSES:
            hw_m += seg_len
        elif val in MAIN_ROAD_CLASSES:
            main_m += seg_len
        elif val in BACKROAD_CLASSES:
            back_m += seg_len

        if prev_cls is not None and val != prev_cls and seg_len >= 40.0:
            road_class_switches += 1
        if seg_len >= 40.0:
            prev_cls = val

    denom = max(total_geom_m, 1.0)
    highway_pct = round(min(100.0, 100.0 * hw_m / denom), 1)
    main_road_pct = round(min(100.0, 100.0 * main_m / denom), 1)
    backroad_pct = round(min(100.0, 100.0 * back_m / denom), 1)

    # Distance-weighted average curvature (1.0 = straight, lower = windier)
    curv_sum = 0.0
    curv_len = 0.0
    for seg in details.get("curvature", []):
        s_idx, e_idx, val = seg[0], seg[1], seg[2]
        if val is None:
            continue
        seg_len = _span_length(cum, s_idx, e_idx)
        curv_sum += float(val) * seg_len
        curv_len += seg_len
    avg_curvature = round(curv_sum / curv_len, 3) if curv_len > 0 else 0.96

    # Compact per-segment speed limits ([start_idx, end_idx, kmh]) for offline Android HUD
    speed_limits: list[list[Any]] = []
    for seg in details.get("max_speed", []):
        if len(seg) < 3 or seg[2] is None:
            continue
        try:
            spd = int(round(float(seg[2])))
            if 10 <= spd <= 150:
                speed_limits.append([int(seg[0]), int(seg[1]), spd])
        except (TypeError, ValueError):
            continue

    # Named roads weighted by length
    road_lengths: dict[str, float] = {}
    for seg in details.get("street_name", []):
        s_idx, e_idx, name = seg[0], seg[1], seg[2]
        if not name:
            continue
        clean = str(name).strip()
        if not clean:
            continue
        road_lengths[clean] = road_lengths.get(clean, 0.0) + _span_length(cum, s_idx, e_idx)

    named_roads = [
        name
        for name, length in sorted(road_lengths.items(), key=lambda kv: kv[1], reverse=True)
        if length >= min(150.0, distance_m * 0.03)
    ][:15]

    # Simplicity Score (0..100, higher = simpler)
    dist_km = max(distance_m / 1000.0, 1.0)
    turns_per_10km = total_turns / max(dist_km / 10.0, 0.5)

    p_turns = min(30.0, 1.9 * turns_per_10km + 0.5 * total_turns) * (0.45 + 0.55 * prefs.avoid_turns)
    p_left = min(22.0, 2.8 * left_turns) * (0.35 + 0.65 * prefs.avoid_left_turns)
    p_rb = min(16.0, 2.2 * roundabouts) * (0.30 + 0.70 * prefs.avoid_roundabouts)
    p_hw = min(26.0, 0.32 * highway_pct) * prefs.avoid_highways
    p_back = min(24.0, 0.42 * backroad_pct) * prefs.avoid_backroads
    p_switch = min(10.0, 0.55 * road_class_switches) * (0.40 + 0.60 * prefs.avoid_turns)
    p_curv = min(14.0, max(0.0, 0.95 - avg_curvature) * 105.0) * max(prefs.avoid_backroads, prefs.avoid_narrow_and_hairpins)

    simplicity = max(0.0, min(100.0, 100.0 - (p_turns + p_left + p_rb + p_hw + p_back + p_switch + p_curv)))

    metrics = LegMetrics(
        distance_m=round(distance_m, 1),
        duration_s=round(duration_s, 1),
        total_turns=total_turns,
        left_turns=left_turns,
        sharp_turns=sharp_turns,
        roundabouts=roundabouts,
        highway_pct=highway_pct,
        main_road_pct=main_road_pct,
        backroad_pct=backroad_pct,
        road_class_switches=road_class_switches,
        avg_curvature=avg_curvature,
        simplicity_score=round(simplicity, 1),
        named_roads=named_roads,
    )

    speed_cameras = find_cameras_along_route(coords)

    return LegRoute(
        geometry={"type": "LineString", "coordinates": coords},
        metrics=metrics,
        instructions=maneuvers,
        speed_limits=speed_limits,
        speed_cameras=speed_cameras,
    )


def score_round_trip_pair(
    pair_id: str,
    strategy_label: str,
    outbound: LegRoute,
    return_leg: LegRoute,
    fastest_total_duration_s: float,
    prefs: RoutePreferences,
) -> RoundTripPair:
    """Evaluate symmetry, simplicity, and time budget for an (outbound, return) pair."""
    out_coords = outbound.geometry.get("coordinates", [])
    ret_coords = return_leg.geometry.get("coordinates", [])

    spatial = compute_spatial_symmetry(out_coords, ret_coords, radius_m=prefs.corridor_radius_m)

    # Named road overlap
    out_set = set(outbound.metrics.named_roads)
    ret_set = set(return_leg.metrics.named_roads)
    union_roads = out_set | ret_set
    shared_roads = [r for r in outbound.metrics.named_roads if r in ret_set]
    shared_names_pct = (
        round(100.0 * len(shared_roads) / len(union_roads), 1)
        if union_roads
        else spatial["spatial_overlap_pct"]
    )

    symmetry_score = round(
        0.78 * spatial["spatial_overlap_pct"] + 0.22 * shared_names_pct,
        1,
    )

    symmetry = SymmetryMetrics(
        spatial_overlap_pct=spatial["spatial_overlap_pct"],
        outbound_in_return_pct=spatial["outbound_in_return_pct"],
        return_in_outbound_pct=spatial["return_in_outbound_pct"],
        shared_road_names_pct=shared_names_pct,
        shared_roads=shared_roads,
        symmetry_score=symmetry_score,
    )

    total_duration_s = round(outbound.metrics.duration_s + return_leg.metrics.duration_s, 1)
    total_distance_m = round(outbound.metrics.distance_m + return_leg.metrics.distance_m, 1)
    overhead_pct = round(
        100.0 * (total_duration_s - fastest_total_duration_s) / max(fastest_total_duration_s, 1.0),
        1,
    )
    if abs(overhead_pct) < 0.05:
        overhead_pct = 0.0

    avg_simplicity = round(
        (outbound.metrics.simplicity_score + return_leg.metrics.simplicity_score) / 2.0,
        1,
    )

    # Balance simplicity and symmetry so symmetry never overrides awful complexity,
    # while strongly preferring matched corridors when simplicity is comparable.
    w_sym = 0.10 + 0.36 * prefs.symmetry_strength
    raw_quality = (1.0 - w_sym) * avg_simplicity + w_sym * symmetry_score

    # Smooth time-overhead penalty: mild within budget, steeper beyond max_detour_pct
    mild_time_pen = 0.14 * max(0.0, overhead_pct)
    over_budget_pen = 1.15 * max(0.0, overhead_pct - prefs.max_detour_pct)
    combined = max(0.0, min(100.0, raw_quality - mild_time_pen - over_budget_pen))

    return RoundTripPair(
        id=pair_id,
        strategy_label=strategy_label,
        outbound=outbound,
        return_leg=return_leg,
        symmetry=symmetry,
        shared_geometry=spatial["shared_geometry"],
        outbound_only_geometry=spatial["outbound_only_geometry"],
        return_only_geometry=spatial["return_only_geometry"],
        total_duration_s=total_duration_s,
        total_distance_m=total_distance_m,
        time_overhead_vs_fastest_pct=overhead_pct,
        avg_simplicity_score=avg_simplicity,
        combined_score=round(combined, 1),
    )


def score_one_way_pair(
    pair_id: str,
    strategy_label: str,
    outbound: LegRoute,
    fastest_outbound_duration_s: float,
    prefs: RoutePreferences,
) -> RoundTripPair:
    """Evaluate a one-way A->B route purely on calm simplicity and time budget."""
    out_coords = outbound.geometry.get("coordinates", [])
    total_duration_s = round(outbound.metrics.duration_s, 1)
    total_distance_m = round(outbound.metrics.distance_m, 1)
    overhead_pct = round(
        100.0 * (total_duration_s - fastest_outbound_duration_s) / max(fastest_outbound_duration_s, 1.0),
        1,
    )
    if abs(overhead_pct) < 0.05:
        overhead_pct = 0.0

    simplicity = round(outbound.metrics.simplicity_score, 1)
    mild_time_pen = 0.14 * max(0.0, overhead_pct)
    over_budget_pen = 1.15 * max(0.0, overhead_pct - prefs.max_detour_pct)
    combined = max(0.0, min(100.0, simplicity - mild_time_pen - over_budget_pen))

    symmetry = SymmetryMetrics(
        spatial_overlap_pct=100.0,
        outbound_in_return_pct=100.0,
        return_in_outbound_pct=100.0,
        shared_road_names_pct=100.0,
        shared_roads=list(outbound.metrics.named_roads),
        symmetry_score=100.0,
    )
    empty_ml = {"type": "MultiLineString", "coordinates": []}

    return RoundTripPair(
        id=pair_id,
        strategy_label=strategy_label,
        outbound=outbound,
        return_leg=outbound,
        symmetry=symmetry,
        shared_geometry={"type": "MultiLineString", "coordinates": [out_coords]} if out_coords else empty_ml,
        outbound_only_geometry=empty_ml,
        return_only_geometry=empty_ml,
        total_duration_s=total_duration_s,
        total_distance_m=total_distance_m,
        time_overhead_vs_fastest_pct=overhead_pct,
        avg_simplicity_score=simplicity,
        combined_score=round(combined, 1),
    )

