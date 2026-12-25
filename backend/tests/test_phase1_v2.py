from __future__ import annotations

import asyncio
import json
import os
import sys
import tempfile
from datetime import datetime
from pathlib import Path

# Force local in-memory Firestore mode for deterministic unit tests
os.environ["FIRESTORE_FORCE_MEMORY"] = "1"
os.environ["AUTH_OWNER_EMAIL"] = "admin@example.com"
os.environ["GOOGLE_OAUTH_CLIENT_ID"] = "test-client-id.apps.googleusercontent.com"

BACKEND_DIR = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BACKEND_DIR))

from fastapi.testclient import TestClient

from auth import hash_password, verify_password
from cameras import find_cameras_along_route
from custom_models import build_simplicity_custom_model
from main import app
from models import LatLon, RerouteRequest, RoutePreferences, RoundTripRequest
from ztl import ROME_TZ, evaluate_active_ztls, is_italian_holiday, load_ztl_zones


def test_ztl_time_and_holidays() -> None:
    from shapely.geometry import Point

    zones = load_ztl_zones()
    assert len(zones) >= 50, f"Expected >= 50 verified Northern Italy ZTL zones, got {len(zones)}"
    by_id = {z.id: z for z in zones}
    torino_c = by_id["torino_ztl_centrale"]
    torino_r = by_id["torino_ztl_romana"]

    # Tuesday 08:30 -> Torino ZTL Centrale active
    assert torino_c.is_active_at(datetime(2026, 3, 10, 8, 30, tzinfo=ROME_TZ)) is True
    # Tuesday 15:00 -> inactive
    assert torino_c.is_active_at(datetime(2026, 3, 10, 15, 0, tzinfo=ROME_TZ)) is False
    # Saturday 09:00 -> inactive
    assert torino_c.is_active_at(datetime(2026, 3, 14, 9, 0, tzinfo=ROME_TZ)) is False
    # Dec 25 (Christmas, Friday 2026) 09:00 -> suspended!
    assert is_italian_holiday(datetime(2026, 12, 25, tzinfo=ROME_TZ).date()) is True
    assert torino_c.is_active_at(datetime(2026, 12, 25, 9, 0, tzinfo=ROME_TZ)) is False
    # June 24 (San Giovanni, Torino patron saint, Wednesday 2026) 09:00 -> suspended!
    assert torino_c.is_active_at(datetime(2026, 6, 24, 9, 0, tzinfo=ROME_TZ)) is False
    # Easter Monday 2026 (April 6) -> suspended!
    assert is_italian_holiday(datetime(2026, 4, 6, tzinfo=ROME_TZ).date()) is True
    assert torino_c.is_active_at(datetime(2026, 4, 6, 9, 0, tzinfo=ROME_TZ)) is False

    # Legal perimeter avenues stay OUTSIDE Torino ZTL Centrale, Piazza Castello stays INSIDE
    assert torino_c.polygon.contains(Point(7.6859, 45.0709)) is True
    assert torino_c.polygon.contains(Point(7.6788, 45.0628)) is False  # Corso Vittorio Emanuele II
    assert torino_c.polygon.contains(Point(7.6708, 45.0725)) is False  # Corso Vinzaglio
    assert torino_c.polygon.contains(Point(7.6939, 45.0704)) is False  # Corso San Maurizio

    # Overnight window: Torino ZTL Romana (21:00 - 07:30)
    assert torino_r.is_active_at(datetime(2026, 3, 10, 22, 30, tzinfo=ROME_TZ)) is True
    assert torino_r.is_active_at(datetime(2026, 3, 11, 2, 0, tzinfo=ROME_TZ)) is True
    assert torino_r.is_active_at(datetime(2026, 3, 11, 12, 0, tzinfo=ROME_TZ)) is False

    # Torino Strada Riservata Via Pietro Micca (07:00-20:00 daily incl. weekends)
    micca = by_id["torino_tpl_via_micca"]
    assert micca.is_active_at(datetime(2026, 6, 13, 14, 0, tzinfo=ROME_TZ)) is True
    assert micca.is_active_at(datetime(2026, 6, 13, 22, 0, tzinfo=ROME_TZ)) is False
    assert micca.polygon.contains(Point(7.678126, 45.070312)) is True  # Gate 007 - Micca

    # Verona ZTL Centrale: 24/7 since Oct 28, 2024 ordinance 1486/2024 (incl. holidays)
    assert by_id["verona_ztl_centro"].is_active_at(datetime(2026, 7, 5, 15, 0, tzinfo=ROME_TZ)) is True
    assert by_id["verona_ztl_centro"].is_active_at(datetime(2026, 12, 25, 3, 0, tzinfo=ROME_TZ)) is True

    # Bergamo Città Alta e Colli (June 21, 2026 ordinance: Sun/holidays 10:00-24:00 + summer DST Thu-Sat 21:00-01:00)
    bg_colli = by_id["bergamo_ztl_citta_alta_colli"]
    assert bg_colli.is_active_at(datetime(2026, 12, 25, 15, 0, tzinfo=ROME_TZ)) is True   # Christmas holiday!
    assert bg_colli.is_active_at(datetime(2026, 6, 28, 13, 0, tzinfo=ROME_TZ)) is True   # Sunday continuous 10-24
    assert bg_colli.is_active_at(datetime(2026, 7, 16, 22, 0, tzinfo=ROME_TZ)) is True   # Summer DST Thu 22:00
    assert bg_colli.is_active_at(datetime(2026, 1, 15, 22, 0, tzinfo=ROME_TZ)) is False  # Winter Thu 22:00
    assert bg_colli.is_active_at(datetime(2026, 7, 14, 15, 0, tzinfo=ROME_TZ)) is False  # Regular Tue 15:00

    # Padova Zona A (Mon-Sat 08:00-23:30, Sun/Holidays 14:00-23:30) & Zona B (24/7)
    pd_a = by_id["padova_ztl_zona_a"]
    assert pd_a.is_active_at(datetime(2026, 6, 9, 10, 0, tzinfo=ROME_TZ)) is True
    assert pd_a.is_active_at(datetime(2026, 12, 25, 10, 0, tzinfo=ROME_TZ)) is False  # Holiday morning open
    assert pd_a.is_active_at(datetime(2026, 12, 25, 16, 0, tzinfo=ROME_TZ)) is True   # Holiday afternoon closed
    assert by_id["padova_ztl_zona_b"].is_active_at(datetime(2026, 12, 25, 10, 0, tzinfo=ROME_TZ)) is True

    # Bologna Piazza Maggiore is INSIDE (interior holes filled) while Viali remain OUTSIDE
    bo = by_id["bologna_ztl_centro"]
    assert bo.polygon.contains(Point(11.3430, 44.4937)) is True
    assert bo.polygon.contains(Point(11.3315, 44.4998)) is False

    # Alba Night ZTL (20:30-05:00) & Cuneo Night ZTL (20:30-07:00)
    assert by_id["alba_ztl_notturna"].is_active_at(datetime(2026, 6, 9, 22, 0, tzinfo=ROME_TZ)) is True
    assert by_id["alba_ztl_notturna"].is_active_at(datetime(2026, 6, 9, 5, 30, tzinfo=ROME_TZ)) is False
    assert by_id["cuneo_ztl_notturna"].is_active_at(datetime(2026, 6, 9, 22, 0, tzinfo=ROME_TZ)) is True
    assert by_id["cuneo_ztl_notturna"].is_active_at(datetime(2026, 6, 9, 14, 0, tzinfo=ROME_TZ)) is False

    # Destination INSIDE Torino ZTL Centrale at Tue 08:30 -> critical warning, NOT hard-blocked
    outside = LatLon(lat=45.0300, lon=7.6500)
    inside_ztl = LatLon(lat=45.0703, lon=7.6869)  # Piazza Castello
    blocks, names, warns = evaluate_active_ztls(
        outside,
        inside_ztl,
        leg_name="outbound",
        travel_time_rome=datetime(2026, 3, 10, 8, 30, tzinfo=ROME_TZ),
        locale="it",
    )
    assert any(w.zone_id == "torino_ztl_centrale" and w.severity == "critical" for w in warns)
    assert all(f["id"] != "ztl_torino_ztl_centrale" for f in blocks)

    # Transit PAST Torino ZTL Centrale (both A & B outside) at Tue 08:30 -> hard-blocked, distant Alba NOT included
    other_outside = LatLon(lat=45.1050, lon=7.7100)
    blocks2, names2, warns2 = evaluate_active_ztls(
        outside,
        other_outside,
        leg_name="outbound",
        travel_time_rome=datetime(2026, 3, 10, 8, 30, tzinfo=ROME_TZ),
        locale="en",
    )
    assert any(f["id"] == "ztl_torino_ztl_centrale" for f in blocks2)
    assert "Torino ZTL Centrale" in names2
    assert not any("Alba" in n for n in names2)
    assert not warns2


