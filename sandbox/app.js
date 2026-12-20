const PIEMONTE_CENTER = [7.6869, 45.0703]; // Torino

const state = {
  origin: null,
  dest: null,
  nextClickTarget: "origin",
  response: null,
  activePairId: null,
  activeStepLeg: "outbound",
  originMarker: null,
  destMarker: null,
  stepPopup: null,
  mapReady: false,
};

// MapLibre style using free OpenFreeMap vector tiles (with OSM raster fallback)
const OSM_RASTER_STYLE = {
  version: 8,
  sources: {
    osm: {
      type: "raster",
      tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      tileSize: 256,
      attribution: "© OpenStreetMap contributors",
    },
  },
  layers: [{ id: "osm", type: "raster", source: "osm" }],
};

const map = new maplibregl.Map({
  container: "map",
  style: "https://tiles.openfreemap.org/styles/positron",
  center: PIEMONTE_CENTER,
  zoom: 9.2,
});

map.addControl(new maplibregl.NavigationControl(), "bottom-right");

// Fall back cleanly to OSM raster tiles if vector tile style fails to load
let styleFallbackApplied = false;
map.on("error", (e) => {
  if (!styleFallbackApplied && !state.mapReady) {
    styleFallbackApplied = true;
    map.setStyle(OSM_RASTER_STYLE);
  }
});

function initRouteLayers() {
  const empty = { type: "FeatureCollection", features: [] };

  const sources = ["fastest-out", "fastest-ret", "shared", "out-only", "ret-only"];
  for (const id of sources) {
    if (!map.getSource(id)) {
      map.addSource(id, { type: "geojson", data: empty });
    }
  }

  if (!map.getLayer("fastest-out-line")) {
    map.addLayer({
      id: "fastest-out-line",
      type: "line",
      source: "fastest-out",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#6366f1",
        "line-width": 4,
        "line-opacity": 0.65,
        "line-dasharray": [2.2, 1.8],
      },
    });
  }

  if (!map.getLayer("fastest-ret-line")) {
    map.addLayer({
      id: "fastest-ret-line",
      type: "line",
      source: "fastest-ret",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#a855f7",
        "line-width": 3,
        "line-opacity": 0.55,
        "line-dasharray": [1.5, 2.2],
      },
    });
  }

  // White/dark casing under active routes for crisp visibility on light maps
  if (!map.getLayer("shared-casing")) {
    map.addLayer({
      id: "shared-casing",
      type: "line",
      source: "shared",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#064e3b",
        "line-width": 9,
        "line-opacity": 0.85,
      },
    });
  }

  if (!map.getLayer("shared-line")) {
    map.addLayer({
      id: "shared-line",
      type: "line",
      source: "shared",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#10b981",
        "line-width": 5.5,
        "line-opacity": 0.96,
      },
    });
  }

  if (!map.getLayer("out-only-line")) {
    map.addLayer({
      id: "out-only-line",
      type: "line",
      source: "out-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#0284c7",
        "line-width": 4.5,
        "line-opacity": 0.92,
      },
    });
  }

  if (!map.getLayer("ret-only-line")) {
    map.addLayer({
      id: "ret-only-line",
      type: "line",
      source: "ret-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#f59e0b",
        "line-width": 4.5,
        "line-opacity": 0.92,
      },
    });
  }

  state.mapReady = true;
  if (state.response) {
    renderActivePairOnMap();
  }
}

map.on("style.load", initRouteLayers);

// Helpers
const $ = (id) => document.getElementById(id);

function fmtDuration(sec) {
  const mins = Math.round(sec / 60);
  if (mins < 60) return `${mins} min`;
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  return `${h}h ${m}m`;
}

function fmtKm(meters) {
  return `${(meters / 1000).toFixed(1)} km`;
}

function makeMarkerEl(letter, cls) {
  const el = document.createElement("div");
  el.className = `marker-pin ${cls}`;
  el.textContent = letter;
  return el;
}

async function resolveReverseLabel(which, lat, lon) {
  try {
    const res = await fetch(`/api/reverse?lat=${lat.toFixed(6)}&lon=${lon.toFixed(6)}`);
    if (!res.ok) return;
    const data = await res.json();
    const label = data.short_label || data.label;
    if (!label) return;
    // Only apply if endpoint hasn't moved since request started
    const current = which === "origin" ? state.origin : state.dest;
    if (
      current &&
      Math.abs(current.lat - lat) < 1e-5 &&
      Math.abs(current.lon - lon) < 1e-5
    ) {
      current.label = label;
      $(which === "origin" ? "input-origin" : "input-dest").value = label;
    }
  } catch {
    // Keep coordinate fallback silently
  }
}

