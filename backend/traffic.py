from __future__ import annotations

import asyncio
import math
import os
from datetime import datetime, timezone
from typing import Any

import httpx

from cache import TTLCache
from models import (
    LatLon,
    LegRoute,
    LiveTrafficComparison,
    RoundTripPair,
    RoundTripResponse,
    TrafficLegEstimate,
)

from collections import deque
import threading
import time
import urllib.parse

ROUTES_API_URL = "https://routes.googleapis.com/directions/v2:computeRoutes"
TRAFFIC_CACHE_TTL_S = float(os.environ.get("TRAFFIC_CACHE_TTL_S", "180"))
TRAFFIC_TIMEOUT_S = float(os.environ.get("TRAFFIC_TIMEOUT_S", "4.5"))

# Weekly cap for <= $25/month max on Compute Routes Pro (5,000 free + 2,500 paid = 7,500/mo -> 1,690/week)
WEEKLY_ROUTES_CAP = int(os.environ.get("TRAFFIC_WEEKLY_CAP", "1690"))
_WINDOW_S = 7 * 24 * 3600.0
_MONITORING_SYNC_INTERVAL_S = 180.0

# Cache tuple: (LiveTrafficComparison, per_pair_estimates_by_id)
TRAFFIC_CACHE: TTLCache[tuple[LiveTrafficComparison, dict[str, tuple[TrafficLegEstimate, TrafficLegEstimate]]]] = TTLCache(
    max_size=512,
    ttl_s=TRAFFIC_CACHE_TTL_S,
)

_TRAFFIC_CLIENT: httpx.AsyncClient | None = None


class _WeeklyBudgetTracker:
    """
    Rolling 7-day call cap tracker.
    On Cloud Run, periodically syncs with Google Cloud Monitoring's authoritative 7-day
    `routes.googleapis.com` request count via the metadata server so the weekly cap
    survives scale-to-zero restarts and multiple instances at $0 extra cost.
    """

    def __init__(self, cap: int = WEEKLY_ROUTES_CAP) -> None:
        self.cap = max(0, cap)
        self._lock = threading.Lock()
        self._local_ts: deque[float] = deque()
        self._mon_base_count = 0
        self._calls_since_sync = 0
        self._last_sync_mono: float | None = None
        self._sync_in_progress = False
        self._project_id: str | None = os.environ.get("GOOGLE_CLOUD_PROJECT") or None

    def _prune_locked(self, now: float) -> None:
        cutoff = now - _WINDOW_S
        while self._local_ts and self._local_ts[0] < cutoff:
            self._local_ts.popleft()

    def used_7d(self) -> int:
        now = time.time()
        with self._lock:
            self._prune_locked(now)
            return max(len(self._local_ts), self._mon_base_count + self._calls_since_sync)

    def can_spend(self, planned_calls: int) -> bool:
        if self.cap <= 0:
            return False
        return (self.used_7d() + planned_calls) <= self.cap

    def record_calls(self, count: int) -> None:
        if count <= 0:
            return
        now = time.time()
        with self._lock:
            self._prune_locked(now)
            for _ in range(count):
                self._local_ts.append(now)
            self._calls_since_sync += count

    def snapshot(self) -> dict[str, int]:
        used = self.used_7d()
        return {
            "used_7d": used,
            "limit_7d": self.cap,
            "remaining_7d": max(0, self.cap - used),
        }

    async def maybe_sync_cloud_monitoring(self, client: httpx.AsyncClient) -> None:
        """Refresh authoritative 7-day count from Cloud Monitoring every 3 minutes when on GCP."""
        now_mono = time.monotonic()
        with self._lock:
            if self._sync_in_progress:
                return
            if self._last_sync_mono is not None and (now_mono - self._last_sync_mono) < _MONITORING_SYNC_INTERVAL_S:
                return
            self._sync_in_progress = True

        try:
            meta_hdr = {"Metadata-Flavor": "Google"}
            if not self._project_id:
                r_proj = await client.get(
                    "http://metadata.google.internal/computeMetadata/v1/project/project-id",
                    headers=meta_hdr,
                    timeout=1.2,
                )
                if r_proj.status_code != 200:
                    return
                self._project_id = r_proj.text.strip()

            r_tok = await client.get(
                "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token",
                headers=meta_hdr,
                timeout=1.2,
            )
            if r_tok.status_code != 200:
                return
            access_token = r_tok.json().get("access_token")
            if not access_token:
                return

            now_utc = datetime.now(timezone.utc)
            from datetime import timedelta
            start_iso = (now_utc - timedelta(days=7)).strftime("%Y-%m-%dT%H:%M:%SZ")
            end_iso = now_utc.strftime("%Y-%m-%dT%H:%M:%SZ")
            qs = urllib.parse.urlencode({
                "filter": 'metric.type="serviceruntime.googleapis.com/api/request_count" AND resource.labels.service="routes.googleapis.com"',
                "interval.startTime": start_iso,
                "interval.endTime": end_iso,
                "aggregation.alignmentPeriod": "604800s",
                "aggregation.perSeriesAligner": "ALIGN_SUM",
                "aggregation.crossSeriesReducer": "REDUCE_SUM",
            })
            mon_url = f"https://monitoring.googleapis.com/v3/projects/{self._project_id}/timeSeries?{qs}"
            r_mon = await client.get(
                mon_url,
                headers={"Authorization": f"Bearer {access_token}", "x-goog-user-project": self._project_id},
                timeout=2.5,
            )
            if r_mon.status_code != 200:
                return
            total = 0
            for ts in r_mon.json().get("timeSeries", []):
                for pt in ts.get("points", []):
                    total += int(pt.get("value", {}).get("int64Value", 0))
            with self._lock:
                self._mon_base_count = total
                self._calls_since_sync = 0
        except Exception:
            # Outside GCP (local dev) or metadata temporarily unavailable: fall back silently to local counter
            pass
        finally:
            with self._lock:
                self._last_sync_mono = time.monotonic()
                self._sync_in_progress = False