def test_custom_model_stressors_and_ztl() -> None:
    prefs = RoutePreferences()
    ztl_feat = [
        {
            "type": "Feature",
            "id": "ztl_torino_ztl_centrale",
            "properties": {},
            "geometry": {"type": "Polygon", "coordinates": [[[7.67, 45.06], [7.69, 45.06], [7.69, 45.07], [7.67, 45.07], [7.67, 45.06]]]},
        }
    ]
    cm = build_simplicity_custom_model(prefs, ztl_block_features=ztl_feat)
    prio_rules = cm["priority"]
    conds = [r["if"] for r in prio_rules]

    # Narrow/hairpins & soft unpaved/ferries present
    assert any("curvature < 0.74" in c for c in conds)
    assert any("max_width < 2.6" in c for c in conds)
    assert any("surface == GRAVEL" in c for c in conds)
    assert any("road_environment == FERRY" in c for c in conds)
    # Soft unpaved/ferry penalty must remain > 0 (avoid if possible only)
    for r in prio_rules:
        if "surface == GRAVEL" in r["if"] or "road_environment == FERRY" in r["if"]:
            assert float(r["multiply_by"]) > 0.0
    # Tolls (pedaggi) are NOT penalized
    assert not any("toll" in c for c in conds)
    # Active ZTL is hard-blocked
    assert any(r["if"] == "in_ztl_torino_ztl_centrale" and r["multiply_by"] == "0" for r in prio_rules)
    assert len(cm["areas"]["features"]) == 1


