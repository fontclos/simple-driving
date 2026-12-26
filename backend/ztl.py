from __future__ import annotations

import json
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

from shapely.geometry import Point, Polygon

from models import LatLon, ZtlWarning

ROME_TZ = ZoneInfo("Europe/Rome")
ROOT_DIR = Path(__file__).resolve().parent.parent
DEFAULT_ZTL_PATH = ROOT_DIR / "routing" / "ztl_zones.json"

# Fixed Italian national public holidays (month, day)
_FIXED_IT_HOLIDAYS: set[tuple[int, int]] = {
    (1, 1),    # Capodanno
    (1, 6),    # Epifania
    (4, 25),   # Festa della Liberazione
    (5, 1),    # Festa dei Lavoratori
    (6, 2),    # Festa della Repubblica
    (8, 15),   # Ferragosto
    (11, 1),   # Tutti i Santi
    (12, 8),   # Immacolata Concezione
    (12, 25),  # Natale
    (12, 26),  # Santo Stefano
}


def _easter_sunday(year: int) -> date:
    """Anonymous Gregorian algorithm (Computus) for Easter Sunday."""
    a = year % 19
    b = year // 100
    c = year % 100
    d = b // 4
    e = b % 4
    f = (b + 8) // 25
    g = (b - f + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i = c // 4
    k = c % 4
    l = (32 + 2 * e + 2 * i - h - k) % 7
    m = (a + 11 * h + 22 * l) // 451
    month = (h + l - 7 * m + 114) // 31
    day = ((h + l - 7 * m + 114) % 31) + 1
    return date(year, month, day)


def is_italian_holiday(d: date, patron_saint: str | None = None) -> bool:
    if (d.month, d.day) in _FIXED_IT_HOLIDAYS:
        return True
    easter = _easter_sunday(d.year)
    if d == easter or d == (easter + timedelta(days=1)):  # Pasqua & Pasquetta
        return True
    if patron_saint and "-" in patron_saint:
        try:
            pm, pd = [int(x) for x in patron_saint.split("-", 1)]
            if d.month == pm and d.day == pd:
                return True
        except ValueError:
            pass
    return False


def is_italian_dst(dt_rome: datetime) -> bool:
    """Return True when `dt_rome` is in Italian Daylight Saving Time (ora legale, CEST)."""
    dst = dt_rome.astimezone(ROME_TZ).dst()
    return bool(dst and dst != timedelta(0))


def _parse_hhmm(val: str) -> int:
    if val == "24:00":
        return 24 * 60
    hh, mm = val.split(":", 1)
    return int(hh) * 60 + int(mm)


def _rule_matches_date_season(rule: dict[str, Any], dt_rome: datetime) -> bool:
    """Evaluate optional seasonal / DST constraints (`dst_only`, `months`) on a rule."""
    if rule.get("dst_only") and not is_italian_dst(dt_rome):
        return False
    months = rule.get("months")
    if months and dt_rome.month not in months:
        return False
    return True


@dataclass
class ZtlZone:
    id: str
    city: str
    name: str
    patron_saint: str | None
    suspend_on_holidays: bool
    rules: list[dict[str, Any]]
    description_en: str
    description_it: str
    coords: list[list[float]]
    polygon: Polygon
    holiday_rules: list[dict[str, Any]] = field(default_factory=list)
    source: str = ""

    def is_active_at(self, dt_rome: datetime, buffer_minutes: int = 15) -> bool:
        """
        Check whether this ZTL is active at `dt_rome` (with a safety buffer of ±buffer_minutes).
        Handles overnight windows (e.g. 21:00 -> 07:30), Italian public holidays + patron saint days,
        holiday-as-Sunday overrides (`holiday_rules`), and Italian DST (*ora legale*) seasonal rules.
        """
        dt_local = dt_rome.astimezone(ROME_TZ) if dt_rome.tzinfo is not None else dt_rome.replace(tzinfo=ROME_TZ)
        for delta_min in (-buffer_minutes, 0, buffer_minutes):
            probe = dt_local + timedelta(minutes=delta_min)
            if self._is_active_instant(probe):
                return True
        return False

    def _effective_rules_for_day(self, dt_day: datetime) -> tuple[list[dict[str, Any]], bool]:
        """Return (rules_to_evaluate, is_holiday_override) for the calendar day of `dt_day`."""
        is_hol = is_italian_holiday(dt_day.date(), self.patron_saint)
        if is_hol:
            if self.suspend_on_holidays:
                return [], True
            if self.holiday_rules:
                return self.holiday_rules, True
        return self.rules, False

    def _is_active_instant(self, dt_rome: datetime) -> bool:
        wd = dt_rome.weekday()  # Mon=0 .. Sun=6
        minute_of_day = dt_rome.hour * 60 + dt_rome.minute

        # 1. Check rules starting on TODAY
        today_rules, today_is_hol_override = self._effective_rules_for_day(dt_rome)
        for rule in today_rules:
            if not _rule_matches_date_season(rule, dt_rome):
                continue
            days = rule.get("days")
            day_ok = today_is_hol_override if (days is None) else (wd in days)
            if not day_ok:
                continue

            start_m = _parse_hhmm(rule["start"])
            end_m = _parse_hhmm(rule["end"])
            if start_m == 0 and end_m == 24 * 60:
                return True
            if start_m < end_m:
                if start_m <= minute_of_day < end_m:
                    return True
            else:
                # Overnight window starting today (e.g. 21:00 -> 01:00 or 21:00 -> 07:30)
                if minute_of_day >= start_m:
                    return True

        # 2. Check overnight windows spilling in from YESTERDAY (00:00 -> end_m)
        prev_dt = dt_rome - timedelta(days=1)
        prev_wd = prev_dt.weekday()
        prev_rules, prev_is_hol_override = self._effective_rules_for_day(prev_dt)
        for rule in prev_rules:
            if not _rule_matches_date_season(rule, prev_dt):
                continue
            days = rule.get("days")
            prev_day_ok = prev_is_hol_override if (days is None) else (prev_wd in days)
            if not prev_day_ok:
                continue

            start_m = _parse_hhmm(rule["start"])
            end_m = _parse_hhmm(rule["end"])
            if start_m > end_m and minute_of_day < end_m:
                return True

        return False


_CACHED_ZONES: list[ZtlZone] | None = None


def clear_ztl_cache() -> None:
    global _CACHED_ZONES
    _CACHED_ZONES = None


def load_ztl_zones(path: Path = DEFAULT_ZTL_PATH) -> list[ZtlZone]:
    global _CACHED_ZONES
    if _CACHED_ZONES is not None and path == DEFAULT_ZTL_PATH:
        return _CACHED_ZONES

    if not path.exists():
        return []

    raw = json.loads(path.read_text(encoding="utf-8"))
    zones: list[ZtlZone] = []
    for item in raw.get("zones", []):
        coords = item.get("polygon") or []
        if len(coords) < 4:
            continue
        poly = Polygon(coords)
        if not poly.is_valid:
            poly = poly.buffer(0)
            if poly.geom_type == "MultiPolygon":
                poly = max(poly.geoms, key=lambda g: g.area)
        if poly.is_empty:
            continue
        zones.append(
            ZtlZone(
                id=str(item["id"]),
                city=str(item.get("city", "")),
                name=str(item["name"]),
                patron_saint=item.get("patron_saint"),
                suspend_on_holidays=bool(item.get("suspend_on_holidays", False)),
                rules=list(item.get("rules", [])),
                holiday_rules=list(item.get("holiday_rules", [])),
                description_en=str(item.get("description_en", "")),
                description_it=str(item.get("description_it", "")),
                coords=coords,
                polygon=poly,
                source=str(item.get("source", "")),
            )
        )

    if path == DEFAULT_ZTL_PATH:
        _CACHED_ZONES = zones
    return zones


def parse_rome_time(iso_str: str | None) -> datetime:
    if not iso_str:
        return datetime.now(ROME_TZ)
    try:
        dt = datetime.fromisoformat(iso_str.replace("Z", "+00:00"))
        if dt.tzinfo is None:
            return dt.replace(tzinfo=ROME_TZ)
        return dt.astimezone(ROME_TZ)
    except Exception:
        return datetime.now(ROME_TZ)


def evaluate_active_ztls(
    origin: LatLon,
    destination: LatLon,
    *,
    leg_name: str,
    travel_time_rome: datetime,
    locale: str = "en",
    buffer_minutes: int = 15,
    zones: list[ZtlZone] | None = None,
) -> tuple[list[dict[str, Any]], list[str], list[ZtlWarning]]:
    """
    Evaluate which Northern Italy ZTLs are active for a given leg and time.

    Returns:
      - block_features: GeoJSON Polygon Features ready for GraphHopper `custom_model.areas`
        (zones containing origin or destination are NOT hard-blocked so routing stays solvable!)
      - blocked_zone_names: human-readable list of active ZTLs actively avoided by the router
      - warnings: ZtlWarning objects if origin/destination is inside an active ZTL
    """
    all_zones = zones if zones is not None else load_ztl_zones()
    pt_a = Point(origin.lon, origin.lat)
    pt_b = Point(destination.lon, destination.lat)

    # Dynamic corridor bounding box filter (~6.5km for urban trips up to ~35km for intercity highway trips)
    span_lon = abs(origin.lon - destination.lon)
    span_lat = abs(origin.lat - destination.lat)
    pad_lon = min(0.35, max(0.06, span_lon * 0.45))
    pad_lat = min(0.35, max(0.06, span_lat * 0.45))
    min_lon = min(origin.lon, destination.lon) - pad_lon
    max_lon = max(origin.lon, destination.lon) + pad_lon
    min_lat = min(origin.lat, destination.lat) - pad_lat
    max_lat = max(origin.lat, destination.lat) + pad_lat

    block_features: list[dict[str, Any]] = []
    blocked_names: list[str] = []
    warnings: list[ZtlWarning] = []

    for z in all_zones:
        bx0, by0, bx1, by1 = z.polygon.bounds
        if bx1 < min_lon or bx0 > max_lon or by1 < min_lat or by0 > max_lat:
            continue
        if not z.is_active_at(travel_time_rome, buffer_minutes=buffer_minutes):
            continue

        desc = z.description_it if locale == "it" else z.description_en
        a_inside = z.polygon.contains(pt_a)
        b_inside = z.polygon.contains(pt_b)

        if a_inside or b_inside:
            which = (
                ("partenza e destinazione" if locale == "it" else "start and destination")
                if (a_inside and b_inside)
                else (
                    ("partenza" if locale == "it" else "starting point")
                    if a_inside
                    else ("destinazione" if locale == "it" else "destination")
                )
            )
            clean_desc = desc.strip().rstrip(".")
            if clean_desc:
                clean_desc = clean_desc[0].lower() + clean_desc[1:]
            msg = (
                f"Attenzione: la tua {which} è dentro {z.name} in questo orario — {clean_desc}."
                if locale == "it"
                else f"Heads-up: your {which} is inside {z.name} at this time — {clean_desc}."
            )
            warnings.append(
                ZtlWarning(
                    zone_id=z.id,
                    zone_name=z.name,
                    city=z.city,
                    leg=leg_name,
                    severity="critical",
                    active_window=desc,
                    message=msg,
                )
            )
            continue

        area_id = f"ztl_{z.id}"
        block_features.append(
            {
                "type": "Feature",
                "id": area_id,
                "properties": {"zone_name": z.name},
                "geometry": {
                    "type": "Polygon",
                    "coordinates": [z.coords],
                },
            }
        )
        blocked_names.append(z.name)

    return block_features, blocked_names, warnings