WEEKLY_BUDGET = _WeeklyBudgetTracker(cap=WEEKLY_ROUTES_CAP)


def get_routes_api_key() -> str:
    return os.environ.get("GOOGLE_ROUTES_API_KEY", "").strip()


def is_traffic_enabled() -> bool:
    return bool(get_routes_api_key())


def _get_traffic_client() -> httpx.AsyncClient:
    global _TRAFFIC_CLIENT
    if _TRAFFIC_CLIENT is None or _TRAFFIC_CLIENT.is_closed:
        _TRAFFIC_CLIENT = httpx.AsyncClient(
            limits=httpx.Limits(max_connections=32, max_keepalive_connections=16),
            timeout=TRAFFIC_TIMEOUT_S,
        )
    return _TRAFFIC_CLIENT


def _parse_duration_s(raw: str | None) -> float:
    """Parse Google Routes protobuf duration string like '3486s' into float seconds."""
    if not raw:
        return 0.0
    s = raw.strip().rstrip("s")
    try:
        return max(0.0, float(s))
    except ValueError:
        return 0.0


def _classify_congestion(duration_s: float, static_duration_s: float) -> str:
    delay_s = max(0.0, duration_s - static_duration_s)
    ratio = duration_s / max(static_duration_s, 1.0)
    if ratio >= 1.22 or delay_s >= 600.0:
        return "heavy"
    if ratio >= 1.08 or delay_s >= 180.0:
        return "moderate"
    return "light"


def _worst_congestion(levels: list[str]) -> str:
    if "heavy" in levels:
        return "heavy"
    if "moderate" in levels:
        return "moderate"
    return "light"


