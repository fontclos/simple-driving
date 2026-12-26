from __future__ import annotations

import hashlib
import os
import secrets
import threading
import time
from datetime import datetime, timedelta, timezone
from typing import Any

from db import DB, utc_now_iso

RUNTIME_SETTINGS_CACHE_S = 30.0
_settings_lock = threading.Lock()
_settings_cache: dict[str, Any] = {}
_settings_loaded_mono: float | None = None


def _today_key() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%d")


def _anon_uid_hash(email: str) -> str:
    """Short non-reversible hash for daily/weekly active user counting without storing PII in KPIs."""
    return hashlib.sha256(f"sd-dau:{email.lower()}".encode("utf-8")).hexdigest()[:12]


async def get_runtime_settings(*, force_refresh: bool = False) -> dict[str, Any]:
    """
    Fetch admin-controlled runtime overrides from Firestore `settings/runtime`:
      - traffic_paused: bool
      - weekly_traffic_cap: int
      - play_internal_url: str
    Cached in memory for 30s to keep route planning latency zero-overhead.
    """
    global _settings_cache, _settings_loaded_mono
    now = time.monotonic()
    with _settings_lock:
        if not force_refresh and _settings_loaded_mono is not None and (now - _settings_loaded_mono) < RUNTIME_SETTINGS_CACHE_S:
            return dict(_settings_cache)

    default_cap = int(os.environ.get("TRAFFIC_WEEKLY_CAP", "1690"))
    defaults: dict[str, Any] = {
        "traffic_paused": False,
        "weekly_traffic_cap": default_cap,
        "play_internal_url": os.environ.get("PLAY_INTERNAL_TEST_URL", "").strip(),
    }
    try:
        doc = await DB.get_doc("settings", "runtime")
        if doc:
            defaults["traffic_paused"] = bool(doc.get("traffic_paused", False))
            cap_val = doc.get("weekly_traffic_cap")
            if isinstance(cap_val, (int, float)) and cap_val >= 0:
                defaults["weekly_traffic_cap"] = int(cap_val)
            if doc.get("play_internal_url"):
                defaults["play_internal_url"] = str(doc["play_internal_url"])
    except Exception as exc:
        print(f"[telemetry] failed to load runtime settings: {exc}", flush=True)

    with _settings_lock:
        _settings_cache = dict(defaults)
        _settings_loaded_mono = time.monotonic()
    return defaults


async def update_runtime_settings(
    *,
    traffic_paused: bool | None = None,
    weekly_traffic_cap: int | None = None,
    play_internal_url: str | None = None,
) -> dict[str, Any]:
    global _settings_cache, _settings_loaded_mono
    cur = await get_runtime_settings(force_refresh=True)
    if traffic_paused is not None:
        cur["traffic_paused"] = bool(traffic_paused)
    if weekly_traffic_cap is not None:
        cur["weekly_traffic_cap"] = max(0, min(20000, int(weekly_traffic_cap)))
    if play_internal_url is not None:
        cur["play_internal_url"] = play_internal_url.strip()[:300]
    cur["updated_at"] = utc_now_iso()
    await DB.set_doc("settings", "runtime", cur, merge=True)
    with _settings_lock:
        _settings_cache = dict(cur)
        _settings_loaded_mono = time.monotonic()
    return cur


async def record_route_kpi(
    *,
    user_email: str | None,
    app_version: str | None,
    cached: bool,
    compute_time_ms: int,
    symmetry_score: float,
    ztl_blocked_count: int,
    ztl_warning_count: int,
    traffic_status: str,
    corridor_label: str | None = None,
    error: bool = False,
) -> None:
    """
    Record privacy-first aggregate KPI metrics for a round-trip planning call.
    Never stores raw GPS coordinates or exact home addresses.
    """
    day = _today_key()
    increments: dict[str, int | float] = {
        "routes_planned": 1,
        "compute_ms_sum": max(0, int(compute_time_ms)),
        "symmetry_sum": float(symmetry_score),
        "ztl_blocks": max(0, int(ztl_blocked_count)),
        "ztl_warnings": max(0, int(ztl_warning_count)),
    }
    if cached:
        increments["cache_hits"] = 1
    if traffic_status == "live":
        increments["traffic_live_trips"] = 1
    elif traffic_status in ("offline", "quota_exceeded", "paused"):
        increments["traffic_fallback_trips"] = 1
    if error:
        increments["errors"] = 1

    set_fields: dict[str, Any] = {"date": day, "updated_at": utc_now_iso()}
    if user_email:
        # Track daily active anonymous user buckets cleanly without PII
        increments[f"dau_{_anon_uid_hash(user_email)}"] = 1

    try:
        await DB.increment_fields("kpi_daily", day, increments, set_fields=set_fields)
        if user_email:
            email_key = user_email.strip().lower()
            user_set: dict[str, Any] = {"email": email_key, "last_seen_at": utc_now_iso()}
            if app_version:
                user_set["last_app_version"] = app_version.strip()[:32]
            await DB.increment_fields("users", email_key, {"route_count_total": 1}, set_fields=user_set)
    except Exception as exc:
        print(f"[telemetry] route KPI record skipped: {exc}", flush=True)


