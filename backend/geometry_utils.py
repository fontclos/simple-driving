from __future__ import annotations

from typing import Any
import numpy as np
from pyproj import Transformer
import shapely
from shapely.geometry import LineString, MultiLineString, Polygon, mapping

# EPSG:32632 (WGS 84 / UTM zone 32N) covers Northern Italy (Piemonte through Veneto/Emilia) in meters.
_TO_METERS_T = Transformer.from_crs("EPSG:4326", "EPSG:32632", always_xy=True)
_TO_WGS84_T = Transformer.from_crs("EPSG:32632", "EPSG:4326", always_xy=True)


def _apply_transformer(transformer: Transformer, xy: np.ndarray) -> np.ndarray:
    if xy.size == 0:
        return xy
    x, y = transformer.transform(xy[:, 0], xy[:, 1])
    return np.column_stack((x, y))


def _to_m(geom: Any) -> Any:
    return shapely.transform(geom, lambda xy: _apply_transformer(_TO_METERS_T, xy))


def _to_ll(geom: Any) -> Any:
    return shapely.transform(geom, lambda xy: _apply_transformer(_TO_WGS84_T, xy))


def _extract_lines_geojson(geom_m: Any) -> dict[str, Any]:
    """Convert a Shapely line/collection geometry in meters to a WGS84 MultiLineString GeoJSON."""
    lines: list[LineString] = []
    if geom_m.is_empty:
        return {"type": "MultiLineString", "coordinates": []}

    def _collect(g: Any) -> None:
        if g.is_empty:
            return
        gtype = g.geom_type
        if gtype == "LineString" and g.length > 1.0:
            lines.append(g)
        elif gtype in ("MultiLineString", "GeometryCollection"):
            for sub in g.geoms:
                _collect(sub)

    _collect(geom_m)
    if not lines:
        return {"type": "MultiLineString", "coordinates": []}

    ll = _to_ll(MultiLineString(lines))
    geo = mapping(ll)
    # Normalize coordinates to plain lists for clean JSON serialization
    if geo["type"] == "LineString":
        return {"type": "MultiLineString", "coordinates": [list(geo["coordinates"])]}
    return {
        "type": "MultiLineString",
        "coordinates": [[list(pt) for pt in line] for line in geo["coordinates"]],
    }


def build_corridor_feature_collection(
    coords_lonlat: list[list[float]],
    radius_m: float = 80.0,
) -> dict[str, Any] | None:
    """
    Buffer a route polyline by `radius_m` meters and return a GraphHopper-compatible
    GeoJSON FeatureCollection with id='corridor' (single Polygon geometry).
    """
    if len(coords_lonlat) < 2:
        return None

    line_m = _to_m(LineString([(c[0], c[1]) for c in coords_lonlat]))
    if line_m.length < 10.0:
        return None

    # Simplify source line before buffering so the corridor polygon has a compact
    # vertex count (fast point-in-polygon checks inside GraphHopper even on 150+ km routes).
    len_km = line_m.length / 1000.0
    long_scale = 1.0 if len_km <= 35.0 else min(2.6, 1.0 + (len_km - 35.0) / 55.0)
    eff_radius = radius_m if len_km <= 60.0 else min(145.0, max(radius_m, radius_m * (1.0 + (len_km - 60.0) / 140.0)))
    quad_segs = 4 if len_km <= 45.0 else 2

    pre_tol = max(10.0, eff_radius * 0.25 * long_scale)
    simplified_line = line_m.simplify(pre_tol, preserve_topology=True)
    buf = simplified_line.buffer(eff_radius, cap_style="round", join_style="round", quad_segs=quad_segs)

    # Simplify polygon while keeping corridor shape faithful
    poly_tol = max(8.0, eff_radius * 0.22 * long_scale)
    buf = buf.simplify(poly_tol, preserve_topology=True)

    # Ensure single Polygon (GraphHopper custom_model areas require Polygon)
    if buf.geom_type == "MultiPolygon":
        buf = max(buf.geoms, key=lambda p: p.area)
    if not isinstance(buf, Polygon) or buf.is_empty:
        return None

    # Drop interior holes (tiny loops) so the corridor polygon is clean and solid
    solid_poly = Polygon(buf.exterior)
    poly_ll = _to_ll(solid_poly)

    # Round coordinates to 5 decimal places (~1.1 m precision) to keep HTTP payloads compact
    exterior_coords = [[round(x, 5), round(y, 5)] for x, y in poly_ll.exterior.coords]
    if exterior_coords[0] != exterior_coords[-1]:
        exterior_coords.append(exterior_coords[0])

    return {
        "type": "FeatureCollection",
        "features": [
            {
                "type": "Feature",
                "id": "corridor",
                "properties": {},
                "geometry": {
                    "type": "Polygon",
                    "coordinates": [exterior_coords],
                },
            }
        ],
    }