function setEndpoint(which, lat, lon, label = null) {
  const needsReverse = !label;
  const text = label || `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
  if (which === "origin") {
    state.origin = { lat, lon, label: text };
    $("input-origin").value = text;
    if (!state.originMarker) {
      state.originMarker = new maplibregl.Marker({
        element: makeMarkerEl("A", "marker-a"),
        draggable: true,
      })
        .setLngLat([lon, lat])
        .addTo(map);
      state.originMarker.on("dragend", () => {
        const p = state.originMarker.getLngLat();
        setEndpoint("origin", p.lat, p.lng, null);
        if (state.origin && state.dest) planRoundTrip();
      });
    } else {
      state.originMarker.setLngLat([lon, lat]);
    }
    state.nextClickTarget = "dest";
  } else {
    state.dest = { lat, lon, label: text };
    $("input-dest").value = text;
    if (!state.destMarker) {
      state.destMarker = new maplibregl.Marker({
        element: makeMarkerEl("B", "marker-b"),
        draggable: true,
      })
        .setLngLat([lon, lat])
        .addTo(map);
      state.destMarker.on("dragend", () => {
        const p = state.destMarker.getLngLat();
        setEndpoint("dest", p.lat, p.lng, null);
        if (state.origin && state.dest) planRoundTrip();
      });
    } else {
      state.destMarker.setLngLat([lon, lat]);
    }
    state.nextClickTarget = "origin";
  }

  if (needsReverse) {
    resolveReverseLabel(which, lat, lon);
  }

  $("click-mode-hint").textContent =
    state.nextClickTarget === "origin"
      ? "Next map click sets A (Origin) — or drag markers."
      : "Next map click sets B (Destination) — or drag markers.";
}

map.on("click", (e) => {
  setEndpoint(state.nextClickTarget, e.lngLat.lat, e.lngLat.lng);
  if (state.origin && state.dest) {
    planRoundTrip();
  }
});

// Sliders binding
const SLIDERS = [
  ["sl-highways", "val-highways", (v) => `${Math.round(v * 100)}%`],
  ["sl-backroads", "val-backroads", (v) => `${Math.round(v * 100)}%`],
  ["sl-turns", "val-turns", (v) => `${Math.round(v * 100)}%`],
  ["sl-left", "val-left", (v) => `${Math.round(v * 100)}%`],
  ["sl-roundabouts", "val-roundabouts", (v) => `${Math.round(v * 100)}%`],
  ["sl-symmetry", "val-symmetry", (v) => `${Math.round(v * 100)}%`],
  ["sl-detour", "val-detour", (v) => `+${Math.round(v)}%`],
];

for (const [id, outId, fmt] of SLIDERS) {
  const el = $(id);
  el.addEventListener("input", () => {
    $(outId).textContent = fmt(Number(el.value));
  });
}

function applyWeightPreset(name) {
  const presets = {
    calm: { hw: 0.9, back: 0.8, turns: 0.8, left: 0.85, rb: 0.7, sym: 0.9, detour: 45 },
    balanced: { hw: 0.65, back: 0.65, turns: 0.6, left: 0.7, rb: 0.5, sym: 0.85, detour: 30 },
    fast_sym: { hw: 0.15, back: 0.5, turns: 0.4, left: 0.4, rb: 0.3, sym: 0.95, detour: 20 },
  };
  const p = presets[name];
  if (!p) return;
  $("sl-highways").value = p.hw;
  $("sl-backroads").value = p.back;
  $("sl-turns").value = p.turns;
  $("sl-left").value = p.left;
  $("sl-roundabouts").value = p.rb;
  $("sl-symmetry").value = p.sym;
  $("sl-detour").value = p.detour;
  for (const [id, outId, fmt] of SLIDERS) {
    $(outId).textContent = fmt(Number($(id).value));
  }
  document.querySelectorAll("[data-profile]").forEach((b) => {
    b.classList.toggle("active", b.dataset.profile === name);
  });
  if (state.origin && state.dest) planRoundTrip();
}

document.querySelectorAll("[data-profile]").forEach((btn) => {
  btn.addEventListener("click", () => applyWeightPreset(btn.dataset.profile));
});

const gpsBtn = $("gps-btn");
if (gpsBtn) {
  gpsBtn.addEventListener("click", () => {
    if (!navigator.geolocation) {
      showError("Geolocation is not supported by this browser.");
      return;
    }
    gpsBtn.textContent = "…";
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        gpsBtn.textContent = "◎";
        const { latitude, longitude } = pos.coords;
        setEndpoint("origin", latitude, longitude, null);
        map.flyTo({ center: [longitude, latitude], zoom: 13 });
        if (state.origin && state.dest) planRoundTrip();
      },
      (err) => {
        gpsBtn.textContent = "◎";
        showError(`Could not read GPS location: ${err.message}`);
      },
      { enableHighAccuracy: true, timeout: 8000 }
    );
  });
}

function readPreferences() {
  return {
    avoid_highways: Number($("sl-highways").value),
    avoid_backroads: Number($("sl-backroads").value),
    avoid_turns: Number($("sl-turns").value),
    avoid_left_turns: Number($("sl-left").value),
    avoid_roundabouts: Number($("sl-roundabouts").value),
    symmetry_strength: Number($("sl-symmetry").value),
    max_detour_pct: Number($("sl-detour").value),
    corridor_radius_m: 80.0,
  };
}

// Autocomplete search (Photon-first with proximity bias + keyboard navigation)
function wireAutocomplete(inputId, dropdownId, which) {
  const input = $(inputId);
  const dropdown = $(dropdownId);
  let timer = null;
  let items = [];
  let activeIdx = -1;

  function selectItem(item) {
    dropdown.classList.add("hidden");
    items = [];
    activeIdx = -1;
    setEndpoint(which, item.lat, item.lon, item.short_label || item.label);
    if (state.origin && state.dest) {
      planRoundTrip();
    } else {
      map.flyTo({ center: [item.lon, item.lat], zoom: 12 });
    }
  }

  function renderDropdown() {
    dropdown.innerHTML = "";
    if (!items.length) {
      dropdown.classList.add("hidden");
      return;
    }
    items.forEach((item, idx) => {
      const div = document.createElement("div");
      div.className = `autocomplete-item ${idx === activeIdx ? "active" : ""}`;
      const title = escapeHtml(item.title || item.label);
      const sub = item.subtitle ? `<div class="ac-sub">${escapeHtml(item.subtitle)}</div>` : "";
      div.innerHTML = `<div class="ac-title">${title}</div>${sub}`;
      div.addEventListener("mousedown", (e) => {
        e.preventDefault();
        selectItem(item);
      });
      dropdown.appendChild(div);
    });
    dropdown.classList.remove("hidden");
  }

  input.addEventListener("keydown", (e) => {
    if (dropdown.classList.contains("hidden") || !items.length) return;
    if (e.key === "ArrowDown") {
      e.preventDefault();
      activeIdx = (activeIdx + 1) % items.length;
      renderDropdown();
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      activeIdx = (activeIdx - 1 + items.length) % items.length;
      renderDropdown();
    } else if (e.key === "Enter") {
      e.preventDefault();
      selectItem(items[activeIdx >= 0 ? activeIdx : 0]);
    } else if (e.key === "Escape") {
      dropdown.classList.add("hidden");
    }
  });

  input.addEventListener("input", () => {
    clearTimeout(timer);
    const q = input.value.trim();
    if (q.length < 2) {
      items = [];
      activeIdx = -1;
      dropdown.classList.add("hidden");
      return;
    }
    timer = setTimeout(async () => {
      try {
        const center = map.getCenter();
        const qs = new URLSearchParams({
          q,
          lat: center.lat.toFixed(4),
          lon: center.lng.toFixed(4),
        });
        const res = await fetch(`/api/geocode?${qs.toString()}`);
        if (!res.ok) return;
        items = await res.json();
        activeIdx = -1;
        renderDropdown();
      } catch {
        dropdown.classList.add("hidden");
      }
    }, 260);
  });

  document.addEventListener("click", (e) => {
    if (!input.contains(e.target) && !dropdown.contains(e.target)) {
      dropdown.classList.add("hidden");
    }
  });
}

wireAutocomplete("input-origin", "results-origin", "origin");
wireAutocomplete("input-dest", "results-dest", "dest");

$("swap-btn").addEventListener("click", () => {
  if (!state.origin || !state.dest) return;
  const o = { ...state.origin };
  const d = { ...state.dest };
  setEndpoint("origin", d.lat, d.lon, d.label);
  setEndpoint("dest", o.lat, o.lon, o.label);
  planRoundTrip();
});

$("plan-btn").addEventListener("click", () => planRoundTrip());

$("toggle-fastest").addEventListener("change", (e) => {
  const vis = e.target.checked ? "visible" : "none";
  if (map.getLayer("fastest-out-line")) map.setLayoutProperty("fastest-out-line", "visibility", vis);
  if (map.getLayer("fastest-ret-line")) map.setLayoutProperty("fastest-ret-line", "visibility", vis);
});

// Core solver call
async function planRoundTrip() {
  if (!state.origin || !state.dest) {
    showError("Please pick both Origin (A) and Destination (B) first.");
    return;
  }
  hideError();
  const btn = $("plan-btn");
  btn.disabled = true;
  btn.textContent = "Solving A ↔ B round trip…";

  try {
    const prefs = readPreferences();
    const qs = new URLSearchParams({
      origin_lat: String(state.origin.lat),
      origin_lon: String(state.origin.lon),
      dest_lat: String(state.dest.lat),
      dest_lon: String(state.dest.lon),
      avoid_highways: String(prefs.avoid_highways),
      avoid_backroads: String(prefs.avoid_backroads),
      avoid_turns: String(prefs.avoid_turns),
      avoid_left_turns: String(prefs.avoid_left_turns),
      avoid_roundabouts: String(prefs.avoid_roundabouts),
      symmetry_strength: String(prefs.symmetry_strength),
      max_detour_pct: String(prefs.max_detour_pct),
      corridor_radius_m: String(prefs.corridor_radius_m),
      include_alternatives: "true",
    });
    const res = await fetch(`/api/roundtrip?${qs.toString()}`);

    if (!res.ok) {
      const err = await res.json().catch(() => ({ detail: res.statusText }));
      throw new Error(err.detail || `HTTP ${res.status}`);
    }

    state.response = await res.json();
    state.activePairId = state.response.recommended.id;
    renderResults();
  } catch (err) {
    showError(err.message);
  } finally {
    btn.disabled = false;
    btn.textContent = "Plan Simple Round Trip";
  }
}

function getAllPairs() {
  if (!state.response) return [];
  const list = [
    { ...state.response.recommended, tabTitle: "Recommended" },
    ...state.response.alternatives.map((p, idx) => ({ ...p, tabTitle: `Alt #${idx + 1}` })),
  ];
  if (state.response.recommended.id !== state.response.fastest_baseline.id) {
    list.push({ ...state.response.fastest_baseline, tabTitle: "Fastest" });
  }
  return list;
}

