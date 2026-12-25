# Northern Italy ZTL Data Catalog & Maintenance

Simple Driving avoids active **Zone a Traffico Limitato (ZTL)** and pedestrian areas across Northern Italy based on the exact departure time in `Europe/Rome` local time (including weekends, Italian public holidays, and daylight saving time / *ora legale*).

The canonical catalog lives in [`routing/ztl_zones.json`](../routing/ztl_zones.json) and is evaluated at request time by [`backend/ztl.py`](../backend/ztl.py).

---

## Coverage Summary

- **51 verified zones** across **30 Northern Italy cities**
- **Catalog version:** `2026-12-25-verified-gis`
- **Routing behavior:** Soft avoidance (`penalty_priority: 0.01–0.02` in GraphHopper `custom_model.areas`), dynamically scoped to zones within the route's bounding corridor so through-traffic detours cleanly around active ZTLs while destinations *inside* a ZTL remain reachable with a localized warning (`ztl_warnings`).

### Cities Included (30)

| Region | Cities & Zone Count |
| --- | --- |
| **Piemonte & Valle d'Aosta** | Torino (9: Centrale, Romana, Cappuccini, Valentino, Via Pietro Micca TPL gate `007`, plus 4 *Aree Pedonali*), Alba (2), Cuneo (2), Aosta (1), Asti (1), Ivrea (1), Moncalieri (1), Novara (1), Vercelli (1) |
| **Lombardia** | Milano (5: Area C + Navigli, Ascanio Sforza, Arco della Pace, Corso Garibaldi), Bergamo (3: Città Alta Centro, Città Alta Colli, Via Pontida), Brescia (1), Como (1), Cremona (1), Mantova (1), Monza (1), Pavia (1) |
| **Liguria** | Genova (4: Centro Storico, Castelletto, Boccadasse, Nervi) |
| **Emilia-Romagna** | Bologna (2: ZTL Centro + Zona T), Ferrara (1), Modena (1), Parma (1), Piacenza (1), Reggio Emilia (1) |
| **Veneto, Trentino-AA & FVG** | Padova (2: Zona A + Zona B), Bolzano (1), Trento (1), Treviso (1), Udine (1), Verona (1) |

---

## Primary Data Sources & Attribution

Municipal Open Data GIS layers take priority whenever published; OpenStreetMap `boundary=limited_traffic_zone` polygons (ODbL) fill remaining cities with official municipal ordinances verified for schedules:

1. **Torino (9 zones)** — *5T S.r.l. / Comune di Torino Geoportale* (2026 official GeoJSON layers for ZTL Centrale, ZTL Romana, Valentino, Cappuccini, Aree Pedonali, and Via Pietro Micca `STRADA RISERVATA` camera gate `007`).
2. **Milano (5 zones)** — *Comune di Milano / AMAT Open Data* (`ds51` Area C & ZTL polygons, May 2026 dataset).
3. **Bologna (2 zones)** — *Open Data Comune di Bologna* (ZTL Centro Storico with interior Piazza Maggiore holes filled for clean GraphHopper polygon evaluation, plus Zona T).
4. **Bergamo (3 zones)** — *Comune di Bergamo / Regione Lombardia Geoportale* + ATB June 2026 Città Alta summer/winter & weekend ordinances.
5. **Genova (4 zones)** — *Comune di Genova Geoportale* ZTL layers.
6. **Trento (1 zone)** — *Comune di Trento GIS* ZTL Centro Storico.
7. **Other Northern Italy cities (27 zones)** — *OpenStreetMap* `boundary=limited_traffic_zone` / `highway=pedestrian` polygons (© OpenStreetMap contributors, ODbL) paired with verified municipal schedules (including Verona's 24/7 ZTL ordinance effective October 2024 and Padova's Zona A / Zona B rules).

---

## JSON Schema (`routing/ztl_zones.json`)

Each entry in `zones` uses the following structure:

```json
{
  "id": "torino_ztl_centrale",
  "city": "Torino",
  "name": "ZTL Centrale",
  "description_it": "ZTL Centrale attiva lun–ven 07:30–10:30 (esclusi festivi)",
  "description_en": "Central ZTL active Mon–Fri 07:30–10:30 (excluding holidays)",
  "penalty_priority": 0.015,
  "rules": [
    { "days": [0, 1, 2, 3, 4], "start": "07:30", "end": "10:30" }
  ],
  "holiday_rules": [],
  "polygon": [[7.6742, 45.0645], "..."]
}
```

### Rule Fields Evaluated by `backend/ztl.py`

- `days`: List of ISO weekdays (`0 = Monday` … `6 = Sunday`).
- `start` / `end`: `HH:MM` local `Europe/Rome` window. Overnight windows (e.g., `"20:00"` to `"07:00"`) automatically span midnight and check the previous day's weekday for the post-midnight portion.
- `dst_only`: Optional boolean (`true` = active only during Italian *ora legale* / summer time; `false` = winter time only; omitted = year-round).
- `holiday_rules`: Optional override rule list evaluated on Italian national public holidays (New Year's Day, Epiphany, Easter, Easter Monday, Apr 25, May 1, Jun 2, Aug 15, Nov 1, Dec 8, Dec 25, Dec 26). An empty list `[]` means the zone is *inactive* on holidays (e.g., Milano Area C, Torino ZTL Centrale).
- `polygon`: Closed ring of `[lon, lat]` coordinates (WGS84, single outer ring, no interior holes — required by GraphHopper `custom_model.areas`).

---

## Updating & Verifying ZTL Zones

1. **Edit or rebuild** `routing/ztl_zones.json` (ensure every polygon ring is closed `[lon, lat]`, has ≤ 250 vertices for fast GraphHopper evaluation, and contains no self-intersections).
2. **Run backend unit & schedule tests:**
   ```bash
   backend/.venv/bin/python backend/tests/test_solver_units.py
   ```
3. **Spot-check live evaluation** against the API:
   ```bash
   # Weekday morning (Torino ZTL Centrale & Milano Area C active)
   curl -s "http://127.0.0.1:8000/api/ztl/zones?at_time=2026-05-12T08:30:00%2B02:00" | jq '{count, active: [.zones[] | select(.active) | .id]}'

   # Public holiday (holiday_rules=[] zones inactive)
   curl -s "http://127.0.0.1:8000/api/ztl/zones?at_time=2026-12-25T09:00:00%2B01:00" | jq '{count, active: [.zones[] | select(.active) | .id]}'
   ```
4. **Verify route avoidance** on a live GraphHopper instance with `/api/roundtrip` across major ZTL corridors (Torino, Milano, Bologna, Bergamo, Verona, Padova) and confirm `0.0 m` intrusion into active polygons unless the origin or destination lies inside the ZTL.