async def record_client_event(
    *,
    user_email: str | None,
    event_type: str,
    app_version: str | None = None,
    corridor_label: str | None = None,
) -> None:
    """
    Record anonymized client-side Simple Driving quality events from Android:
      - choice_simplest | choice_fastest | return_trip_started | off_route_reroute
    """
    allowed = {
        "choice_simplest": "simplest_picked",
        "choice_fastest": "fastest_picked",
        "return_trip_started": "return_trips_started",
        "off_route_reroute": "reroutes",
    }
    field = allowed.get(event_type)
    if not field:
        return
    day = _today_key()
    increments: dict[str, int | float] = {field: 1}
    if user_email:
        increments[f"dau_{_anon_uid_hash(user_email)}"] = 1
    try:
        await DB.increment_fields("kpi_daily", day, increments, set_fields={"date": day, "updated_at": utc_now_iso()})
        if user_email and app_version:
            email_key = user_email.strip().lower()
            await DB.set_doc(
                "users",
                email_key,
                {"email": email_key, "last_seen_at": utc_now_iso(), "last_app_version": app_version.strip()[:32]},
                merge=True,
            )
    except Exception as exc:
        print(f"[telemetry] client event skipped: {exc}", flush=True)


async def submit_feedback(
    *,
    user_email: str,
    category: str,
    message: str,
    app_version: str = "",
    corridor_label: str = "",
) -> dict[str, Any]:
    fid = f"fb_{int(time.time())}_{secrets.token_hex(4)}"
    cat = category if category in ("route_issue", "ztl_error", "crash", "other") else "other"
    doc = {
        "id": fid,
        "user_email": user_email,
        "category": cat,
        "message": message.strip()[:2000],
        "app_version": app_version.strip()[:32],
        "corridor_label": corridor_label.strip()[:120],
        "status": "open",
        "created_at": utc_now_iso(),
    }
    await DB.set_doc("feedback", fid, doc)
    return doc


async def list_feedback(*, status_filter: str | None = None) -> list[dict[str, Any]]:
    rows = await DB.list_docs("feedback", page_size=200)
    if status_filter in ("open", "resolved"):
        rows = [r for r in rows if r.get("status") == status_filter]
    rows.sort(key=lambda r: str(r.get("created_at", "")), reverse=True)
    return rows


async def resolve_feedback(feedback_id: str, status: str = "resolved") -> dict[str, Any] | None:
    existing = await DB.get_doc("feedback", feedback_id)
    if not existing:
        return None
    new_status = "resolved" if status == "resolved" else "open"
    return await DB.set_doc(
        "feedback",
        feedback_id,
        {"status": new_status, "updated_at": utc_now_iso()},
        merge=True,
    )


async def get_latest_release() -> dict[str, Any] | None:
    releases = await DB.list_docs("releases", page_size=50)
    if not releases:
        return None
    latest = [r for r in releases if r.get("is_latest")]
    if latest:
        return latest[0]
    releases.sort(key=lambda r: int(r.get("version_code", 0)), reverse=True)
    return releases[0]


async def record_apk_download(version_code: int) -> None:
    try:
        await DB.increment_fields("releases", str(version_code), {"download_count": 1})
        await DB.increment_fields("kpi_daily", _today_key(), {"apk_downloads": 1}, set_fields={"date": _today_key()})
    except Exception as exc:
        print(f"[telemetry] apk download count skipped: {exc}", flush=True)


