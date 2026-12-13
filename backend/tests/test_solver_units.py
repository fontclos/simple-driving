import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from custom_models import build_simplicity_custom_model
from geometry_utils import build_corridor_feature_collection, compute_spatial_symmetry
from models import RoutePreferences
from scorer import parse_and_score_leg, score_round_trip_pair


def test_corridor_and_symmetry():
    # Simple ~5 km north-south road near Torino
    out_coords = [[7.6800, 45.0500], [7.6800, 45.0750], [7.6800, 45.1000]]
    # Nearly identical return shifted ~20m east (like a divided carriageway)
    ret_same = [[7.68025, 45.1000], [7.68025, 45.0750], [7.68025, 45.0500]]
    # Divergent return shifted ~1 km east in the middle
    ret_div = [[7.6800, 45.1000], [7.6950, 45.0750], [7.6800, 45.0500]]

    fc = build_corridor_feature_collection(out_coords, radius_m=80.0)
    assert fc is not None
    assert fc["type"] == "FeatureCollection"
    assert fc["features"][0]["id"] == "corridor"
    assert fc["features"][0]["geometry"]["type"] == "Polygon"

    sym_same = compute_spatial_symmetry(out_coords, ret_same, radius_m=80.0)
    assert sym_same["spatial_overlap_pct"] > 99.0

    sym_div = compute_spatial_symmetry(out_coords, ret_div, radius_m=80.0)
    assert sym_div["spatial_overlap_pct"] < 35.0
    assert len(sym_div["outbound_only_geometry"]["coordinates"]) >= 1
    assert len(sym_div["return_only_geometry"]["coordinates"]) >= 1


def test_custom_model_structure():
    prefs = RoutePreferences()
    fc = build_corridor_feature_collection(
        [[7.68, 45.05], [7.68, 45.08]], radius_m=80.0
    )
    cm = build_simplicity_custom_model(prefs, corridor_areas=fc, corridor_attraction=0.85)
    assert "priority" in cm and len(cm["priority"]) > 0
    assert "turn_penalty" in cm and len(cm["turn_penalty"]) > 0
    assert "areas" in cm
    assert any(rule.get("if") == "!in_corridor" for rule in cm["priority"])


def test_leg_and_pair_scoring():
    prefs = RoutePreferences()
    gh_path = {
        "distance": 12000.0,
        "time": 900_000,
        "points": {
            "type": "LineString",
            "coordinates": [[7.68, 45.05], [7.72, 45.08], [7.76, 45.11]],
        },
        "instructions": [
            {"text": "Continue on SS10", "sign": 0, "distance": 10000, "time": 750000, "street_name": "SS10", "interval": [0, 1]},
            {"text": "Turn right onto Corso Torino", "sign": 2, "distance": 2000, "time": 150000, "street_name": "Corso Torino", "interval": [1, 2]},
        ],
        "details": {
            "road_class": [[0, 2, "primary"]],
            "curvature": [[0, 2, 0.98]],
            "street_name": [[0, 1, "SS10"], [1, 2, "Corso Torino"]],
        },
    }
    leg_out = parse_and_score_leg(gh_path, prefs)
    assert leg_out.metrics.total_turns == 1
    assert leg_out.metrics.left_turns == 0
    assert leg_out.metrics.main_road_pct == 100.0
    assert leg_out.metrics.simplicity_score > 80.0

    # Reverse coordinates for symmetric return
    gh_ret = dict(gh_path)
    gh_ret["points"] = {
        "type": "LineString",
        "coordinates": list(reversed(gh_path["points"]["coordinates"])),
    }
    leg_ret = parse_and_score_leg(gh_ret, prefs)
    pair = score_round_trip_pair("p1", "Test", leg_out, leg_ret, 1800.0, prefs)
    assert pair.symmetry.spatial_overlap_pct == 100.0
    assert pair.symmetry.symmetry_score == 100.0
    assert pair.combined_score > 80.0


from geocoder import format_nominatim_row, format_photon_feature


def test_geocoder_formatting():
    photon_feat = {
        "geometry": {"type": "Point", "coordinates": [7.6869, 45.0703]},
        "properties": {
            "street": "Via Po",
            "housenumber": "14",
            "city": "Torino",
            "state": "Piemonte",
            "countrycode": "IT",
        },
    }
    p = format_photon_feature(photon_feat)
    assert p is not None
    assert p["title"] == "Via Po 14"
    assert p["subtitle"] == "Torino, Piemonte"
    assert p["short_label"] == "Via Po 14, Torino"

    nom_row = {
        "lat": "44.7009",
        "lon": "8.0357",
        "name": "Piazza Michele Ferrero",
        "address": {"road": "Piazza Michele Ferrero", "town": "Alba", "state": "Piemonte"},
    }
    n = format_nominatim_row(nom_row)
    assert n is not None
    assert n["title"] == "Piazza Michele Ferrero"
    assert n["short_label"] == "Piazza Michele Ferrero, Alba"


if __name__ == "__main__":
    test_corridor_and_symmetry()
    test_custom_model_structure()
    test_leg_and_pair_scoring()
    test_geocoder_formatting()
    print("All backend unit tests passed!")