def test_camera_spatial_matching() -> None:
    with tempfile.TemporaryDirectory() as td:
        cam_path = Path(td) / "speed_cameras.json"
        cam_path.write_text(
            json.dumps(
                {
                    "count": 3,
                    "cameras": [
                        [45.0705, 7.6900, 50, "Corso Regina"],
                        [45.0705, 7.7050, 70, "Tangenziale"],
                        [45.1200, 7.9000, 90, "Far Away"],
                    ],
                }
            ),
            encoding="utf-8",
        )
        route = [[7.6850, 45.0705], [7.6950, 45.0705], [7.7100, 45.0705]]
        hits = find_cameras_along_route(route, max_distance_m=45.0, path=cam_path)
        assert len(hits) == 2
        assert hits[0].maxspeed_kmh == 50
        assert hits[1].maxspeed_kmh == 70
        assert hits[0].distance_along_m < hits[1].distance_along_m


def test_password_hashing() -> None:
    h = hash_password("Semplice2026!")
    assert verify_password("Semplice2026!", h) is True
    assert verify_password("WrongPass!", h) is False


def test_invite_dual_auth_kpis_and_admin_api() -> None:
    from auth import sign_session_token

    client = TestClient(app)

    # Unauthenticated calls rejected with 401
    assert client.get("/api/presets").status_code == 401
    assert client.get("/api/admin/kpis").status_code == 401

    # Admin token
    admin_tok = sign_session_token("admin@example.com", "Admin")
    admin_hdr = {"Authorization": f"Bearer {admin_tok}"}

    # 1. Admin invites a friend
    r_inv = client.post(
        "/api/admin/invites",
        headers=admin_hdr,
        json={"email": "friend@example.com", "lang": "it"},
    )
    assert r_inv.status_code == 200, r_inv.text
    inv_data = r_inv.json()
    invite_url = inv_data["invite_url"]
    raw_token = invite_url.split("token=", 1)[1]

    # 2. Check invite token
    r_chk = client.get(f"/api/auth/invite/{raw_token}")
    assert r_chk.status_code == 200
    assert r_chk.json()["email"] == "friend@example.com"

    # 3. Friend registers with password
    r_reg = client.post(
        "/api/auth/register/password",
        json={"token": raw_token, "name": "Marco", "password": "MyCalmPassword1!"},
    )
    assert r_reg.status_code == 200, r_reg.text
    assert r_reg.json()["email"] == "friend@example.com"

    # Reusing the same invite link fails with 410
    assert client.get(f"/api/auth/invite/{raw_token}").status_code == 410

    # 4. Mobile login + refresh token rotation
    r_mob = client.post(
        "/api/auth/mobile/login",
        json={"email": "friend@example.com", "password": "MyCalmPassword1!"},
    )
    assert r_mob.status_code == 200, r_mob.text
    mob = r_mob.json()
    user_hdr = {"Authorization": f"Bearer {mob['access_token']}", "X-App-Version": "1.0.0"}

    # Friend can access protected APIs, NOT admin APIs
    assert client.get("/api/presets", headers=user_hdr).status_code == 200
    assert client.get("/api/ztl/zones?locale=it", headers=user_hdr).status_code == 200
    assert client.get("/api/admin/kpis", headers=user_hdr).status_code == 403

    # Rotate refresh token; old token becomes invalid
    r_ref = client.post("/api/auth/mobile/refresh", json={"refresh_token": mob["refresh_token"]})
    assert r_ref.status_code == 200
    assert client.post("/api/auth/mobile/refresh", json={"refresh_token": mob["refresh_token"]}).status_code == 401

    # 5. Telemetry, Feedback, Releases & Admin KPIs
    assert client.post(
        "/api/telemetry/event",
        headers=user_hdr,
        json={"event_type": "choice_simplest", "app_version": "1.0.0"},
    ).status_code == 200

    r_fb = client.post(
        "/api/feedback",
        headers=user_hdr,
        json={"category": "ztl_error", "message": "Torino Via Po camera moved", "app_version": "1.0.0"},
    )
    assert r_fb.status_code == 200
    fb_id = r_fb.json()["id"]

    # Admin registers APK release & checks /api/app/latest
    r_rel = client.post(
        "/api/admin/releases",
        headers=admin_hdr,
        json={
            "version_code": 1,
            "version_name": "1.0.0",
            "gcs_object": "simple-driving-1.0.0.apk",
            "changelog_en": "Initial Northern Italy release",
            "changelog_it": "Prima versione Nord Italia",
        },
    )
    assert r_rel.status_code == 200
    r_lat = client.get("/api/app/latest", headers=user_hdr)
    assert r_lat.status_code == 200 and r_lat.json()["version_code"] == 1

    # Admin updates traffic pause & cap
    r_set = client.patch(
        "/api/admin/settings",
        headers=admin_hdr,
        json={"traffic_paused": True, "weekly_traffic_cap": 1500},
    )
    assert r_set.status_code == 200 and r_set.json()["traffic_paused"] is True

    # Admin KPIs reflect all 4 groups
    r_kpi = client.get("/api/admin/kpis?days=30", headers=admin_hdr)
    assert r_kpi.status_code == 200
    kpi = r_kpi.json()
    assert kpi["users_and_invites"]["active_users"] >= 1
    assert kpi["driving_quality"]["simplest_picked"] == 1
    assert kpi["feedback_summary"]["open_count"] == 1
    assert kpi["cost_and_ops"]["traffic_paused"] is True

    # Admin resolves feedback & disables friend -> friend gets 403
    assert client.patch(f"/api/admin/feedback/{fb_id}", headers=admin_hdr, json={"status": "resolved"}).status_code == 200
    assert client.patch("/api/admin/users/friend@example.com", headers=admin_hdr, json={"status": "disabled"}).status_code == 200
    assert client.get("/api/presets", headers=user_hdr).status_code == 403