function getActivePair() {
  const all = getAllPairs();
  return all.find((p) => p.id === state.activePairId) || all[0];
}

function renderResults() {
  const resp = state.response;
  if (!resp) return;
  $("results-section").classList.remove("hidden");
  $("compute-meta").textContent = `${resp.evaluated_pairs} pairs · ${resp.compute_time_ms} ms`;

  // Tabs
  const tabsEl = $("pair-tabs");
  tabsEl.innerHTML = "";
  for (const pair of getAllPairs()) {
    const btn = document.createElement("button");
    btn.className = `pair-tab ${pair.id === state.activePairId ? "active" : ""}`;
    btn.innerHTML = `
      <span class="pair-tab-title">${pair.tabTitle}</span>
      <span class="pair-tab-sub">Score ${pair.combined_score} · ${pair.symmetry.spatial_overlap_pct}% sym</span>
    `;
    btn.addEventListener("click", () => {
      state.activePairId = pair.id;
      renderResults();
    });
    tabsEl.appendChild(btn);
  }

  const active = getActivePair();
  const fast = resp.fastest_baseline;

  // KPI cards
  const overheadSign = active.time_overhead_vs_fastest_pct >= 0 ? "+" : "";
  const extraMin = Math.round((active.total_duration_s - fast.total_duration_s) / 60);
  const extraStr =
    extraMin === 0 ? "Same as fastest" : `${extraMin > 0 ? "+" : ""}${extraMin} min (${overheadSign}${active.time_overhead_vs_fastest_pct}%)`;

  $("kpi-grid").innerHTML = `
    <div class="kpi-card">
      <div class="kpi-label">Simplicity</div>
      <div class="kpi-value" style="color:#34d399">${active.avg_simplicity_score}</div>
      <div class="kpi-sub">vs ${fast.avg_simplicity_score} fastest</div>
    </div>
    <div class="kpi-card">
      <div class="kpi-label">A ↔ B Match</div>
      <div class="kpi-value" style="color:#38bdf8">${active.symmetry.spatial_overlap_pct}%</div>
      <div class="kpi-sub">vs ${fast.symmetry.spatial_overlap_pct}% fastest</div>
    </div>
    <div class="kpi-card">
      <div class="kpi-label">Round Trip</div>
      <div class="kpi-value">${fmtDuration(active.total_duration_s)}</div>
      <div class="kpi-sub">${extraStr}</div>
    </div>
  `;

  // Side-by-side table
  const aOut = active.outbound.metrics;
  const aRet = active.return_leg.metrics;
  const fOut = fast.outbound.metrics;
  const fRet = fast.return_leg.metrics;

  const cmp = (val, ref, lowerBetter = true) => {
    if (val === ref) return "";
    const better = lowerBetter ? val < ref : val > ref;
    return better ? "good" : "warn";
  };

  const aTurns = aOut.total_turns + aRet.total_turns;
  const fTurns = fOut.total_turns + fRet.total_turns;
  const aLeft = aOut.left_turns + aRet.left_turns;
  const fLeft = fOut.left_turns + fRet.left_turns;
  const aRb = aOut.roundabouts + aRet.roundabouts;
  const fRb = fOut.roundabouts + fRet.roundabouts;
  const aHw = ((aOut.highway_pct + aRet.highway_pct) / 2).toFixed(0);
  const fHw = ((fOut.highway_pct + fRet.highway_pct) / 2).toFixed(0);
  const aMain = ((aOut.main_road_pct + aRet.main_road_pct) / 2).toFixed(0);
  const fMain = ((fOut.main_road_pct + fRet.main_road_pct) / 2).toFixed(0);
  const aBack = ((aOut.backroad_pct + aRet.backroad_pct) / 2).toFixed(0);
  const fBack = ((fOut.backroad_pct + fRet.backroad_pct) / 2).toFixed(0);

  $("comparison-table").innerHTML = `
    <table>
      <thead>
        <tr>
          <th>Metric (A → B + B → A)</th>
          <th>Selected</th>
          <th>Fastest</th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <td>Total distance</td>
          <td>${fmtKm(active.total_distance_m)}</td>
          <td>${fmtKm(fast.total_distance_m)}</td>
        </tr>
        <tr>
          <td>Total turns</td>
          <td class="${cmp(aTurns, fTurns, true)}">${aTurns} (${aOut.total_turns}/${aRet.total_turns})</td>
          <td>${fTurns} (${fOut.total_turns}/${fRet.total_turns})</td>
        </tr>
        <tr>
          <td>Left turns</td>
          <td class="${cmp(aLeft, fLeft, true)}">${aLeft}</td>
          <td>${fLeft}</td>
        </tr>
        <tr>
          <td>Roundabouts</td>
          <td class="${cmp(aRb, fRb, true)}">${aRb}</td>
          <td>${fRb}</td>
        </tr>
        <tr>
          <td>Highways / Autostrade</td>
          <td class="${cmp(Number(aHw), Number(fHw), true)}">${aHw}%</td>
          <td>${fHw}%</td>
        </tr>
        <tr>
          <td>Clear main roads (SS/SP)</td>
          <td class="${cmp(Number(aMain), Number(fMain), false)}">${aMain}%</td>
          <td>${fMain}%</td>
        </tr>
        <tr>
          <td>Backroads / residential</td>
          <td class="${cmp(Number(aBack), Number(fBack), true)}">${aBack}%</td>
          <td>${fBack}%</td>
        </tr>
        <tr>
          <td>Corridor symmetry</td>
          <td class="${cmp(active.symmetry.spatial_overlap_pct, fast.symmetry.spatial_overlap_pct, false)}">${active.symmetry.spatial_overlap_pct}%</td>
          <td>${fast.symmetry.spatial_overlap_pct}%</td>
        </tr>
      </tbody>
    </table>
  `;

  // Shared roads
  const roads = active.symmetry.shared_roads || [];
  $("shared-roads-box").innerHTML = roads.length
    ? `<strong>Shared roads both ways:</strong><br/>${roads
        .slice(0, 8)
        .map((r) => `<span class="road-pill">${escapeHtml(r)}</span>`)
        .join("")}`
    : `<span>Corridor overlap: ${active.symmetry.outbound_in_return_pct}% outbound · ${active.symmetry.return_in_outbound_pct}% return</span>`;

  renderManeuvers(active);
  renderActivePairOnMap();
}