async def build_admin_kpis(
    *,
    days: int = 30,
    traffic_budget_snapshot: dict[str, Any],
    route_cache_stats: dict[str, Any],
    traffic_cache_stats: dict[str, Any],
) -> dict[str, Any]:
    """Assemble all 4 Admin KPI groups from privacy-first Firestore collections."""
    days = max(1, min(90, int(days)))
    now_utc = datetime.now(timezone.utc)
    cutoff_days = {(now_utc - timedelta(days=i)).strftime("%Y-%m-%d") for i in range(days)}
    last_7_days = {(now_utc - timedelta(days=i)).strftime("%Y-%m-%d") for i in range(7)}
    today_key = now_utc.strftime("%Y-%m-%d")

    users = await DB.list_docs("users", page_size=500)
    invites = await DB.list_docs("invites", page_size=500)
    daily_docs = await DB.list_docs("kpi_daily", page_size=120)
    releases = await DB.list_docs("releases", page_size=50)
    feedback_rows = await DB.list_docs("feedback", page_size=200)
    runtime_settings = await get_runtime_settings()

    # 1. Users, Invites & Version Adoption
    active_users = [u for u in users if u.get("status", "active") == "active"]
    pending_invites = [i for i in invites if i.get("status") == "pending"]
    accepted_invites = [i for i in invites if i.get("status") == "accepted"]
    version_counts: dict[str, int] = {}
    for u in active_users:
        ver = str(u.get("last_app_version") or "web-only")
        version_counts[ver] = version_counts.get(ver, 0) + 1

    # 2 & 3. Daily KPI rollups (Cost/Ops + Simple Driving Quality)
    filtered_daily = [d for d in daily_docs if str(d.get("date") or d.get("_id", "")) in cutoff_days]
    filtered_daily.sort(key=lambda d: str(d.get("date") or d.get("_id", "")))

    routes_planned = 0
    cache_hits = 0
    compute_ms_sum = 0
    symmetry_sum = 0.0
    simplest_picked = 0
    fastest_picked = 0
    return_trips_started = 0
    ztl_blocks = 0
    ztl_warnings = 0
    reroutes = 0
    errors = 0
    apk_downloads = sum(int(r.get("download_count", 0)) for r in releases)

    dau_set: set[str] = set()
    wau_set: set[str] = set()
    mau_set: set[str] = set()
    daily_series: list[dict[str, Any]] = []

    for doc in filtered_daily:
        dkey = str(doc.get("date") or doc.get("_id", ""))
        r_cnt = int(doc.get("routes_planned", 0))
        routes_planned += r_cnt
        cache_hits += int(doc.get("cache_hits", 0))
        compute_ms_sum += int(doc.get("compute_ms_sum", 0))
        symmetry_sum += float(doc.get("symmetry_sum", 0.0))
        simplest_picked += int(doc.get("simplest_picked", 0))
        fastest_picked += int(doc.get("fastest_picked", 0))
        return_trips_started += int(doc.get("return_trips_started", 0))
        ztl_blocks += int(doc.get("ztl_blocks", 0))
        ztl_warnings += int(doc.get("ztl_warnings", 0))
        reroutes += int(doc.get("reroutes", 0))
        errors += int(doc.get("errors", 0))

        day_users = [k for k in doc.keys() if k.startswith("dau_")]
        for du in day_users:
            mau_set.add(du)
            if dkey in last_7_days:
                wau_set.add(du)
            if dkey == today_key:
                dau_set.add(du)

        daily_series.append(
            {
                "date": dkey,
                "routes_planned": r_cnt,
                "active_users": len(day_users),
                "ztl_blocks": int(doc.get("ztl_blocks", 0)),
                "reroutes": int(doc.get("reroutes", 0)),
                "errors": int(doc.get("errors", 0)),
            }
        )

    total_picks = simplest_picked + fastest_picked
    simplest_pick_pct = round(100.0 * simplest_picked / total_picks, 1) if total_picks > 0 else None
    avg_symmetry_pct = round(symmetry_sum / routes_planned, 1) if routes_planned > 0 else None
    avg_latency_ms = int(round(compute_ms_sum / routes_planned)) if routes_planned > 0 else 0
    cache_hit_pct = round(100.0 * cache_hits / routes_planned, 1) if routes_planned > 0 else 0.0
    error_rate_pct = round(100.0 * errors / routes_planned, 2) if routes_planned > 0 else 0.0

    # 4. Feedback queue summary
    open_feedback = [f for f in feedback_rows if f.get("status", "open") == "open"]

    return {
        "window_days": days,
        "generated_at_utc": utc_now_iso(),
        "storage_mode": "memory" if DB.is_memory_mode else "firestore",
        "users_and_invites": {
            "total_users": len(users),
            "active_users": len(active_users),
            "pending_invites": len(pending_invites),
            "accepted_invites": len(accepted_invites),
            "dau": len(dau_set),
            "wau": len(wau_set),
            "mau": len(mau_set),
            "apk_downloads": apk_downloads,
            "version_adoption": version_counts,
        },
        "cost_and_ops": {
            "routes_planned": routes_planned,
            "cache_hit_pct": cache_hit_pct,
            "avg_solver_latency_ms": avg_latency_ms,
            "error_rate_pct": error_rate_pct,
            "weekly_traffic_budget": traffic_budget_snapshot,
            "traffic_paused": bool(runtime_settings.get("traffic_paused", False)),
            "route_cache": route_cache_stats,
            "traffic_cache": traffic_cache_stats,
        },
        "driving_quality": {
            "simplest_picked": simplest_picked,
            "fastest_picked": fastest_picked,
            "simplest_pick_pct": simplest_pick_pct,
            "avg_symmetry_pct": avg_symmetry_pct,
            "return_trips_started": return_trips_started,
            "ztl_blocks": ztl_blocks,
            "ztl_warnings": ztl_warnings,
            "off_route_reroutes": reroutes,
        },
        "feedback_summary": {
            "open_count": len(open_feedback),
            "total_count": len(feedback_rows),
        },
        "daily_series": daily_series,
    }
