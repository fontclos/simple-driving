from __future__ import annotations

from typing import Any
from models import RoutePreferences


def build_simplicity_custom_model(
    prefs: RoutePreferences,
    *,
    strength_scale: float = 1.0,
    corridor_areas: dict[str, Any] | None = None,
    corridor_attraction: float = 0.0,
    ztl_block_features: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """
    Build a GraphHopper 11+ JSON custom_model encoding:
    - Soft avoidance of motorways & fast multi-lane merges (tolls/pedaggi remain neutral)
    - Soft avoidance of narrow/winding backroads & residential rat-running
    - Avoidance of narrow 1-lane roads & steep winding mountain hairpins
    - Soft avoidance of unpaved/gravel roads & ferries (never hard-blocked)
    - Time-dependent Italian ZTL polygon avoidance (`multiply_by: 0` for active ZTL areas)
    - Turn penalties for general turns, extra penalty for left turns, roundabouts,
      and switching off main roads onto minor streets
    - Optional GeoJSON corridor attraction for symmetric A <-> B planning & off-route rejoining
    """
    h = max(0.0, min(1.0, prefs.avoid_highways * strength_scale))
    b = max(0.0, min(1.0, prefs.avoid_backroads * strength_scale))
    t = max(0.0, min(1.0, prefs.avoid_turns * strength_scale))
    l = max(0.0, min(1.0, prefs.avoid_left_turns * strength_scale))
    r = max(0.0, min(1.0, prefs.avoid_roundabouts * strength_scale))
    nh = max(0.0, min(1.0, prefs.avoid_narrow_and_hairpins * strength_scale))
    uf = max(0.0, min(1.0, prefs.avoid_unpaved_and_ferries * max(0.65, strength_scale)))

    priority: list[dict[str, str]] = []
    turn_penalty: list[dict[str, str]] = []

    # 1. Highway / motorway avoidance (tolls/pedaggi are intentionally NOT penalized)
    if h > 0.01:
        mw_prio = round(max(0.08, 1.0 - 0.88 * h), 3)
        trunk_prio = round(max(0.25, 1.0 - 0.58 * h), 3)
        priority.append({"if": "road_class == MOTORWAY", "multiply_by": str(mw_prio)})
        priority.append({"if": "road_class == TRUNK", "multiply_by": str(trunk_prio)})
        priority.append(
            {
                "if": "road_class_link && (road_class == MOTORWAY || road_class == TRUNK)",
                "multiply_by": str(round(max(0.10, 1.0 - 0.82 * h), 3)),
            }
        )
        ramp_pen = round(50.0 * h, 1)
        if ramp_pen >= 1.0:
            turn_penalty.append(
                {
                    "if": "prev_road_class != road_class && (road_class == MOTORWAY || road_class == TRUNK)",
                    "add": str(ramp_pen),
                }
            )

    # 2. Minor backroad & residential rat-running avoidance
    if b > 0.01:
        res_prio = round(max(0.25, 1.0 - 0.60 * b), 3)
        unc_prio = round(max(0.22, 1.0 - 0.65 * b), 3)
        srv_prio = round(max(0.15, 1.0 - 0.78 * b), 3)

        priority.append({"if": "road_class == RESIDENTIAL", "multiply_by": str(res_prio)})
        priority.append({"if": "road_class == UNCLASSIFIED", "multiply_by": str(unc_prio)})
        priority.append(
            {
                "if": "road_class == SERVICE || road_class == LIVING_STREET",
                "multiply_by": str(srv_prio),
            }
        )
        priority.append({"if": "road_class == TRACK", "multiply_by": "0.1"})

        # Penalize leaving main roads onto residential/unclassified rat-runs
        ratrun_pen = round(35.0 * b, 1)
        if ratrun_pen >= 1.0:
            turn_penalty.append(
                {
                    "if": "(prev_road_class == PRIMARY || prev_road_class == SECONDARY || prev_road_class == TERTIARY) && (road_class == RESIDENTIAL || road_class == UNCLASSIFIED || road_class == SERVICE)",
                    "add": str(ratrun_pen),
                }
            )

    # 3. Narrow roads & steep winding mountain hairpin passes
    if nh > 0.01:
        # GraphHopper curvature is beeline/distance in (0..1]; lower = windier switchbacks
        curvy_prio = round(max(0.42, 1.0 - 0.50 * nh), 3)
        hairpin_prio = round(max(0.18, 1.0 - 0.78 * nh), 3)
        narrow_prio = round(max(0.24, 1.0 - 0.68 * nh), 3)
        one_lane_prio = round(max(0.32, 1.0 - 0.58 * nh), 3)

        priority.append({"if": "curvature < 0.88", "multiply_by": str(curvy_prio)})
        priority.append({"if": "curvature < 0.74", "multiply_by": str(hairpin_prio)})
        priority.append({"if": "max_width < 2.6", "multiply_by": str(narrow_prio)})
        priority.append(
            {
                "if": "lanes == 1 && (road_class == UNCLASSIFIED || road_class == TERTIARY || road_class == RESIDENTIAL)",
                "multiply_by": str(one_lane_prio),
            }
        )

    # 4. Soft avoidance of unpaved/gravel roads & ferries (avoid if possible only; never hard-blocked)
    if uf > 0.01:
        unpaved_prio = round(max(0.20, 1.0 - 0.74 * uf), 3)
        ferry_prio = round(max(0.22, 1.0 - 0.72 * uf), 3)
        priority.append(
            {
                "if": "surface == GRAVEL || surface == UNPAVED || surface == DIRT || surface == SAND || surface == COMPACTED || surface == FINE_GRAVEL || surface == GROUND",
                "multiply_by": str(unpaved_prio),
            }
        )
        priority.append({"if": "road_environment == FERRY", "multiply_by": str(ferry_prio)})

    # 5. Turn & left-turn penalties (seconds of equivalent routing cost; does not alter ETA)
    # In GraphHopper 11+: positive change_angle = right turn, negative = left turn.
    right_mod = round(14.0 * t, 1)
    right_sharp = round(24.0 * t, 1)
    left_mod = round(14.0 * t + 32.0 * l, 1)
    left_sharp = round(24.0 * t + 44.0 * l, 1)

    if max(right_mod, right_sharp, left_mod, left_sharp) >= 0.5:
        turn_penalty.append({"if": "change_angle > -25 && change_angle < 25", "add": "0"})
        if right_mod >= 0.5:
            turn_penalty.append({"else_if": "change_angle >= 25 && change_angle < 80", "add": str(right_mod)})
        if right_sharp >= 0.5:
            turn_penalty.append({"else_if": "change_angle >= 80 && change_angle <= 180", "add": str(right_sharp)})
        if left_mod >= 0.5:
            turn_penalty.append({"else_if": "change_angle <= -25 && change_angle > -80", "add": str(left_mod)})
        if left_sharp >= 0.5:
            turn_penalty.append({"else_if": "change_angle <= -80 && change_angle >= -180", "add": str(left_sharp)})

    # 6. Discourage frequent road-class switching (keep continuity on same corridor)
    switch_pen = round(10.0 * t, 1)
    if switch_pen >= 1.0:
        turn_penalty.append(
            {
                "if": "prev_road_class != road_class",
                "add": str(switch_pen),
            }
        )

    # 7. Roundabout avoidance via priority
    if r > 0.01:
        rb_prio = round(max(0.08, 1.0 - 0.85 * r), 3)
        priority.append({"if": "roundabout", "multiply_by": str(rb_prio)})

    # 8. Combine optional GeoJSON areas: corridor attraction + active ZTL blocks
    area_features: list[dict[str, Any]] = []
    if corridor_areas and corridor_attraction > 0.01:
        outside_prio = round(max(0.16, 1.0 - 0.80 * corridor_attraction), 3)
        priority.append({"if": "!in_corridor", "multiply_by": str(outside_prio)})
        area_features.extend(corridor_areas.get("features", []))

    if ztl_block_features:
        for feat in ztl_block_features:
            fid = feat.get("id")
            if fid:
                priority.append({"if": f"in_{fid}", "multiply_by": "0"})
                area_features.append(feat)

    model: dict[str, Any] = {
        "distance_influence": 70,
        "priority": priority,
        "turn_penalty": turn_penalty,
    }
    if area_features:
        model["areas"] = {
            "type": "FeatureCollection",
            "features": area_features,
        }

    return model