function renderManeuvers(pair) {
  const leg = state.activeStepLeg === "outbound" ? pair.outbound : pair.return_leg;
  const list = $("maneuvers-list");
  list.innerHTML = "";

  for (const step of leg.instructions) {
    const li = document.createElement("li");
    li.innerHTML = `${escapeHtml(step.text)} <span class="step-dist">${fmtKm(step.distance_m)}</span>`;
    if (step.lat != null && step.lon != null) {
      li.addEventListener("click", () => {
        map.flyTo({ center: [step.lon, step.lat], zoom: 14.5 });
        if (state.stepPopup) state.stepPopup.remove();
        state.stepPopup = new maplibregl.Popup({ closeOnClick: true })
          .setLngLat([step.lon, step.lat])
          .setHTML(`<div style="color:#0f172a;font-size:12px;font-weight:600">${escapeHtml(step.text)}</div>`)
          .addTo(map);
      });
    }
    list.appendChild(li);
  }
}

$("tab-out-steps").addEventListener("click", () => {
  state.activeStepLeg = "outbound";
  $("tab-out-steps").classList.add("active");
  $("tab-ret-steps").classList.remove("active");
  if (state.response) renderManeuvers(getActivePair());
});

$("tab-ret-steps").addEventListener("click", () => {
  state.activeStepLeg = "return";
  $("tab-ret-steps").classList.add("active");
  $("tab-out-steps").classList.remove("active");
  if (state.response) renderManeuvers(getActivePair());
});