def _haversine_m(lon1: float, lat1: float, lon2: float, lat2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.atan2(math.sqrt(h), math.sqrt(max(0.0, 1.0 - h)))


def sample_via_points(coords_lonlat: list[list[float]], max_points: int = 4) -> list[LatLon]:
    """
    Sample evenly spaced intermediate shaping points along a GeoJSON polyline:
    - < 1.5 km: 0 shaping points (avoid urban one-way U-turn traps)
    - 1.5–8 km: 1 midpoint at 50% (anchors onto the chosen city boulevard cleanly)
    - 8–25 km:  2 points at 33% & 67%
    - > 25 km:  up to max_points between 18% and 82%
    """
    if len(coords_lonlat) < 4 or max_points <= 0:
        return []

    cum = [0.0]
    for i in range(1, len(coords_lonlat)):
        d = _haversine_m(
            coords_lonlat[i - 1][0],
            coords_lonlat[i - 1][1],
            coords_lonlat[i][0],
            coords_lonlat[i][1],
        )
        cum.append(cum[-1] + d)

    total = cum[-1]
    if total < 1500.0:
        return []
    if total < 8000.0:
        fracs = [0.50]
    elif total < 25_000.0:
        count = min(2, max_points)
        fracs = [0.50] if count == 1 else [0.33, 0.67]
    else:
        count = max_points
        if count == 1:
            fracs = [0.50]
        else:
            step = (0.82 - 0.18) / (count - 1)
            fracs = [0.18 + i * step for i in range(count)]

    sampled: list[LatLon] = []
    idx = 0
    for f in fracs:
        target = total * f
        while idx < len(cum) - 1 and cum[idx] < target:
            idx += 1
        lon, lat = coords_lonlat[idx][0], coords_lonlat[idx][1]
        sampled.append(LatLon(lat=round(lat, 5), lon=round(lon, 5)))
    return sampled


async def _query_google_leg(
    client: httpx.AsyncClient,
    api_key: str,
    start: LatLon,
    end: LatLon,
    *,
    via_points: list[LatLon] | None = None,
    avoid_highways: bool = False,
) -> tuple[tuple[float, float, float] | None, str | None]:
    """
    Raw Google Routes API v2 call returning ((duration_s, static_duration_s, distance_m), err_reason).
    err_reason is None on success, or one of: 'offline', 'quota_exceeded', 'unavailable'.
    """
    body: dict[str, Any] = {
        "origin": {"location": {"latLng": {"latitude": start.lat, "longitude": start.lon}}},
        "destination": {"location": {"latLng": {"latitude": end.lat, "longitude": end.lon}}},
        "travelMode": "DRIVE",
        "routingPreference": "TRAFFIC_AWARE",
    }
    if via_points:
        body["intermediates"] = [
            {
                "via": True,
                "location": {"latLng": {"latitude": pt.lat, "longitude": pt.lon}},
            }
            for pt in via_points
        ]
    if avoid_highways:
        body["routeModifiers"] = {"avoidHighways": True}

    headers = {
        "Content-Type": "application/json",
        "X-Goog-Api-Key": api_key,
        "X-Goog-FieldMask": "routes.duration,routes.staticDuration,routes.distanceMeters",
    }

    try:
        resp = await client.post(ROUTES_API_URL, json=body, headers=headers, timeout=TRAFFIC_TIMEOUT_S)
        if resp.status_code == 429:
            print("[traffic] Google Routes API daily quota limit reached (HTTP 429)", flush=True)
            return None, "quota_exceeded"
        if resp.status_code != 200:
            body_low = resp.text.lower()
            if "quota" in body_low or "resource_exhausted" in body_low:
                print(f"[traffic] Google Routes API quota exhausted (HTTP {resp.status_code})", flush=True)
                return None, "quota_exceeded"
            print(f"[traffic] Google Routes API HTTP {resp.status_code}: {resp.text[:180]}", flush=True)
            return None, "unavailable"
        routes = resp.json().get("routes") or []
        if not routes:
            return None, "unavailable"
        r0 = routes[0]
        dur_s = _parse_duration_s(r0.get("duration"))
        static_s = _parse_duration_s(r0.get("staticDuration")) or dur_s
        dist_m = float(r0.get("distanceMeters") or 0.0)
        if dur_s <= 0.0:
            return None, "unavailable"
        return (dur_s, static_s, dist_m), None
    except (httpx.ConnectError, httpx.TimeoutException, httpx.NetworkError) as exc:
        print(f"[traffic] Google Routes API network/offline error: {exc}", flush=True)
        return None, "offline"
    except Exception as exc:
        print(f"[traffic] Google Routes API call failed: {exc}", flush=True)
        return None, "unavailable"


def _build_calibrated_leg(
    raw: tuple[float, float, float] | None,
    gh_leg: LegRoute,
    calib_ratio: float,
    baseline_traffic_factor: float,
) -> TrafficLegEstimate:
    """
    Convert a Google Routes probe into a TrafficLegEstimate.
    CRITICAL: If the shaping probe failed or Google looped >22% farther/shorter than our
    corridor (e.g., urban one-way snag), NEVER fall back to uncalibrated GraphHopper seconds!
    Instead calibrate GraphHopper's leg duration using this trip's Google/GraphHopper speed
    ratio so every leg and every route card stays strictly apples-to-apples.
    """
    expected_dist = gh_leg.metrics.distance_m
    gh_dur = max(10.0, gh_leg.metrics.duration_s)

    if raw is not None:
        dur_s, static_s, dist_m = raw
        if expected_dist <= 500.0 or dist_m <= 0.0 or abs(dist_m - expected_dist) / expected_dist <= 0.22:
            delay_s = max(0.0, dur_s - static_s)
            return TrafficLegEstimate(
                duration_s=round(dur_s, 1),
                static_duration_s=round(static_s, 1),
                delay_s=round(delay_s, 1),
                distance_m=round(dist_m, 1),
                congestion_level=_classify_congestion(dur_s, static_s),
                matched_corridor=True,
            )
        # Google diverged on this leg: extract its traffic multiplier and apply to calibrated baseline
        leg_tf = max(0.95, min(1.85, dur_s / max(static_s, 1.0)))
    else:
        leg_tf = baseline_traffic_factor

    cal_static = max(10.0, gh_dur * calib_ratio)
    cal_dur = cal_static * leg_tf
    delay_s = max(0.0, cal_dur - cal_static)
    return TrafficLegEstimate(
        duration_s=round(cal_dur, 1),
        static_duration_s=round(cal_static, 1),
        delay_s=round(delay_s, 1),
        distance_m=round(expected_dist, 1),
        congestion_level=_classify_congestion(cal_dur, cal_static),
        matched_corridor=False,
    )


def _fmt_mins_int(total_mins: int) -> str:
    m = max(1, total_mins)
    if m < 60:
        return f"{m} min"
    h, rem = divmod(m, 60)
    return f"{h} hr {rem} min" if rem else f"{h} hr"


def _leg_pair_mins(out_s: float, ret_s: float) -> int:
    return max(1, round(out_s / 60.0)) + max(1, round(ret_s / 60.0))


def _build_summary(
    rec_total_s: float | None,
    fast_total_s: float,
    same_route: bool,
    *,
    rec_total_mins: int | None = None,
    fast_total_mins: int | None = None,
) -> tuple[float | None, str]:
    fast_m = fast_total_mins if fast_total_mins is not None else max(1, round(fast_total_s / 60.0))
    if rec_total_s is None:
        return None, f"Fastest with live traffic: {_fmt_mins_int(fast_m)}"
    rec_m = rec_total_mins if rec_total_mins is not None else max(1, round(rec_total_s / 60.0))
    diff_s = round(rec_total_s - fast_total_s, 1)
    diff_min = rec_m - fast_m
    if same_route or diff_min == 0:
        return diff_s, f"Simplest matches the fastest route in live traffic ({_fmt_mins_int(fast_m)})"
    if diff_min < 0:
        return diff_s, (
            f"Simplest ({_fmt_mins_int(rec_m)}) is {abs(diff_min)} min faster "
            f"than the standard route ({_fmt_mins_int(fast_m)}) in live traffic"
        )
    return diff_s, (
        f"Simplest: {_fmt_mins_int(rec_m)} vs. Fastest with live traffic: "
        f"{_fmt_mins_int(fast_m)} (+{diff_min} min)"
    )


def _apply_estimates_to_pair(
    pair: RoundTripPair,
    out_est: TrafficLegEstimate,
    ret_est: TrafficLegEstimate,
    *,
    include_return: bool = True,
) -> RoundTripPair:
    if not include_return:
        total_s = round(out_est.duration_s, 1)
        static_s = round(out_est.static_duration_s, 1)
        delay_s = round(max(0.0, total_s - static_s), 1)
        cong = _classify_congestion(total_s, static_s)
        return pair.model_copy(
            update={
                "live_outbound_s": out_est.duration_s,
                "live_return_s": None,
                "live_total_s": total_s,
                "live_delay_s": delay_s,
                "live_congestion": cong,
            }
        )
    total_s = round(out_est.duration_s + ret_est.duration_s, 1)
    static_s = round(out_est.static_duration_s + ret_est.static_duration_s, 1)
    delay_s = round(max(0.0, total_s - static_s), 1)
    cong = _classify_congestion(total_s, static_s)
    return pair.model_copy(
        update={
            "live_outbound_s": out_est.duration_s,
            "live_return_s": ret_est.duration_s,
            "live_total_s": total_s,
            "live_delay_s": delay_s,
            "live_congestion": cong,
        }
    )


def _fallback_notice_for(reason: str, locale: str = "en") -> str:
    if locale == "it":
        if reason == "offline":
            return "Traffico live non raggiungibile — mostrati i tempi stimati offline"
        if reason == "quota_exceeded":
            return "Budget settimanale traffico live raggiunto — mostrati i tempi stimati"
        return "Traffico live non disponibile — mostrati i tempi stimati"
    if reason == "offline":
        return "No live traffic connection — showing estimated offline times"
    if reason == "quota_exceeded":
        return "Weekly live traffic budget reached — showing estimated times"
    return "Live traffic unavailable — showing estimated times"


def _apply_traffic_to_response(
    resp: RoundTripResponse,
    summary_obj: LiveTrafficComparison,
    per_pair: dict[str, tuple[TrafficLegEstimate, TrafficLegEstimate]],
) -> RoundTripResponse:
    def _enrich(p: RoundTripPair) -> RoundTripPair:
        pair_est = per_pair.get(p.id)
        if pair_est is None:
            return p
        return _apply_estimates_to_pair(p, pair_est[0], pair_est[1], include_return=resp.include_return)

    rec = _enrich(resp.recommended)
    fast = _enrich(resp.fastest_baseline)
    alts = [_enrich(a) for a in resp.alternatives]
    return resp.model_copy(
        update={
            "recommended": rec,
            "fastest_baseline": fast,
            "alternatives": alts,
            "traffic": summary_obj,
            "traffic_status": "live",
            "traffic_notice": None,
        }
    )


def _traffic_cache_key(a: LatLon, b: LatLon, resp: RoundTripResponse) -> str:
    pair_sig = ",".join(
        f"{p.id}:{round(p.total_distance_m / 250.0)}"
        for p in [resp.recommended, resp.fastest_baseline, *resp.alternatives]
    )
    return f"{a.lat:.4f},{a.lon:.4f}|{b.lat:.4f},{b.lon:.4f}|{int(resp.include_return)}|{pair_sig}"


async def enrich_response_with_live_traffic(
    origin: LatLon,
    destination: LatLon,
    resp: RoundTripResponse,
    *,
    bypass_cache: bool = False,
    locale: str = "en",
) -> RoundTripResponse:
    """
    Enrich EVERY displayed route pair (recommended, alternatives, fastest_baseline)
    with consistent Google Routes API v2 live traffic ETAs in a single parallel batch.
    Falls back to GraphHopper estimated times ONLY on network/quota/service failure
    and sets `traffic_status` + `traffic_notice` so the UI clearly informs the user.
    """
    api_key = get_routes_api_key()
    if not api_key:
        return resp.model_copy(
            update={
                "traffic_status": "unavailable",
                "traffic_notice": _fallback_notice_for("unavailable", locale),
            }
        )

    cache_key = _traffic_cache_key(origin, destination, resp)
    if not bypass_cache:
        cached = TRAFFIC_CACHE.get(cache_key)
        if cached is not None:
            tr_obj, per_pair = cached
            return _apply_traffic_to_response(
                resp,
                tr_obj.model_copy(update={"cached": True}),
                per_pair,
            )

    client = _get_traffic_client()

    # Apply live admin overrides (pause toggle + dynamic weekly cap from Firestore settings/runtime)
    try:
        from telemetry import get_runtime_settings

        rt_settings = await get_runtime_settings()
        WEEKLY_BUDGET.cap = int(rt_settings.get("weekly_traffic_cap", WEEKLY_ROUTES_CAP))
        if rt_settings.get("traffic_paused"):
            paused_msg = (
                "Il traffico live è temporaneamente in pausa — mostrati i tempi stradali stimati."
                if locale == "it"
                else "Live traffic is temporarily paused by the administrator — showing estimated road times."
            )
            return resp.model_copy(
                update={
                    "traffic_status": "paused",
                    "traffic_notice": paused_msg,
                }
            )
    except Exception:
        pass

    await WEEKLY_BUDGET.maybe_sync_cloud_monitoring(client)

    # Deduplicate displayed pairs by id so we never query the same pair twice
    unique_pairs: dict[str, RoundTripPair] = {}
    for p in [resp.fastest_baseline, resp.recommended, *resp.alternatives]:
        if p.id not in unique_pairs:
            unique_pairs[p.id] = p

    legs_per_pair = 2 if resp.include_return else 1
    planned_calls = legs_per_pair * len(unique_pairs)
    if not WEEKLY_BUDGET.can_spend(planned_calls):
        print(
            f"[traffic] Weekly budget cap reached ({WEEKLY_BUDGET.used_7d()}/{WEEKLY_BUDGET.cap}); falling back to offline estimates",
            flush=True,
        )
        return resp.model_copy(
            update={
                "traffic_status": "quota_exceeded",
                "traffic_notice": _fallback_notice_for("quota_exceeded", locale),
            }
        )

    # Query unconstrained Google fastest (anchors fastest_baseline + trip urban speed calibration)
    # AND all other unique displayed pairs with corridor shaping points in ONE parallel wave!
    tasks: dict[tuple[str, str], Any] = {
        ("fastest_anchor", "out"): _query_google_leg(client, api_key, origin, destination),
    }
    if resp.include_return:
        tasks[("fastest_anchor", "ret")] = _query_google_leg(client, api_key, destination, origin)

    for pid, pair in unique_pairs.items():
        if pid == resp.fastest_baseline.id:
            continue
        out_via = sample_via_points(pair.outbound.geometry.get("coordinates", []), max_points=4)
        tasks[(pid, "out")] = _query_google_leg(
            client,
            api_key,
            origin,
            destination,
            via_points=out_via,
            avoid_highways=pair.outbound.metrics.highway_pct < 5.0,
        )
        if resp.include_return:
            ret_via = sample_via_points(pair.return_leg.geometry.get("coordinates", []), max_points=4)
            tasks[(pid, "ret")] = _query_google_leg(
                client,
                api_key,
                destination,
                origin,
                via_points=ret_via,
                avoid_highways=pair.return_leg.metrics.highway_pct < 5.0,
            )

    keys = list(tasks.keys())
    raw_pairs = await asyncio.gather(*tasks.values())
    succeeded_calls = sum(1 for val, _ in raw_pairs if val is not None)
    WEEKLY_BUDGET.record_calls(succeeded_calls)
    raw_map = {k: v[0] for k, v in zip(keys, raw_pairs)}
    err_map = {k: v[1] for k, v in zip(keys, raw_pairs)}

    fast_out_raw = raw_map[("fastest_anchor", "out")]
    fast_ret_raw = raw_map.get(("fastest_anchor", "ret")) if resp.include_return else (0.0, 0.0, 0.0)
    if fast_out_raw is None or (resp.include_return and fast_ret_raw is None):
        reason = err_map.get(("fastest_anchor", "out")) or err_map.get(("fastest_anchor", "ret")) or "unavailable"
        return resp.model_copy(
            update={
                "traffic_status": reason,
                "traffic_notice": _fallback_notice_for(reason, locale),
            }
        )

    fast_out = TrafficLegEstimate(
        duration_s=round(fast_out_raw[0], 1),
        static_duration_s=round(fast_out_raw[1], 1),
        delay_s=round(max(0.0, fast_out_raw[0] - fast_out_raw[1]), 1),
        distance_m=round(fast_out_raw[2], 1),
        congestion_level=_classify_congestion(fast_out_raw[0], fast_out_raw[1]),
        matched_corridor=True,
    )
    zero_est = TrafficLegEstimate(
        duration_s=0.0,
        static_duration_s=0.0,
        delay_s=0.0,
        distance_m=0.0,
        congestion_level="light",
        matched_corridor=True,
    )
    fast_ret = (
        TrafficLegEstimate(
            duration_s=round(fast_ret_raw[0], 1),
            static_duration_s=round(fast_ret_raw[1], 1),
            delay_s=round(max(0.0, fast_ret_raw[0] - fast_ret_raw[1]), 1),
            distance_m=round(fast_ret_raw[2], 1),
            congestion_level=_classify_congestion(fast_ret_raw[0], fast_ret_raw[1]),
            matched_corridor=True,
        )
        if resp.include_return and fast_ret_raw is not None
        else zero_est
    )

    # Trip-level Google/GraphHopper static speed calibration ratio (clamped to sane bounds)
    # Prevents urban GraphHopper optimism (e.g. 5 min vs Google 12 min) from ever leaking into fallbacks!
    gh_fast_out_s = max(10.0, resp.fastest_baseline.outbound.metrics.duration_s)
    gh_fast_ret_s = max(10.0, resp.fastest_baseline.return_leg.metrics.duration_s)
    calib_out = max(0.75, min(3.5, fast_out.static_duration_s / gh_fast_out_s))
    calib_ret = max(0.75, min(3.5, fast_ret.static_duration_s / gh_fast_ret_s)) if resp.include_return else calib_out
    tf_out = max(0.95, min(1.85, fast_out.duration_s / max(fast_out.static_duration_s, 1.0)))
    tf_ret = max(0.95, min(1.85, fast_ret.duration_s / max(fast_ret.static_duration_s, 1.0))) if resp.include_return else tf_out

    per_pair: dict[str, tuple[TrafficLegEstimate, TrafficLegEstimate]] = {
        resp.fastest_baseline.id: (fast_out, fast_ret)
    }
    for pid, pair in unique_pairs.items():
        if pid == resp.fastest_baseline.id:
            continue
        out_est = _build_calibrated_leg(raw_map.get((pid, "out")), pair.outbound, calib_out, tf_out)
        ret_est = (
            _build_calibrated_leg(raw_map.get((pid, "ret")), pair.return_leg, calib_ret, tf_ret)
            if resp.include_return
            else zero_est
        )
        per_pair[pid] = (out_est, ret_est)

    # Build summary metadata
    fast_total_s = round(fast_out.duration_s + (fast_ret.duration_s if resp.include_return else 0.0), 1)
    fast_static_s = round(fast_out.static_duration_s + (fast_ret.static_duration_s if resp.include_return else 0.0), 1)
    fast_delay_s = round(max(0.0, fast_total_s - fast_static_s), 1)
    fast_cong = _classify_congestion(fast_total_s, fast_static_s)
    fast_total_mins = (
        _leg_pair_mins(fast_out.duration_s, fast_ret.duration_s)
        if resp.include_return
        else max(1, round(fast_out.duration_s / 60.0))
    )

    rec_out, rec_ret = per_pair[resp.recommended.id]
    rec_total_s = round(rec_out.duration_s + (rec_ret.duration_s if resp.include_return else 0.0), 1)
    rec_static_s = round(rec_out.static_duration_s + (rec_ret.static_duration_s if resp.include_return else 0.0), 1)
    rec_delay_s = round(max(0.0, rec_total_s - rec_static_s), 1)
    rec_cong = _classify_congestion(rec_total_s, rec_static_s)
    rec_total_mins = (
        _leg_pair_mins(rec_out.duration_s, rec_ret.duration_s)
        if resp.include_return
        else max(1, round(rec_out.duration_s / 60.0))
    )

    all_congs = []
    max_delay_s = 0.0
    for o_e, r_e in per_pair.values():
        t_s = o_e.duration_s + (r_e.duration_s if resp.include_return else 0.0)
        s_s = o_e.static_duration_s + (r_e.static_duration_s if resp.include_return else 0.0)
        all_congs.append(_classify_congestion(t_s, s_s))
        max_delay_s = max(max_delay_s, max(0.0, t_s - s_s))

    same_route = resp.recommended.id == resp.fastest_baseline.id
    diff_s, summary = _build_summary(
        rec_total_s,
        fast_total_s,
        same_route,
        rec_total_mins=rec_total_mins,
        fast_total_mins=fast_total_mins,
    )

    tr_obj = LiveTrafficComparison(
        provider="google_routes",
        fetched_at_utc=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        cached=False,
        congestion_level=_worst_congestion(all_congs),
        max_delay_s=round(max_delay_s, 1),
        fastest_outbound=fast_out,
        fastest_return=fast_ret,
        fastest_total_s=fast_total_s,
        fastest_static_total_s=fast_static_s,
        fastest_delay_s=fast_delay_s,
        fastest_congestion=fast_cong,
        recommended_outbound=rec_out,
        recommended_return=rec_ret if resp.include_return else None,
        recommended_total_s=rec_total_s,
        recommended_delay_s=rec_delay_s,
        recommended_congestion=rec_cong,
        diff_vs_fastest_s=diff_s,
        summary_text=summary,
    )

    TRAFFIC_CACHE.set(cache_key, (tr_obj, per_pair))
    return _apply_traffic_to_response(resp, tr_obj, per_pair)