def compute_spatial_symmetry(
    outbound_coords: list[list[float]],
    return_coords: list[list[float]],
    radius_m: float = 80.0,
) -> dict[str, Any]:
    """
    Compare outbound and return polylines in metric projection.
    Returns overlap percentages and separated GeoJSON geometries for
    shared corridor, outbound-only detours, and return-only detours.
    """
    if len(outbound_coords) < 2 or len(return_coords) < 2:
        empty = {"type": "MultiLineString", "coordinates": []}
        return {
            "outbound_in_return_pct": 0.0,
            "return_in_outbound_pct": 0.0,
            "spatial_overlap_pct": 0.0,
            "shared_geometry": empty,
            "outbound_only_geometry": empty,
            "return_only_geometry": empty,
        }

    out_m = _to_m(LineString([(c[0], c[1]) for c in outbound_coords]))
    ret_m = _to_m(LineString([(c[0], c[1]) for c in return_coords]))

    out_len = max(out_m.length, 1.0)
    ret_len = max(ret_m.length, 1.0)

    # Light pre-simplification on very dense long polylines speeds up Shapely buffering ~3x with <0.1% delta
    buf_quad = 3 if max(out_len, ret_len) > 40_000 else 4
    out_for_buf = out_m.simplify(4.0, preserve_topology=True) if len(outbound_coords) > 600 else out_m
    ret_for_buf = ret_m.simplify(4.0, preserve_topology=True) if len(return_coords) > 600 else ret_m

    out_buf = out_for_buf.buffer(radius_m, cap_style="round", join_style="round", quad_segs=buf_quad)
    ret_buf = ret_for_buf.buffer(radius_m, cap_style="round", join_style="round", quad_segs=buf_quad)

    shared_out = out_m.intersection(ret_buf)
    out_only = out_m.difference(ret_buf)
    shared_ret = ret_m.intersection(out_buf)
    ret_only = ret_m.difference(out_buf)

    out_pct = min(100.0, 100.0 * shared_out.length / out_len)
    ret_pct = min(100.0, 100.0 * shared_ret.length / ret_len)
    overall_pct = min(100.0, 100.0 * (shared_out.length + shared_ret.length) / (out_len + ret_len))

    return {
        "outbound_in_return_pct": round(out_pct, 1),
        "return_in_outbound_pct": round(ret_pct, 1),
        "spatial_overlap_pct": round(overall_pct, 1),
        "shared_geometry": _extract_lines_geojson(shared_out),
        "outbound_only_geometry": _extract_lines_geojson(out_only),
        "return_only_geometry": _extract_lines_geojson(ret_only),
    }


def routes_nearly_identical(
    coords_a: list[list[float]],
    coords_b: list[list[float]],
    radius_m: float = 60.0,
    threshold_pct: float = 94.0,
) -> bool:
    """Quick check to deduplicate near-identical candidate routes."""
    if len(coords_a) < 2 or len(coords_b) < 2:
        return False
    res = compute_spatial_symmetry(coords_a, coords_b, radius_m=radius_m)
    return res["spatial_overlap_pct"] >= threshold_pct
