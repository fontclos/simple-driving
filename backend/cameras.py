from __future__ import annotations

import json
import math
from pathlib import Path
from typing import Any

from models import SpeedCameraAlert

ROOT_DIR = Path(__file__).resolve().parent.parent
DEFAULT_CAMERAS_PATH = ROOT_DIR / "routing" / "data" / "speed_cameras.json"

# Spatial grid size in degrees (~5.5 km cells) for instant O(1) lookup along any route polyline
_CELL_DEG = 0.05

_CAMERA_GRID: dict[tuple[int, int], list[tuple[float, float, int | None, str]]] | None = None


def _haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def _point_to_segment_m(
    plat: float,
    plon: float,
    lat1: float,
    lon1: float,
    lat2: float,
    lon2: float,
) -> tuple[float, float]:
    """
    Approximate perpendicular distance (meters) from point (plat, plon) to segment (1 -> 2),
    plus normalized projection factor t in [0, 1]. Uses local equirectangular scaling.
    """
    cos_lat = math.cos(math.radians(plat))
    m_per_deg_lat = 111132.0
    m_per_deg_lon = 111320.0 * cos_lat

    ax = (lon1 - plon) * m_per_deg_lon
    ay = (lat1 - plat) * m_per_deg_lat
    bx = (lon2 - plon) * m_per_deg_lon
    by = (lat2 - plat) * m_per_deg_lat

    dx = bx - ax
    dy = by - ay
    seg_sq = dx * dx + dy * dy
    if seg_sq < 1e-9:
        return math.hypot(ax, ay), 0.0

    t = max(0.0, min(1.0, -(ax * dx + ay * dy) / seg_sq))
    px = ax + t * dx
    py = ay + t * dy
    return math.hypot(px, py), t


def _load_camera_grid(path: Path = DEFAULT_CAMERAS_PATH) -> dict[tuple[int, int], list[tuple[float, float, int | None, str]]]:
    global _CAMERA_GRID
    if _CAMERA_GRID is not None and path == DEFAULT_CAMERAS_PATH:
        return _CAMERA_GRID

    grid: dict[tuple[int, int], list[tuple[float, float, int | None, str]]] = {}
    if path.exists():
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            for row in raw.get("cameras", []):
                # Compact format: [lat, lon, maxspeed_kmh_or_null, optional_name]
                lat = float(row[0])
                lon = float(row[1])
                spd = int(row[2]) if len(row) > 2 and row[2] is not None else None
                name = str(row[3]) if len(row) > 3 and row[3] else ""
                key = (int(math.floor(lat / _CELL_DEG)), int(math.floor(lon / _CELL_DEG)))
                grid.setdefault(key, []).append((lat, lon, spd, name))
        except Exception as exc:
            print(f"[cameras] failed to load speed cameras file: {exc}", flush=True)

    if path == DEFAULT_CAMERAS_PATH:
        _CAMERA_GRID = grid
    return grid


def find_cameras_along_route(
    coords: list[list[float]],
    *,
    max_distance_m: float = 45.0,
    path: Path = DEFAULT_CAMERAS_PATH,
) -> list[SpeedCameraAlert]:
    """
    Match OSM speed cameras (autovelox) within `max_distance_m` of any route segment.
    Returns alerts ordered by exact distance along the leg.
    """
    if len(coords) < 2:
        return []
    grid = _load_camera_grid(path)
    if not grid:
        return []

    # Precompute cumulative distances, segment bounding boxes, and touched grid cells
    cum_m: list[float] = [0.0]
    candidate_cells: set[tuple[int, int]] = set()
    segments: list[tuple[float, float, float, float, float, float]] = []

    for i in range(len(coords) - 1):
        lon1, lat1 = coords[i][0], coords[i][1]
        lon2, lat2 = coords[i + 1][0], coords[i + 1][1]
        seg_len = _haversine_m(lat1, lon1, lat2, lon2)
        segments.append((lat1, lon1, lat2, lon2, cum_m[-1], seg_len))
        cum_m.append(cum_m[-1] + seg_len)

        cx0 = int(math.floor(min(lat1, lat2) / _CELL_DEG)) - 1
        cx1 = int(math.floor(max(lat1, lat2) / _CELL_DEG)) + 1
        cy0 = int(math.floor(min(lon1, lon2) / _CELL_DEG)) - 1
        cy1 = int(math.floor(max(lon1, lon2) / _CELL_DEG)) + 1
        for cx in range(cx0, cx1 + 1):
            for cy in range(cy0, cy1 + 1):
                if (cx, cy) in grid:
                    candidate_cells.add((cx, cy))

    if not candidate_cells:
        return []

    pad_deg = (max_distance_m / 111000.0) + 0.0005
    matched: list[SpeedCameraAlert] = []
    seen_cam: set[tuple[int, int]] = set()

    for cell in candidate_cells:
        for clat, clon, spd, name in grid.get(cell, []):
            cam_key = (round(clat * 10000), round(clon * 10000))
            if cam_key in seen_cam:
                continue
            best_d = max_distance_m + 1.0
            best_along = 0.0
            for lat1, lon1, lat2, lon2, start_m, seg_len in segments:
                if clat < min(lat1, lat2) - pad_deg or clat > max(lat1, lat2) + pad_deg:
                    continue
                if clon < min(lon1, lon2) - pad_deg * 1.6 or clon > max(lon1, lon2) + pad_deg * 1.6:
                    continue
                d, t = _point_to_segment_m(clat, clon, lat1, lon1, lat2, lon2)
                if d < best_d:
                    best_d = d
                    best_along = start_m + t * seg_len
            if best_d <= max_distance_m:
                seen_cam.add(cam_key)
                matched.append(
                    SpeedCameraAlert(
                        lat=round(clat, 6),
                        lon=round(clon, 6),
                        distance_along_m=round(best_along, 1),
                        maxspeed_kmh=spd,
                        name=name or None,
                    )
                )

    matched.sort(key=lambda c: c.distance_along_m)
    return matched