function renderActivePairOnMap() {
  if (!state.mapReady || !state.response) return;
  const active = getActivePair();
  const fast = state.response.fastest_baseline;

  map.getSource("shared").setData({ type: "Feature", geometry: active.shared_geometry, properties: {} });
  map.getSource("out-only").setData({ type: "Feature", geometry: active.outbound_only_geometry, properties: {} });
  map.getSource("ret-only").setData({ type: "Feature", geometry: active.return_only_geometry, properties: {} });
  map.getSource("fastest-out").setData({ type: "Feature", geometry: fast.outbound.geometry, properties: {} });
  map.getSource("fastest-ret").setData({ type: "Feature", geometry: fast.return_leg.geometry, properties: {} });

  // Fit bounds to all active + baseline coordinates
  const bounds = new maplibregl.LngLatBounds();
  for (const geom of [
    active.outbound.geometry,
    active.return_leg.geometry,
    fast.outbound.geometry,
  ]) {
    for (const coord of geom.coordinates || []) {
      bounds.extend(coord);
    }
  }
  if (!bounds.isEmpty()) {
    map.fitBounds(bounds, { padding: 70, maxZoom: 14, duration: 600 });
  }
}

function showError(msg) {
  const el = $("error-banner");
  el.textContent = msg;
  el.classList.remove("hidden");
}