def test_live_graphhopper_ztl_and_reroute() -> None:
    """Smoke-test real GraphHopper with new custom_model rules, locale='it', and /api/reroute if running."""
    import httpx
    from solver import solve_round_trip_core, solve_simple_reroute

    try:
        if httpx.get("http://127.0.0.1:8989/info", timeout=1.5).status_code != 200:
            return
    except Exception:
        return

    async def _run() -> None:
        req = RoundTripRequest(
            origin=LatLon(lat=45.0300, lon=7.6500),
            destination=LatLon(lat=44.7009, lon=8.0357),
            include_traffic=False,
            departure_time="2026-03-10T08:30:00+01:00",
            locale="it",
        )
        resp = await solve_round_trip_core(req, bypass_cache=True)
        assert resp.recommended.outbound.metrics.distance_m > 30_000
        assert len(resp.recommended.outbound.instructions) > 2
        assert "Torino ZTL Centrale" in resp.ztl_blocked_zones

        # Test off-route simple-corridor rerouting from slightly off the outbound path
        coords = resp.recommended.outbound.geometry["coordinates"]
        mid = coords[len(coords) // 3]
        off_pos = LatLon(lat=mid[1] + 0.008, lon=mid[0] - 0.008)
        rr = await solve_simple_reroute(
            RerouteRequest(
                current_position=off_pos,
                destination=req.destination,
                original_corridor_coords=coords,
                departure_time="2026-03-10T08:45:00+01:00",
                locale="it",
            )
        )
        assert rr.leg.metrics.distance_m > 10_000
        assert rr.rejoined_corridor_pct > 50.0, f"Expected >50% corridor rejoin, got {rr.rejoined_corridor_pct}%"

    asyncio.run(_run())


if __name__ == "__main__":
    test_ztl_time_and_holidays()
    test_custom_model_stressors_and_ztl()
    test_camera_spatial_matching()
    test_password_hashing()
    test_invite_dual_auth_kpis_and_admin_api()
    test_live_graphhopper_ztl_and_reroute()
    print("All Phase 1 v2 unit & integration tests passed!")
