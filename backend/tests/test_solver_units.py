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


from cache import TTLCache
from geocoder import format_nominatim_row, format_photon_feature
from models import LatLon, RoundTripRequest
from solver import _build_route_cache_key
from traffic import (
    _build_summary,
    _classify_congestion,
    _parse_duration_s,
    sample_via_points,
)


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


def test_ttl_cache_and_quantization():
    cache: TTLCache[str] = TTLCache(max_size=2, ttl_s=60.0)
    assert cache.get("missing") is None
    cache.set("a", "1")
    cache.set("b", "2")
    assert cache.get("a") == "1"  # promotes 'a' to MRU
    cache.set("c", "3")  # evicts 'b'
    assert cache.get("b") is None
    assert cache.get("a") == "1"
    assert cache.get("c") == "3"
    stats = cache.stats()
    assert stats["size"] == 2
    assert stats["hits"] == 3

    # Tiny ~2m GPS jitter produces identical cache key
    r1 = RoundTripRequest(origin=LatLon(lat=45.07031, lon=7.68691), destination=LatLon(lat=44.70091, lon=8.03571))
    r2 = RoundTripRequest(origin=LatLon(lat=45.07034, lon=7.68694), destination=LatLon(lat=44.70093, lon=8.03572))
    assert _build_route_cache_key(r1) == _build_route_cache_key(r2)


def test_traffic_helpers_and_long_corridor():
    assert _parse_duration_s("3486s") == 3486.0
    assert _parse_duration_s("0s") == 0.0
    assert _parse_duration_s(None) == 0.0

    assert _classify_congestion(3600.0, 3500.0) == "light"
    assert _classify_congestion(4000.0, 3500.0) == "moderate"
    assert _classify_congestion(4600.0, 3500.0) == "heavy"

    # Synthetic ~150 km gently curving intercity corridor across Piemonte
    import math
    long_coords = [
        [7.5 + i * 0.005, 44.4 + i * 0.005 + 0.015 * math.sin(i / 12.0)]
        for i in range(240)
    ]
    via = sample_via_points(long_coords, max_points=4)
    assert len(via) == 4

    fc = build_corridor_feature_collection(long_coords, radius_m=80.0)
    assert fc is not None
    verts = fc["features"][0]["geometry"]["coordinates"][0]
    assert len(verts) < 250, f"Expected compact long-route corridor polygon, got {len(verts)} verts"

    diff_pos, msg_pos = _build_summary(3600.0, 3000.0, False)
    assert diff_pos == 600.0 and "+10 min" in msg_pos
    diff_neg, msg_neg = _build_summary(2700.0, 3000.0, False)
    assert diff_neg == -300.0 and "5 min faster" in msg_neg and "highway" not in msg_neg
    diff_eq, msg_eq = _build_summary(3000.0, 3000.0, True)
    assert diff_eq == 0.0 and "matches" in msg_eq

    # Verify calibrated fallback scales GraphHopper's optimistic urban time by Google/GH ratio (never raw 5m!)
    from traffic import _build_calibrated_leg
    fake_leg = parse_and_score_leg(
        {
            "distance": 3800.0,
            "time": 300_000,  # 5 min GH urban estimate
            "points": {"type": "LineString", "coordinates": [[7.65, 45.06], [7.67, 45.08]]},
            "instructions": [],
            "details": {"road_class": [[0, 1, "primary"]], "curvature": [[0, 1, 0.95]], "street_name": [[0, 1, "Corso"]]},
        },
        RoutePreferences(),
    )
    # Diverged Google probe (>22% distance mismatch) with 2.4x urban calibration ratio -> ~12 min, NOT 5 min!
    cal = _build_calibrated_leg((900.0, 900.0, 6200.0), fake_leg, calib_ratio=2.4, baseline_traffic_factor=1.0)
    assert cal.matched_corridor is False
    assert 700.0 <= cal.duration_s <= 740.0, f"Expected ~720s calibrated urban ETA, got {cal.duration_s}"

    # Verify rolling 7-day weekly cap tracker & fallback notice strings
    from traffic import _WeeklyBudgetTracker, _fallback_notice_for
    wb = _WeeklyBudgetTracker(cap=10)
    assert wb.can_spend(6) is True
    wb.record_calls(6)
    assert wb.used_7d() == 6
    assert wb.can_spend(6) is False
    assert wb.can_spend(4) is True
    assert wb.snapshot() == {"used_7d": 6, "limit_7d": 10, "remaining_7d": 4}
    assert "offline" in _fallback_notice_for("offline").lower()
    assert "weekly" in _fallback_notice_for("quota_exceeded").lower()


def test_auth_sessions_and_whitelist():
    import os
    from auth import (
        WhitelistStore,
        parse_contacts_csv,
        sign_session_token,
        verify_session_token,
    )

    os.environ["AUTH_OWNER_EMAIL"] = "owner@example.com"
    os.environ["AUTH_SESSION_SECRET"] = "unit-test-secret-key-12345"

    tok = sign_session_token("owner@example.com", "Owner Name", "https://pic.test/a.jpg", ttl_s=300)
    u = verify_session_token(tok)
    assert u is not None and u.email == "owner@example.com" and u.is_owner is True

    # Tampered token rejected
    assert verify_session_token(tok + "x") is None
    # Expired token rejected
    expired_tok = sign_session_token("owner@example.com", ttl_s=-10)
    assert verify_session_token(expired_tok) is None

    # Whitelist rules: owner always allowed; synced contacts allowed; removing synced blocks across resync
    wl = WhitelistStore()
    assert wl.is_allowed("owner@example.com") is True
    assert wl.is_allowed("stranger@example.com") is False

    wl.replace_synced_contacts({"friend@example.com": "Best Friend", "ex@example.com": "Old Contact"})
    assert wl.is_allowed("friend@example.com") is True
    assert wl.is_allowed("ex@example.com") is True

    wl.remove_email("ex@example.com")
    assert wl.is_allowed("ex@example.com") is False
    # Re-syncing contacts keeps blocked email excluded
    wl.replace_synced_contacts({"friend@example.com": "Best Friend", "ex@example.com": "Old Contact"})
    assert wl.is_allowed("ex@example.com") is False

    # Manually re-adding unblocks it
    wl.add_manual_email("ex@example.com")
    assert wl.is_allowed("ex@example.com") is True

    # Google Contacts CSV parsing
    csv_sample = "Name,E-mail 1 - Value,E-mail 2 - Value\nMario Rossi,mario@example.it,mario.work@example.it\nGiulia,,giulia@test.org\n"
    parsed = parse_contacts_csv(csv_sample)
    assert "mario@example.it" in parsed and "mario.work@example.it" in parsed and "giulia@test.org" in parsed


if __name__ == "__main__":
    test_corridor_and_symmetry()
    test_custom_model_structure()
    test_leg_and_pair_scoring()
    test_geocoder_formatting()
    test_ttl_cache_and_quantization()
    test_traffic_helpers_and_long_corridor()
    test_auth_sessions_and_whitelist()
    print("All backend unit tests passed!")