function hideError() {
  $("error-banner").classList.add("hidden");
}

function escapeHtml(str) {
  return String(str)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

// Bootstrap: check engine health + load Piemonte presets
async function bootstrap() {
  const pill = $("status-pill");
  try {
    const [healthRes, presetsRes] = await Promise.all([
      fetch("/api/health"),
      fetch("/api/presets"),
    ]);

    const health = await healthRes.json();
    if (health.graphhopper === "ready") {
      pill.textContent = `GH ${health.version || "11"} ready`;
      pill.className = "pill pill-ready";
    } else {
      pill.textContent = "Engine starting…";
      pill.className = "pill pill-error";
    }

    const presets = await presetsRes.json();
    const container = $("presets-list");
    for (const p of presets) {
      const btn = document.createElement("button");
      btn.className = "preset-chip";
      btn.title = p.description;
      btn.textContent = p.name;
      btn.addEventListener("click", () => {
        setEndpoint("origin", p.origin.lat, p.origin.lon, p.origin.label);
        setEndpoint("dest", p.destination.lat, p.destination.lon, p.destination.label);
        planRoundTrip();
      });
      container.appendChild(btn);
    }
  } catch (err) {
    pill.textContent = "Backend offline";
    pill.className = "pill pill-error";
  }
}

bootstrap();
