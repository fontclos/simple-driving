#!/usr/bin/env python3
"""
Build-time utility: extracts Northern Italy OSM speed cameras (autovelox)
from an osmium-exported GeoJSONSeq file into a compact JSON catalog
(`routing/data/speed_cameras.json`) used at runtime for offline-ready alerts.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

_SPD_RE = re.compile(r"(\d+)")


def parse_maxspeed(val: object) -> int | None:
    if val is None:
        return None
    m = _SPD_RE.search(str(val))
    if not m:
        return None
    spd = int(m.group(1))
    return spd if 20 <= spd <= 150 else None


def main() -> None:
    if len(sys.argv) != 3:
        print("Usage: extract_osm_extras.py <input.geojsonseq> <output.json>", file=sys.stderr)
        sys.exit(2)

    src = Path(sys.argv[1])
    dst = Path(sys.argv[2])

    cameras: list[list[object]] = []
    seen: set[tuple[int, int]] = set()

    if src.exists():
        with src.open("r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip().lstrip("\x1e")
                if not line:
                    continue
                try:
                    feat = json.loads(line)
                except Exception:
                    continue
                geom = feat.get("geometry") or {}
                if geom.get("type") != "Point":
                    continue
                coords = geom.get("coordinates") or []
                if len(coords) < 2:
                    continue
                lon, lat = float(coords[0]), float(coords[1])
                props = feat.get("properties") or {}
                if props.get("highway") != "speed_camera" and props.get("enforcement") != "maxspeed":
                    continue
                key = (round(lat * 10000), round(lon * 10000))
                if key in seen:
                    continue
                seen.add(key)
                spd = parse_maxspeed(props.get("maxspeed"))
                name = str(props.get("name") or props.get("ref") or "").strip()[:60]
                row: list[object] = [round(lat, 6), round(lon, 6), spd]
                if name:
                    row.append(name)
                cameras.append(row)

    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(json.dumps({"count": len(cameras), "cameras": cameras}, separators=(",", ":")), encoding="utf-8")
    print(f"[extract_osm_extras] Extracted {len(cameras)} Northern Italy speed cameras -> {dst}")


if __name__ == "__main__":
    main()
