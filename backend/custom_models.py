from __future__ import annotations

from typing import Any
from models import RoutePreferences


def build_simplicity_custom_model(
    prefs: RoutePreferences,
    *,
    strength_scale: float = 1.0,
    corridor_areas: dict[str, Any] | None = None,
    corridor_attraction: float = 0.0,
) -> dict[str, Any]:
    """
    Build a GraphHopper 11+ JSON custom_model encoding:
    - Soft avoidance of motorways & fast multi-lane merges
    - Soft avoidance of narrow/winding backroads & residential rat-running
    - Turn penalties for general turns, extra penalty for left turns, roundabouts,
      and switching off main roads onto minor streets
    - Optional GeoJSON corridor attraction for symmetric A <-> B planning
    """
    h = max(0.0, min(1.0, prefs.avoid_highways * strength_scale))
    b = max(0.0, min(1.0, prefs.avoid_backroads * strength_scale))
    t = max(0.0, min(1.0, prefs.avoid_turns * strength_scale))
    l = max(0.0, min(1.0, prefs.avoid_left_turns * strength_scale))
    r = max(0.0, min(1.0, prefs.avoid_roundabouts * strength_scale))

    priority: list[dict[str, str]] = []
    turn_penalty: list[dict[str, str]] = []

    # 1. Highway / motorway avoidance (keeps primary/secondary roads preferred)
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

    # 2. Narrow, winding, and minor backroad avoidance
    if b > 0.01:
        res_prio = round(max(0.25, 1.0 - 0.60 * b), 3)
        unc_prio = round(max(0.22, 1.0 - 0.65 * b), 3)
        srv_prio = round(max(0.15, 1.0 - 0.78 * b), 3)
        curvy_prio = round(max(0.45, 1.0 - 0.45 * b), 3)
        narrow_prio = round(max(0.30, 1.0 - 0.60 * b), 3)

        priority.append({"if": "road_class == RESIDENTIAL", "multiply_by": str(res_prio)})
        priority.append({"if": "road_class == UNCLASSIFIED", "multiply_by": str(unc_prio)})
        priority.append(
            {
                "if": "road_class == SERVICE || road_class == LIVING_STREET",
                "multiply_by": str(srv_prio),
            }
        )
        priority.append({"if": "road_class == TRACK", "multiply_by": "0.1"})
        # GraphHopper curvature is beeline/distance in (0..1]; lower = windier
        priority.append({"if": "curvature < 0.88", "multiply_by": str(curvy_prio)})
        priority.append({"if": "max_width < 2.6", "multiply_by": str(narrow_prio)})

        # Penalize leaving main roads onto residential/unclassified rat-runs
        ratrun_pen = round(35.0 * b, 1)
        if ratrun_pen >= 1.0:
            turn_penalty.append(
                {
                    "if": "(prev_road_class == PRIMARY || prev_road_class == SECONDARY || prev_road_class == TERTIARY) && (road_class == RESIDENTIAL || road_class == UNCLASSIFIED || road_class == SERVICE)",
                    "add": str(ratrun_pen),
                }
            )

    # 3. Turn & left-turn penalties (seconds of equivalent routing cost; does not alter ETA)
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

    # 4. Discourage frequent road-class switching (keep continuity on same corridor)
    switch_pen = round(10.0 * t, 1)
    if switch_pen >= 1.0:
        turn_penalty.append(
            {
                "if": "prev_road_class != road_class",
                "add": str(switch_pen),
            }
        )

    # 5. Roundabout avoidance via priority (turn_penalty only supports change_angle + enums)
    if r > 0.01:
        rb_prio = round(max(0.08, 1.0 - 0.85 * r), 3)
        priority.append({"if": "roundabout", "multiply_by": str(rb_prio)})

    # 6. Optional corridor attraction for symmetric round-trips
    # Penalizes leaving the GeoJSON corridor around the partner leg (keeps priority in (0, 1])
    model: dict[str, Any] = {
        "distance_influence": 70,
        "priority": priority,
        "turn_penalty": turn_penalty,
    }

    if corridor_areas and corridor_attraction > 0.01:
        outside_prio = round(max(0.16, 1.0 - 0.80 * corridor_attraction), 3)
        priority.append({"if": "!in_corridor", "multiply_by": str(outside_prio)})
        model["areas"] = corridor_areas

    return model
