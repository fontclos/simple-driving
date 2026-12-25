const PIEMONTE_CENTER = [7.6869, 45.0703]; // Torino

const MAP_STYLES = {
  bright: "https://tiles.openfreemap.org/styles/liberty",
  clean: "https://tiles.openfreemap.org/styles/positron",
};

const OSM_RASTER_FALLBACK = {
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

const state = {
  origin: null,
  dest: null,
  nextClickTarget: "origin",
  response: null,
  activePairId: null,
  activeStepLeg: "outbound",
  originMarker: null,
  destMarker: null,
  calloutMarkers: [],
  stepPopup: null,
  mapReady: false,
  initialStyleLoaded: false,
  mapStyleKey: "bright",
  presets: [],
  inflightAbort: null,
};

const $ = (id) => document.getElementById(id);

const map = new maplibregl.Map({
  container: "map",
  style: MAP_STYLES.bright,
  center: PIEMONTE_CENTER,
  zoom: 9.4,
  attributionControl: false,
});

map.addControl(new maplibregl.AttributionControl({ compact: true }), "bottom-right");

// Only fall back to raster tiles if the very first style load fails — never during a user style switch!
let styleFallbackApplied = false;
map.on("error", () => {
  if (!styleFallbackApplied && !state.initialStyleLoaded) {
    styleFallbackApplied = true;
    map.setStyle(OSM_RASTER_FALLBACK);
  }
});

let mapLayerClickBound = false;

function initRouteLayers() {
  const empty = { type: "FeatureCollection", features: [] };
  const sources = ["fastest-out", "fastest-ret", "shared", "out-only", "ret-only"];
  for (const id of sources) {
    if (!map.getSource(id)) {
      map.addSource(id, { type: "geojson", data: empty });
    }
  }

  // Fastest baseline route (Google Maps cool gray with darker casing)
  if (!map.getLayer("fastest-out-casing")) {
    map.addLayer({
      id: "fastest-out-casing",
      type: "line",
      source: "fastest-out",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#70757a", "line-width": 7, "line-opacity": 0.6 },
    });
  }
  if (!map.getLayer("fastest-out-line")) {
    map.addLayer({
      id: "fastest-out-line",
      type: "line",
      source: "fastest-out",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#bdc1c6", "line-width": 4.2, "line-opacity": 0.92 },
    });
  }
  if (!map.getLayer("fastest-ret-line")) {
    map.addLayer({
      id: "fastest-ret-line",
      type: "line",
      source: "fastest-ret",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: {
        "line-color": "#9aa0a6",
        "line-width": 3,
        "line-opacity": 0.85,
        "line-dasharray": [2, 1.5],
      },
    });
  }

  // Active Shared A <-> B Corridor (Google Maps Blue + darker blue border)
  if (!map.getLayer("shared-casing")) {
    map.addLayer({
      id: "shared-casing",
      type: "line",
      source: "shared",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#1557b0", "line-width": 9.5, "line-opacity": 0.95 },
    });
  }
  if (!map.getLayer("shared-line")) {
    map.addLayer({
      id: "shared-line",
      type: "line",
      source: "shared",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#4285f4", "line-width": 6, "line-opacity": 1 },
    });
  }

  // Outbound-only divergence (Teal)
  if (!map.getLayer("out-only-casing")) {
    map.addLayer({
      id: "out-only-casing",
      type: "line",
      source: "out-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#004d40", "line-width": 7.5, "line-opacity": 0.9 },
    });
  }
  if (!map.getLayer("out-only-line")) {
    map.addLayer({
      id: "out-only-line",
      type: "line",
      source: "out-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#00897b", "line-width": 4.8, "line-opacity": 0.98 },
    });
  }

  // Return-only divergence (Amber)
  if (!map.getLayer("ret-only-casing")) {
    map.addLayer({
      id: "ret-only-casing",
      type: "line",
      source: "ret-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#8c4a00", "line-width": 7.5, "line-opacity": 0.9 },
    });
  }
  if (!map.getLayer("ret-only-line")) {
    map.addLayer({
      id: "ret-only-line",
      type: "line",
      source: "ret-only",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#f29900", "line-width": 4.8, "line-opacity": 0.98 },
    });
  }

  if (!mapLayerClickBound) {
    mapLayerClickBound = true;
    for (const lid of ["fastest-out-line", "fastest-out-casing"]) {
      map.on("click", lid, () => {
        if (state.response) {
          closeStepPopup();
          state.activePairId = state.response.fastest_baseline.id;
          renderResults(false);
        }
      });
      map.on("mouseenter", lid, () => { map.getCanvas().style.cursor = "pointer"; });
      map.on("mouseleave", lid, () => { map.getCanvas().style.cursor = ""; });
    }
  }

  state.initialStyleLoaded = true;
  state.mapReady = true;
  applyFastestVisibility();
  if (state.response) {
    renderActivePairOnMap(false);
  }
}

map.on("style.load", initRouteLayers);

// Formatters (consistent minute arithmetic so leg splits always sum to displayed round-trip total)
function fmtMins(mins) {
  const m = Math.max(1, Math.round(mins));
  if (m < 60) return `${m} min`;
  const h = Math.floor(m / 60);
  const rem = m % 60;
  return rem ? `${h} hr ${rem} min` : `${h} hr`;
}

function getPairTimeLabels(pair) {
  const isLive = pair.live_outbound_s != null && pair.live_return_s != null;
  const outS = isLive ? pair.live_outbound_s : pair.outbound.metrics.duration_s;
  const retS = isLive ? pair.live_return_s : pair.return_leg.metrics.duration_s;
  const outMin = Math.max(1, Math.round(outS / 60));
  const retMin = Math.max(1, Math.round(retS / 60));
  const totalMins = outMin + retMin;
  const totalTxt = fmtMins(totalMins);
  const splitTxt = outMin === retMin ? `${fmtMins(outMin)} each way` : `${outMin}m out · ${retMin}m back`;
  return { totalTxt, splitTxt, outMin, retMin, totalMins, isLive, congestion: pair.live_congestion || null };
}

function timeColorClass(pair, isRec, t) {
  if (t.isLive && t.congestion === "heavy") return "rc-time-heavy";
  if (t.isLive && t.congestion === "moderate") return "rc-time-moderate";
  return isRec ? "rc-time-simple" : "";
}

function fmtKm(meters) {
  if (meters < 1000) return `${Math.round(meters / 10) * 10} m`;
  return `${(meters / 1000).toFixed(1)} km`;
}

function escapeHtml(str) {
  return String(str)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

function closeStepPopup() {
  if (state.stepPopup) {
    state.stepPopup.remove();
    state.stepPopup = null;
  }
}

function makeOriginPinEl() {
  const el = document.createElement("div");
  el.className = "gmap-origin-pin";
  return el;
}

function makeDestPinEl() {
  const el = document.createElement("div");
  el.className = "gmap-dest-pin";
  el.innerHTML = `<svg viewBox="0 0 28 38" width="28" height="38">
    <path d="M14 1C6.82 1 1 6.82 1 14c0 9.75 13 23 13 23s13-13.25 13-23C27 6.82 21.18 1 14 1z" fill="#EA4335" stroke="#B31412" stroke-width="1.5"/>
    <circle cx="14" cy="14" r="5" fill="#9A100E"/>
  </svg>`;
  return el;
}

// Reverse Geocoding
async function resolveReverseLabel(which, lat, lon) {
  try {
    const res = await fetch(`/api/reverse?lat=${lat.toFixed(6)}&lon=${lon.toFixed(6)}`);
    if (!res.ok) return;
    const data = await res.json();
    const label = data.short_label || data.label;
    if (!label) return;
    const current = which === "origin" ? state.origin : state.dest;
    if (current && Math.abs(current.lat - lat) < 1e-5 && Math.abs(current.lon - lon) < 1e-5) {
      current.label = label;
      $(which === "origin" ? "input-origin" : "input-dest").value = label;
    }
  } catch {
    // Keep coordinate fallback
  }
}

function syncClearButtons() {
  $("clear-origin").classList.toggle("hidden", !$("input-origin").value.trim());
  $("clear-dest").classList.toggle("hidden", !$("input-dest").value.trim());
}

function updateClickHint() {
  if (state.origin && state.dest) {
    $("click-mode-hint").textContent = "Drag pins to adjust, or click map to change";
  } else if (state.nextClickTarget === "origin") {
    $("click-mode-hint").textContent = "Click map to set A (start)";
  } else {
    $("click-mode-hint").textContent = "Click map to set B (destination)";
  }
}

function clearMapRoutes() {
  if (state.inflightAbort) {
    state.inflightAbort.abort();
    state.inflightAbort = null;
  }
  state.response = null;
  state.activePairId = null;
  clearCallouts();
  closeStepPopup();
  const empty = { type: "FeatureCollection", features: [] };
  if (state.mapReady) {
    for (const id of ["fastest-out", "fastest-ret", "shared", "out-only", "ret-only"]) {
      const src = map.getSource(id);
      if (src) src.setData(empty);
    }
  }
  document.body.classList.remove("has-route");
  $("results-section").classList.add("hidden");
  $("mobile-peek-card").classList.add("hidden");
  $("mobile-peek-card").innerHTML = "";
  if ($("traffic-strip")) {
    $("traffic-strip").classList.add("hidden");
    $("traffic-strip").innerHTML = "";
  }
  $("corridor-legend").classList.add("hidden");
  $("empty-state").classList.remove("hidden");
  $("sheet-body").classList.add("is-empty");
  $("sheet-body").classList.remove("expanded");
  syncMobileControlOffsets();
}

function setEndpoint(which, lat, lon, label = null) {
  const needsReverse = !label;
  const text = label || `${lat.toFixed(4)}, ${lon.toFixed(4)}`;

  if (which === "origin") {
    state.origin = { lat, lon, label: text };
    $("input-origin").value = text;
    if (!state.originMarker) {
      state.originMarker = new maplibregl.Marker({ element: makeOriginPinEl(), draggable: true })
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
      state.destMarker = new maplibregl.Marker({ element: makeDestPinEl(), draggable: true, anchor: "bottom" })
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

  syncClearButtons();
  updateClickHint();
  if (needsReverse) resolveReverseLabel(which, lat, lon);
}

function clearEndpoint(which) {
  if (which === "origin") {
    state.origin = null;
    $("input-origin").value = "";
    if (state.originMarker) { state.originMarker.remove(); state.originMarker = null; }
    state.nextClickTarget = "origin";
  } else {
    state.dest = null;
    $("input-dest").value = "";
    if (state.destMarker) { state.destMarker.remove(); state.destMarker = null; }
    state.nextClickTarget = "dest";
  }
  clearMapRoutes();
  syncClearButtons();
  updateClickHint();
  $(which === "origin" ? "input-origin" : "input-dest").focus();
}

$("clear-origin").addEventListener("click", () => clearEndpoint("origin"));
$("clear-dest").addEventListener("click", () => clearEndpoint("dest"));

map.on("click", (e) => {
  const hits = map.queryRenderedFeatures(e.point, {
    layers: ["fastest-out-line", "fastest-out-casing"].filter((l) => map.getLayer(l)),
  });
  if (hits.length) return;
  setEndpoint(state.nextClickTarget, e.lngLat.lat, e.lngLat.lng);
  if (state.origin && state.dest) planRoundTrip();
});

// GPS Geolocation
function useMyLocation(target = "origin") {
  if (!navigator.geolocation) {
    showError("Location is not supported by this browser.");
    return;
  }
  navigator.geolocation.getCurrentPosition(
    (pos) => {
      const { latitude, longitude } = pos.coords;
      setEndpoint(target, latitude, longitude, null);
      map.flyTo({ center: [longitude, latitude], zoom: 13 });
      if (state.origin && state.dest) planRoundTrip();
    },
    (err) => showError(`Couldn't get location: ${err.message}`),
    { enableHighAccuracy: true, timeout: 8000 }
  );
}

$("gps-fab").addEventListener("click", () => useMyLocation("origin"));

// Map Zoom & Layers (preserves active routes & callouts cleanly)
$("zoom-in").addEventListener("click", () => map.zoomIn({ duration: 250 }));
$("zoom-out").addEventListener("click", () => map.zoomOut({ duration: 250 }));

$("layers-btn").addEventListener("click", () => {
  state.mapStyleKey = state.mapStyleKey === "bright" ? "clean" : "bright";
  $("layers-label").textContent = state.mapStyleKey === "bright" ? "Clean" : "Default";
  state.mapReady = false;
  // Disable style diffing so MapLibre performs a full reload and always emits style.load
  map.setStyle(MAP_STYLES[state.mapStyleKey], { diff: false });
});

// Desktop panel collapse
$("collapse-btn").addEventListener("click", () => {
  $("panel").classList.toggle("collapsed");
  setTimeout(() => {
    map.resize();
    if (state.response) fitActiveRoute();
  }, 260);
});

// Mobile bottom sheet toggle + swipe gesture
function setMobileSheetExpanded(expanded) {
  const sheet = $("sheet-body");
  if (sheet.classList.contains("is-empty")) return;
  sheet.classList.toggle("expanded", expanded);
  const full = sheet.querySelector(".sheet-full-content");
  if (expanded && full) full.scrollTop = 0;
}

$("sheet-handle").addEventListener("click", () => {
  setMobileSheetExpanded(!$("sheet-body").classList.contains("expanded"));
});
$("mobile-collapse-btn").addEventListener("click", () => setMobileSheetExpanded(false));

let touchStartY = null;
$("sheet-pinned-top").addEventListener("touchstart", (e) => {
  touchStartY = e.touches[0].clientY;
}, { passive: true });
$("sheet-pinned-top").addEventListener("touchend", (e) => {
  if (touchStartY == null) return;
  const dy = e.changedTouches[0].clientY - touchStartY;
  if (dy < -25) setMobileSheetExpanded(true);
  else if (dy > 25) setMobileSheetExpanded(false);
  touchStartY = null;
}, { passive: true });

function syncMobileControlOffsets() {
  if (window.innerWidth > 768) {
    document.querySelector(".map-bottom-left").style.bottom = "";
    document.querySelector(".map-bottom-right").style.bottom = "";
    return;
  }
  const empty = $("sheet-body").classList.contains("is-empty");
  // Cleared cleanly above the compact MapLibre attribution bar in both states
  const offset = empty ? "134px" : "202px";
  document.querySelector(".map-bottom-left").style.bottom = offset;
  document.querySelector(".map-bottom-right").style.bottom = offset;
}

// Options modal dialog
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
  $(id).addEventListener("input", () => {
    $(outId).textContent = fmt(Number($(id).value));
    // Clear preset pill active state when user customizes sliders manually
    document.querySelectorAll(".mode-pill").forEach((b) => b.classList.remove("active"));
  });
}

function openOptionsModal() {
  $("options-modal").classList.remove("hidden");
  $("toggle-options").setAttribute("aria-expanded", "true");
}

function closeOptionsModal() {
  $("options-modal").classList.add("hidden");
  $("toggle-options").setAttribute("aria-expanded", "false");
}

$("toggle-options").addEventListener("click", openOptionsModal);
$("close-options-btn").addEventListener("click", closeOptionsModal);
$("options-modal").addEventListener("click", (e) => {
  if (e.target === $("options-modal")) closeOptionsModal();
});
$("apply-options-btn").addEventListener("click", () => {
  closeOptionsModal();
  if (state.origin && state.dest) planRoundTrip();
});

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
  document.querySelectorAll(".mode-pill").forEach((b) => {
    b.classList.toggle("active", b.dataset.profile === name);
  });
  if (state.origin && state.dest) planRoundTrip();
}

document.querySelectorAll(".mode-pill").forEach((btn) => {
  btn.addEventListener("click", () => applyWeightPreset(btn.dataset.profile));
});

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

function applyFastestVisibility() {
  const show = $("toggle-fastest").checked;
  const vis = show ? "visible" : "none";
  for (const lid of ["fastest-out-casing", "fastest-out-line", "fastest-ret-line"]) {
    if (map.getLayer(lid)) map.setLayoutProperty(lid, "visibility", vis);
  }
}

$("toggle-fastest").addEventListener("change", () => {
  applyFastestVisibility();
  renderCallouts();
});

// Autocomplete with instant Enter resolution + ARIA listbox/option semantics
function wireAutocomplete(inputId, dropdownId, which) {
  const input = $(inputId);
  const dropdown = $(dropdownId);
  let timer = null;
  let items = [];
  let activeIdx = -1;

  function selectItem(item) {
    clearTimeout(timer);
    dropdown.classList.add("hidden");
    items = [];
    activeIdx = -1;
    if (item._gps) {
      useMyLocation(which);
      return;
    }
    setEndpoint(which, item.lat, item.lon, item.short_label || item.label);
    if (state.origin && state.dest) {
      planRoundTrip();
    } else {
      map.flyTo({ center: [item.lon, item.lat], zoom: 12 });
    }
  }

  async function fetchSuggestions(q) {
    const c = map.getCenter();
    const qs = new URLSearchParams({ q, lat: c.lat.toFixed(4), lon: c.lng.toFixed(4) });
    const res = await fetch(`/api/geocode?${qs.toString()}`);
    if (!res.ok) return [];
    return await res.json();
  }

  function renderDropdown() {
    dropdown.innerHTML = "";
    if (!items.length) {
      dropdown.classList.add("hidden");
      return;
    }
    items.forEach((item, idx) => {
      const div = document.createElement("div");
      const isActive = idx === activeIdx;
      div.className = `autocomplete-item ${isActive ? "active" : ""}`;
      div.setAttribute("role", "option");
      div.setAttribute("aria-selected", String(isActive));
      const iconSvg = item._gps
        ? `<span class="ac-icon ac-icon-gps"><svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm8.94 3A8.994 8.994 0 0 0 13 3.06V1h-2v2.06A8.994 8.994 0 0 0 3.06 11H1v2h2.06A8.994 8.994 0 0 0 11 20.94V23h2v-2.06A8.994 8.994 0 0 0 20.94 13H23v-2h-2.06z"/></svg></span>`
        : `<span class="ac-icon"><svg viewBox="0 0 24 24" width="17" height="17" fill="currentColor"><path d="M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5z"/></svg></span>`;
      const sub = item.subtitle ? `<div class="ac-sub">${escapeHtml(item.subtitle)}</div>` : "";
      div.innerHTML = `${iconSvg}<div class="ac-text"><div class="ac-title">${escapeHtml(item.title || item.label)}</div>${sub}</div>`;
      div.addEventListener("mousedown", (e) => {
        e.preventDefault();
        selectItem(item);
      });
      dropdown.appendChild(div);
    });
    dropdown.classList.remove("hidden");
  }

  input.addEventListener("focus", () => {
    if (!input.value.trim() && which === "origin") {
      items = [{ _gps: true, title: "Your location", subtitle: "Use GPS for starting point" }];
      activeIdx = -1;
      renderDropdown();
    }
  });

  input.addEventListener("keydown", async (e) => {
    if (e.key === "Escape") {
      dropdown.classList.add("hidden");
      return;
    }
    if (!dropdown.classList.contains("hidden") && items.length) {
      if (e.key === "ArrowDown") {
        e.preventDefault();
        activeIdx = (activeIdx + 1) % items.length;
        renderDropdown();
        return;
      }
      if (e.key === "ArrowUp") {
        e.preventDefault();
        activeIdx = (activeIdx - 1 + items.length) % items.length;
        renderDropdown();
        return;
      }
      if (e.key === "Enter") {
        e.preventDefault();
        selectItem(items[activeIdx >= 0 ? activeIdx : 0]);
        return;
      }
    }
    // Immediate Enter support even before debounce resolves
    if (e.key === "Enter") {
      const q = input.value.trim();
      if (q.length >= 2) {
        e.preventDefault();
        clearTimeout(timer);
        try {
          const found = await fetchSuggestions(q);
          if (found.length) {
            selectItem(found[0]);
          } else {
            showError(`No Piemonte address found for "${q}".`);
          }
        } catch {
          showError("Address search failed — try again or click the map.");
        }
      }
    }
  });

  input.addEventListener("input", () => {
    syncClearButtons();
    clearTimeout(timer);
    const q = input.value.trim();
    if (q.length < 2) {
      items = which === "origin" && !q ? [{ _gps: true, title: "Your location", subtitle: "Use GPS for starting point" }] : [];
      activeIdx = -1;
      renderDropdown();
      return;
    }
    timer = setTimeout(async () => {
      try {
        items = await fetchSuggestions(q);
        activeIdx = -1;
        renderDropdown();
      } catch {
        dropdown.classList.add("hidden");
      }
    }, 240);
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

// Core Round-Trip Solver (with AbortController to prevent stale race overwrites)
async function planRoundTrip() {
  if (!state.origin || !state.dest) {
    showError("Choose both a starting point (A) and destination (B).");
    return;
  }
  if (state.inflightAbort) {
    state.inflightAbort.abort();
  }
  const controller = new AbortController();
  state.inflightAbort = controller;

  hideError();
  closeOptionsModal();
  closeStepPopup();
  $("empty-state").classList.add("hidden");
  $("results-section").classList.add("hidden");
  $("mobile-peek-card").classList.add("hidden");
  $("loading-state").classList.remove("hidden");
  $("sheet-body").classList.remove("is-empty", "expanded");
  syncMobileControlOffsets();
  $("plan-btn").disabled = true;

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
      include_traffic: "true",
    });
    const res = await fetch(`/api/roundtrip?${qs.toString()}`, { signal: controller.signal });
    if (res.status === 401 && state.authRequired) {
      showAuthGate("Your session expired — please sign in again.");
      return;
    }
    if (!res.ok) {
      const err = await res.json().catch(() => ({ detail: res.statusText }));
      throw new Error(err.detail || `HTTP ${res.status}`);
    }
    state.response = await res.json();
    state.activePairId = state.response.recommended.id;
    renderResults(true);
  } catch (err) {
    if (err.name === "AbortError") return;
    const isOffline = !navigator.onLine || err instanceof TypeError;
    showError(
      isOffline
        ? "No network connection — live traffic and routing require internet access."
        : err.message
    );
    if (!state.response) {
      $("empty-state").classList.remove("hidden");
      $("sheet-body").classList.add("is-empty");
      document.body.classList.remove("has-route");
      syncMobileControlOffsets();
    } else {
      $("results-section").classList.remove("hidden");
      $("mobile-peek-card").classList.remove("hidden");
    }
  } finally {
    if (state.inflightAbort === controller) {
      state.inflightAbort = null;
      $("loading-state").classList.add("hidden");
      $("plan-btn").disabled = false;
    }
  }
}

function getAllPairs() {
  if (!state.response) return [];
  const list = [
    { ...state.response.recommended, roleLabel: "Simplest round trip" },
    ...state.response.alternatives.map((p, idx) => ({ ...p, roleLabel: `Alternative ${idx + 1}` })),
  ];
  if (state.response.recommended.id !== state.response.fastest_baseline.id) {
    list.push({ ...state.response.fastest_baseline, roleLabel: "Fastest (standard nav)" });
  }
  return list;
}

function getActivePair() {
  const all = getAllPairs();
  return all.find((p) => p.id === state.activePairId) || all[0];
}

function congestionBadgeText(level, delayS) {
  const dMin = Math.round((delayS || 0) / 60);
  if (level === "heavy") return dMin >= 2 ? `Heavy (+${dMin}m)` : "Heavy traffic";
  if (level === "moderate") return dMin >= 2 ? `Moderate (+${dMin}m)` : "Moderate traffic";
  return "Light traffic";
}

function buildPairBadges(pair, resp, allPairs) {
  const isFastBaseline = pair.id === resp.fastest_baseline.id;
  const isRec = pair.id === resp.recommended.id;
  const ro = pair.outbound.metrics;
  const rr = pair.return_leg.metrics;
  const avgHw = Math.round((ro.highway_pct + rr.highway_pct) / 2);
  const lefts = ro.left_turns + rr.left_turns;
  const symPct = Math.round(pair.symmetry.spatial_overlap_pct);

  const pairMins = getPairTimeLabels(pair).totalMins;
  const recMins = getPairTimeLabels(resp.recommended).totalMins;
  const minAllMins = Math.min(...allPairs.map((p) => getPairTimeLabels(p).totalMins));

  const badges = [];
  if (isRec) {
    if (pairMins <= minAllMins) {
      badges.push(`<span class="rc-badge rc-badge-green">Simplest &amp; fastest</span>`);
    } else {
      badges.push(`<span class="rc-badge rc-badge-green">Simplest</span>`);
    }
  } else if (pairMins === minAllMins && pairMins < recMins) {
    badges.push(`<span class="rc-badge rc-badge-neutral">Fastest</span>`);
  } else if (isFastBaseline) {
    badges.push(`<span class="rc-badge rc-badge-neutral">Standard route</span>`);
  }

  badges.push(
    `<span class="rc-badge ${symPct >= 90 ? "rc-badge-blue" : "rc-badge-amber"}">${symPct}% same back</span>`
  );
  if (avgHw === 0) {
    badges.push(`<span class="rc-badge rc-badge-green">No highways</span>`);
  } else if (avgHw >= 40) {
    badges.push(`<span class="rc-badge rc-badge-neutral">${avgHw}% highway</span>`);
  }
  badges.push(`<span class="rc-badge rc-badge-neutral">${lefts} left turns</span>`);
  return badges.join("");
}

function renderTrafficStrip(resp) {
  const el = $("traffic-strip");
  if (!el) return;
  const tr = resp.traffic;
  if (tr) {
    el.classList.remove("fallback");
    const cong = tr.congestion_level || tr.fastest_congestion || "light";
    const maxDelay =
      tr.max_delay_s != null
        ? tr.max_delay_s
        : Math.max(tr.fastest_delay_s || 0, tr.recommended_delay_s || 0);
    el.innerHTML = `
      <span class="traffic-strip-left">
        <i class="traffic-live-dot ${cong}"></i>
        <span>Live traffic times · Google</span>
      </span>
      <span class="rc-badge rc-badge-traffic-${cong}">${escapeHtml(congestionBadgeText(cong, maxDelay))}</span>
    `;
    el.classList.remove("hidden");
    return;
  }

  // Fallback ONLY when live traffic couldn't be reached / over weekly budget — clearly tell the user
  const notice = resp.traffic_notice || "Live traffic unavailable — showing estimated times";
  el.classList.add("fallback");
  el.innerHTML = `
    <span class="traffic-strip-left">
      <i class="traffic-fallback-icon" aria-hidden="true">!</i>
      <span>${escapeHtml(notice)}</span>
    </span>
    <span class="rc-badge rc-badge-amber">Estimated</span>
  `;
  el.classList.remove("hidden");
}

function renderResults(shouldFit = true) {
  const resp = state.response;
  if (!resp) return;
  document.body.classList.add("has-route");
  $("empty-state").classList.add("hidden");
  $("results-section").classList.remove("hidden");
  $("mobile-peek-card").classList.remove("hidden");
  $("corridor-legend").classList.remove("hidden");
  $("sheet-body").classList.remove("is-empty");
  syncMobileControlOffsets();
  const timeFmt =
    resp.compute_time_ms >= 1000
      ? `${(resp.compute_time_ms / 1000).toFixed(1)} s`
      : `${resp.compute_time_ms} ms`;
  $("compute-meta").textContent = `${resp.evaluated_pairs} pairs · ${timeFmt}${resp.cached ? " · cached" : ""}`;

  const allPairs = getAllPairs();
  const fast = resp.fastest_baseline;
  const rec = resp.recommended;
  const active = getActivePair();
  const actTimes = getPairTimeLabels(active);

  // Compact 1-line live traffic status strip
  renderTrafficStrip(resp);

  // Mobile expanded pinned bar title
  $("mobile-expanded-title").textContent = `${allPairs.length} route option${allPairs.length === 1 ? "" : "s"}`;

  // Mobile Peek Summary Card (shown ONLY when sheet is collapsed)
  const actVia = (active.symmetry.shared_roads || []).slice(0, 2);
  const actViaTxt = actVia.length ? `via ${actVia.join(" · ")}` : active.roleLabel;

  $("mobile-peek-card").innerHTML = `
    <div class="rc-top">
      <div>
        <span class="rc-time ${timeColorClass(active, active.id === rec.id, actTimes)}">${actTimes.totalTxt}</span>
        <span class="rc-each">${actTimes.splitTxt}</span>
      </div>
      <span class="rc-dist">${fmtKm(active.total_distance_m)}</span>
    </div>
    <div class="rc-via">${escapeHtml(actViaTxt)}</div>
    <div class="peek-footer">
      <div class="rc-badges" style="margin-top:0">${buildPairBadges(active, resp, allPairs)}</div>
      <button id="peek-toggle-btn" class="peek-toggle-btn">Details ▲</button>
    </div>
  `;
  $("peek-toggle-btn").addEventListener("click", () => setMobileSheetExpanded(true));

  // Full Route Cards List (with proper ARIA role="option" & aria-selected)
  const cardsEl = $("route-cards");
  cardsEl.innerHTML = "";
  for (const pair of allPairs) {
    const isAct = pair.id === active.id;
    const t = getPairTimeLabels(pair);
    const viaRoads = (pair.symmetry.shared_roads || []).slice(0, 2);
    const viaTxt = viaRoads.length ? `via ${viaRoads.join(" · ")}` : pair.roleLabel;

    const btn = document.createElement("button");
    btn.className = `route-card ${isAct ? "active" : ""}`;
    btn.setAttribute("role", "option");
    btn.setAttribute("aria-selected", String(isAct));
    btn.innerHTML = `
      <div class="rc-top">
        <div>
          <span class="rc-time ${timeColorClass(pair, pair.id === rec.id, t)}">${t.totalTxt}</span>
          <span class="rc-each">${t.splitTxt}</span>
        </div>
        <span class="rc-dist">${fmtKm(pair.total_distance_m)}</span>
      </div>
      <div class="rc-via">${escapeHtml(viaTxt)}</div>
      <div class="rc-badges">${buildPairBadges(pair, resp, allPairs)}</div>
    `;
    btn.addEventListener("click", () => {
      closeStepPopup();
      state.activePairId = pair.id;
      renderResults(false);
    });
    cardsEl.appendChild(btn);
  }

  // 4-Metric Comparison Strip (avoid comparing Fastest/Standard against itself!)
  const comparingToBaseline = active.id !== fast.id || rec.id === fast.id;
  const refPair = comparingToBaseline ? fast : rec;
  const fastIsActuallyFaster = getPairTimeLabels(fast).totalMins < getPairTimeLabels(rec).totalMins;
  const baselineShortName = fastIsActuallyFaster ? "fast" : "std";
  const refName = comparingToBaseline ? baselineShortName : "simple";
  $("details-title").textContent = comparingToBaseline
    ? "Why this route is simpler"
    : fastIsActuallyFaster
    ? "Fastest baseline (vs. Simplest)"
    : "Standard route (vs. Simplest)";

  const actOut = active.outbound.metrics;
  const actRet = active.return_leg.metrics;
  const refOut = refPair.outbound.metrics;
  const refRet = refPair.return_leg.metrics;

  const aTurns = actOut.total_turns + actRet.total_turns;
  const rTurns = refOut.total_turns + refRet.total_turns;
  const aLeft = actOut.left_turns + actRet.left_turns;
  const rLeft = refOut.left_turns + refRet.left_turns;
  const aHw = Math.round((actOut.highway_pct + actRet.highway_pct) / 2);
  const rHw = Math.round((refOut.highway_pct + refRet.highway_pct) / 2);
  const aSym = Math.round(active.symmetry.spatial_overlap_pct);
  const rSym = Math.round(refPair.symmetry.spatial_overlap_pct);

  $("metric-strip").innerHTML = `
    <div class="metric-cell">
      <div class="metric-val ${aSym > rSym ? "better" : ""}">${aSym}%</div>
      <div class="metric-name">Same back</div>
      <div class="metric-vs">${active.id === refPair.id ? "baseline" : `vs ${rSym}% ${refName}`}</div>
    </div>
    <div class="metric-cell">
      <div class="metric-val ${aTurns < rTurns ? "better" : ""}">${aTurns}</div>
      <div class="metric-name">Turns</div>
      <div class="metric-vs">${active.id === refPair.id ? "baseline" : `vs ${rTurns} ${refName}`}</div>
    </div>
    <div class="metric-cell">
      <div class="metric-val ${aLeft < rLeft ? "better" : ""}">${aLeft}</div>
      <div class="metric-name">Left turns</div>
      <div class="metric-vs">${active.id === refPair.id ? "baseline" : `vs ${rLeft} ${refName}`}</div>
    </div>
    <div class="metric-cell">
      <div class="metric-val ${aHw < rHw ? "better" : ""}">${aHw}%</div>
      <div class="metric-name">Highways</div>
      <div class="metric-vs">${active.id === refPair.id ? "baseline" : `vs ${rHw}% ${refName}`}</div>
    </div>
  `;

  // Shared roads
  const roads = active.symmetry.shared_roads || [];
  $("shared-roads-box").innerHTML = roads.length
    ? `<strong>Shared roads both ways:</strong><br/>${roads
        .slice(0, 6)
        .map((r) => `<span class="road-chip">${escapeHtml(r)}</span>`)
        .join("")}`
    : "";

  renderManeuvers(active);
  renderActivePairOnMap(shouldFit);
}

function turnIconSvg(sign) {
  if (sign === 6) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M12 4a5 5 0 1 0 4.9 6h-2.08A3 3 0 1 1 12 6V3l4 3-4 3V4zm-1 10h2v7h-2z"/></svg>`;
  }
  if (sign === 4) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="#EA4335"><path d="M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5z"/></svg>`;
  }
  if (sign === -2 || sign === -3 || sign === -8) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M9 10v10h2V10c0-1.1.9-2 2-2h4v3l4-4-4-4v3h-4c-2.21 0-4 1.79-4 4z" transform="scale(-1,1) translate(-24,0)"/></svg>`;
  }
  if (sign === 2 || sign === 3 || sign === 8) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M9 10v10h2V10c0-1.1.9-2 2-2h4v3l4-4-4-4v3h-4c-2.21 0-4 1.79-4 4z"/></svg>`;
  }
  if (sign === -1 || sign === -7) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M11 6.83L9.41 8.41 8 7l4-4 4 4-1.41 1.41L13 6.83V21h-2V6.83z" transform="rotate(-25 12 12)"/></svg>`;
  }
  if (sign === 1 || sign === 7) {
    return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M11 6.83L9.41 8.41 8 7l4-4 4 4-1.41 1.41L13 6.83V21h-2V6.83z" transform="rotate(25 12 12)"/></svg>`;
  }
  return `<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M11 6.83L9.41 8.41 8 7l4-4 4 4-1.41 1.41L13 6.83V21h-2V6.83z"/></svg>`;
}

function renderManeuvers(pair) {
  const leg = state.activeStepLeg === "outbound" ? pair.outbound : pair.return_leg;
  const list = $("maneuvers-list");
  list.innerHTML = "";

  for (const step of leg.instructions) {
    const li = document.createElement("li");
    li.className = "step-item";
    li.innerHTML = `
      <span class="step-icon">${turnIconSvg(step.sign)}</span>
      <span class="step-text">${escapeHtml(step.text)}</span>
      <span class="step-dist">${step.distance_m > 0 ? fmtKm(step.distance_m) : ""}</span>
    `;
    if (step.lat != null && step.lon != null) {
      li.addEventListener("click", () => {
        if (window.innerWidth <= 768) setMobileSheetExpanded(false);
        map.flyTo({ center: [step.lon, step.lat], zoom: 14.8, duration: 500 });
        closeStepPopup();
        state.stepPopup = new maplibregl.Popup({ closeOnClick: true, offset: 10 })
          .setLngLat([step.lon, step.lat])
          .setHTML(`<strong>${escapeHtml(step.text)}</strong>`)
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

// Floating On-Map Route Callout Bubbles
function clearCallouts() {
  for (const m of state.calloutMarkers) m.remove();
  state.calloutMarkers = [];
}

function midpointOf(coords, frac = 0.5) {
  if (!coords || !coords.length) return null;
  return coords[Math.min(coords.length - 1, Math.max(0, Math.floor(coords.length * frac)))];
}

function renderCallouts() {
  clearCallouts();
  if (!state.mapReady || !state.response) return;

  const active = getActivePair();
  const fast = state.response.fastest_baseline;
  const rec = state.response.recommended;
  const actTimes = getPairTimeLabels(active);

  const actPt = midpointOf(active.outbound.geometry.coordinates, 0.36);
  if (actPt) {
    const el = document.createElement("div");
    el.className = "route-callout active";
    el.innerHTML = `
      <div class="callout-time">${actTimes.totalTxt}</div>
      <div class="callout-sub">${Math.round(active.symmetry.spatial_overlap_pct)}% same back</div>
    `;
    state.calloutMarkers.push(
      new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -10] }).setLngLat(actPt).addTo(map)
    );
  }

  if ($("toggle-fastest").checked && active.id !== fast.id) {
    const fastPt = midpointOf(fast.outbound.geometry.coordinates, 0.68);
    if (fastPt) {
      const fastTimes = getPairTimeLabels(fast);
      const recTimes = getPairTimeLabels(rec);
      const fastLabel = fastTimes.totalMins < recTimes.totalMins ? "Fastest" : "Standard";
      const el = document.createElement("div");
      el.className = "route-callout";
      el.innerHTML = `
        <div class="callout-time">${fastTimes.totalTxt}</div>
        <div class="callout-sub">${fastLabel} · ${Math.round(fast.symmetry.spatial_overlap_pct)}% back</div>
      `;
      el.addEventListener("click", (e) => {
        e.stopPropagation();
        closeStepPopup();
        state.activePairId = fast.id;
        renderResults(false);
      });
      state.calloutMarkers.push(
        new maplibregl.Marker({ element: el, anchor: "top", offset: [0, 10] }).setLngLat(fastPt).addTo(map)
      );
    }
  } else if (active.id === fast.id && rec.id !== fast.id) {
    const recPt = midpointOf(rec.outbound.geometry.coordinates, 0.68);
    if (recPt) {
      const recTimes = getPairTimeLabels(rec);
      const el = document.createElement("div");
      el.className = "route-callout";
      el.innerHTML = `
        <div class="callout-time">${recTimes.totalTxt}</div>
        <div class="callout-sub">Simplest · ${Math.round(rec.symmetry.spatial_overlap_pct)}% back</div>
      `;
      el.addEventListener("click", (e) => {
        e.stopPropagation();
        closeStepPopup();
        state.activePairId = rec.id;
        renderResults(false);
      });
      state.calloutMarkers.push(
        new maplibregl.Marker({ element: el, anchor: "top", offset: [0, 10] }).setLngLat(recPt).addTo(map)
      );
    }
  }
}

function fitActiveRoute() {
  if (!state.response) return;
  const active = getActivePair();
  const fast = state.response.fastest_baseline;
  const bounds = new maplibregl.LngLatBounds();
  for (const geom of [active.outbound.geometry, active.return_leg.geometry, fast.outbound.geometry]) {
    for (const coord of geom.coordinates || []) bounds.extend(coord);
  }
  if (bounds.isEmpty()) return;

  const isMobile = window.innerWidth <= 768;
  const panelOpen = !isMobile && !$("panel").classList.contains("collapsed");
  map.fitBounds(bounds, {
    padding: isMobile
      ? { top: 215, bottom: 255, left: 60, right: 76 }
      : { top: 88, bottom: 115, left: panelOpen ? 465 : 85, right: 95 },
    maxZoom: 13.8,
    duration: 500,
  });
}

function renderActivePairOnMap(shouldFit = true) {
  if (!state.mapReady || !state.response) return;
  if (!map.getSource("shared")) {
    initRouteLayers();
    return;
  }
  const active = getActivePair();
  const fast = state.response.fastest_baseline;

  map.getSource("shared").setData({ type: "Feature", geometry: active.shared_geometry, properties: {} });
  map.getSource("out-only").setData({ type: "Feature", geometry: active.outbound_only_geometry, properties: {} });
  map.getSource("ret-only").setData({ type: "Feature", geometry: active.return_only_geometry, properties: {} });
  map.getSource("fastest-out").setData({ type: "Feature", geometry: fast.outbound.geometry, properties: {} });
  map.getSource("fastest-ret").setData({ type: "Feature", geometry: fast.return_leg.geometry, properties: {} });

  renderCallouts();
  if (shouldFit) fitActiveRoute();
}

let resizeTimer = null;
window.addEventListener("resize", () => {
  syncMobileControlOffsets();
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => {
    map.resize();
    if (state.response) fitActiveRoute();
  }, 220);
});

function showError(msg) {
  const el = $("error-banner");
  el.textContent = msg;
  el.classList.remove("hidden");
}

function hideError() {
  $("error-banner").classList.add("hidden");
}

// --- Google SSO & Owner Contacts Whitelist ---
state.authRequired = false;
state.googleClientId = null;
state.user = null;
state.whitelistSummary = null;
state.presetsLoaded = false;

function showAuthError(msg) {
  const el = $("auth-error");
  if (!el) return;
  if (!msg) {
    el.classList.add("hidden");
    el.textContent = "";
    return;
  }
  el.textContent = msg;
  el.classList.remove("hidden");
}

function showAuthGate(errorMsg = "") {
  showAuthError(errorMsg);
  $("auth-gate").classList.remove("hidden");
  $("account-modal").classList.add("hidden");
  renderGsiButton();
}

function hideAuthGate() {
  $("auth-gate").classList.add("hidden");
  showAuthError("");
}

function renderAvatarContent(el, user) {
  if (user && user.picture) {
    el.innerHTML = `<img src="${escapeHtml(user.picture)}" alt="" referrerpolicy="no-referrer" />`;
  } else {
    const ch = ((user && (user.name || user.email)) || "U").trim().charAt(0).toUpperCase();
    el.textContent = ch;
  }
}

function updateAccountUi() {
  const btn = $("account-btn");
  if (!state.authRequired || !state.user) {
    btn.classList.add("hidden");
    return;
  }
  renderAvatarContent(btn, state.user);
  btn.title = `${state.user.name || state.user.email} (${state.user.is_owner ? "Owner" : "Invited"})`;
  btn.classList.remove("hidden");

  renderAvatarContent($("account-avatar-lg"), state.user);
  $("account-name").textContent = state.user.name || state.user.email;
  $("account-email").textContent = state.user.email;
  const badge = $("account-role-badge");
  badge.textContent = state.user.is_owner ? "Owner" : "Invited";
  badge.className = `rc-badge ${state.user.is_owner ? "rc-badge-green" : "rc-badge-blue"}`;
  $("owner-whitelist-section").classList.toggle("hidden", !state.user.is_owner);
}

let gsiRendered = false;

function renderGsiButton() {
  if (!state.googleClientId) return;
  const container = $("gsi-btn-container");
  if (!container) return;

  const tryInit = (attempt = 0) => {
    if (window.google && window.google.accounts && window.google.accounts.id) {
      if (!gsiRendered) {
        window.google.accounts.id.initialize({
          client_id: state.googleClientId,
          callback: handleGoogleCredential,
        });
        gsiRendered = true;
      }
      container.innerHTML = "";
      window.google.accounts.id.renderButton(container, {
        theme: "outline",
        size: "large",
        shape: "pill",
        width: 280,
        text: "signin_with",
      });
      return;
    }
    if (attempt < 40) {
      setTimeout(() => tryInit(attempt + 1), 150);
    } else {
      showAuthError("Could not load Google Sign-In script. Check your network connection and reload.");
    }
  };
  tryInit(0);
}

async function handleGoogleCredential(response) {
  showAuthError("");
  try {
    const res = await fetch("/api/auth/google", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ credential: response.credential }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      showAuthError(data.detail || `Sign-in denied (HTTP ${res.status})`);
      return;
    }
    state.user = data;
    hideAuthGate();
    updateAccountUi();
    await loadAppData();
  } catch {
    showAuthError("Network error while verifying Google sign-in. Please try again.");
  }
}

function setWhitelistStatus(msg, isErr = false) {
  const el = $("wl-status-msg");
  if (!msg) {
    el.classList.add("hidden");
    el.textContent = "";
    return;
  }
  el.textContent = msg;
  el.classList.toggle("err", isErr);
  el.classList.remove("hidden");
}

function renderWhitelistList() {
  const summary = state.whitelistSummary;
  const listEl = $("wl-list");
  if (!summary || !listEl) return;

  $("wl-count-meta").textContent = `${summary.total_allowed} allowed`;
  $("wl-sync-meta").textContent = summary.last_synced_utc
    ? `${summary.synced_count} from Google Contacts · ${summary.manual_count} manual · synced ${summary.last_synced_utc.replace("T", " ").replace("Z", " UTC")}`
    : `${summary.synced_count} from Google Contacts · ${summary.manual_count} manual · not synced yet`;

  const q = ($("wl-search-input").value || "").trim().toLowerCase();
  const rows = [];
  for (const e of summary.manual_emails || []) {
    rows.push({ email: e, name: "Added manually" });
  }
  for (const c of summary.synced_preview || []) {
    if (!(summary.manual_emails || []).includes(c.email)) {
      rows.push({ email: c.email, name: c.name || "Google Contact" });
    }
  }
  const filtered = q
    ? rows.filter((r) => r.email.includes(q) || r.name.toLowerCase().includes(q))
    : rows;

  if (!filtered.length) {
    listEl.innerHTML = `<div class="wl-row"><span class="wl-row-name">${
      rows.length ? "No matching contacts" : "Click “Sync Google Contacts” or add an email above."
    }</span></div>`;
    return;
  }

  listEl.innerHTML = "";
  for (const item of filtered.slice(0, 120)) {
    const row = document.createElement("div");
    row.className = "wl-row";
    row.innerHTML = `
      <div class="wl-row-text">
        <div class="wl-row-email">${escapeHtml(item.email)}</div>
        <div class="wl-row-name">${escapeHtml(item.name)}</div>
      </div>
      <button type="button" class="wl-remove-btn" title="Remove access" aria-label="Remove ${escapeHtml(item.email)}">×</button>
    `;
    row.querySelector(".wl-remove-btn").addEventListener("click", async () => {
      await removeWhitelistEmail(item.email);
    });
    listEl.appendChild(row);
  }
}

async function fetchWhitelistSummary() {
  if (!state.user || !state.user.is_owner) return;
  try {
    const res = await fetch("/api/admin/whitelist");
    if (!res.ok) return;
    state.whitelistSummary = await res.json();
    renderWhitelistList();
  } catch {
    // Ignore transient load error
  }
}

async function removeWhitelistEmail(email) {
  setWhitelistStatus("");
  try {
    const res = await fetch("/api/admin/whitelist/remove", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      setWhitelistStatus(data.detail || "Could not remove email.", true);
      return;
    }
    state.whitelistSummary = data;
    renderWhitelistList();
    setWhitelistStatus(`Removed ${email}`);
  } catch {
    setWhitelistStatus("Network error while removing email.", true);
  }
}

$("account-btn").addEventListener("click", () => {
  setWhitelistStatus("");
  $("account-modal").classList.remove("hidden");
  if (state.user && state.user.is_owner) fetchWhitelistSummary();
});
$("close-account-btn").addEventListener("click", () => $("account-modal").classList.add("hidden"));
$("account-modal").addEventListener("click", (e) => {
  if (e.target === $("account-modal")) $("account-modal").classList.add("hidden");
});

$("wl-search-input").addEventListener("input", renderWhitelistList);

$("wl-add-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const input = $("wl-add-input");
  const email = input.value.trim();
  if (!email) return;
  setWhitelistStatus("");
  try {
    const res = await fetch("/api/admin/whitelist/add", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      setWhitelistStatus(data.detail || "Could not add email.", true);
      return;
    }
    input.value = "";
    state.whitelistSummary = data;
    renderWhitelistList();
    setWhitelistStatus(`Added ${email} to whitelist.`);
  } catch {
    setWhitelistStatus("Network error while adding email.", true);
  }
});

$("sync-contacts-btn").addEventListener("click", () => {
  if (!state.googleClientId || !(window.google && window.google.accounts && window.google.accounts.oauth2)) {
    setWhitelistStatus("Google OAuth script not loaded yet — wait a moment and try again.", true);
    return;
  }
  const btn = $("sync-contacts-btn");
  btn.disabled = true;
  btn.textContent = "Authorizing…";
  setWhitelistStatus("");

  const tokenClient = window.google.accounts.oauth2.initTokenClient({
    client_id: state.googleClientId,
    scope: "https://www.googleapis.com/auth/contacts.readonly",
    hint: state.user ? state.user.email : undefined,
    callback: async (tokResp) => {
      if (tokResp.error || !tokResp.access_token) {
        btn.disabled = false;
        btn.textContent = "Sync Google Contacts";
        setWhitelistStatus(tokResp.error_description || "Google Contacts authorization was cancelled.", true);
        return;
      }
      btn.textContent = "Syncing contacts…";
      try {
        const res = await fetch("/api/admin/sync-contacts", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ access_token: tokResp.access_token }),
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
          setWhitelistStatus(data.detail || `Sync failed (HTTP ${res.status})`, true);
        } else {
          state.whitelistSummary = data;
          renderWhitelistList();
          setWhitelistStatus(`Synced ${data.synced_count} Google Contacts (${data.total_allowed} total allowed).`);
        }
      } catch {
        setWhitelistStatus("Network error while syncing Google Contacts.", true);
      } finally {
        btn.disabled = false;
        btn.textContent = "Sync Google Contacts";
      }
    },
  });
  tokenClient.requestAccessToken({ prompt: "consent" });
});

$("import-csv-btn").addEventListener("click", () => $("csv-file-input").click());
$("csv-file-input").addEventListener("change", async (e) => {
  const file = e.target.files && e.target.files[0];
  e.target.value = "";
  if (!file) return;
  setWhitelistStatus("Importing CSV…");
  try {
    const csvText = await file.text();
    const res = await fetch("/api/admin/whitelist/import-csv", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ csv_text: csvText }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      setWhitelistStatus(data.detail || "CSV import failed.", true);
      return;
    }
    state.whitelistSummary = data;
    renderWhitelistList();
    setWhitelistStatus(`Imported ${data.synced_count} contacts from CSV (${data.total_allowed} total allowed).`);
  } catch {
    setWhitelistStatus("Could not read CSV file.", true);
  }
});

$("logout-btn").addEventListener("click", async () => {
  await fetch("/api/auth/logout", { method: "POST" }).catch(() => {});
  state.user = null;
  state.whitelistSummary = null;
  clearMapRoutes();
  updateAccountUi();
  if (state.authRequired) showAuthGate();
});

async function loadAppData() {
  const dot = $("status-dot");
  try {
    const [healthRes, presetsRes] = await Promise.all([
      fetch("/api/health"),
      fetch("/api/presets"),
    ]);
    const health = await healthRes.json();
    const trafficEnabled = health.live_traffic === "enabled";
    if (health.graphhopper === "ready") {
      dot.className = "status-dot status-ready";
      dot.title = `GraphHopper ${health.version || "11"} ready (Piemonte)${
        trafficEnabled ? " · Live traffic active" : " · Offline estimates"
      }`;
    } else {
      dot.className = "status-dot status-error";
      dot.title = "Routing engine starting…";
    }

    if (!presetsRes.ok || state.presetsLoaded) return;
    state.presetsLoaded = true;
    state.presets = await presetsRes.json();
    const listEl = $("presets-list");
    const mobileStripEl = $("presets-mobile-strip");
    const chipsEl = $("presets-compact");
    listEl.innerHTML = "";
    mobileStripEl.innerHTML = "";
    chipsEl.innerHTML = "";

    for (const p of state.presets) {
      const pick = () => {
        setEndpoint("origin", p.origin.lat, p.origin.lon, p.origin.label);
        setEndpoint("dest", p.destination.lat, p.destination.lon, p.destination.label);
        planRoundTrip();
      };

      const row = document.createElement("button");
      row.className = "preset-row";
      row.innerHTML = `
        <span class="preset-pin">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor">
            <path d="M21.71 11.29l-9-9a.996.996 0 0 0-1.41 0l-9 9a.996.996 0 0 0 0 1.41l9 9c.39.39 1.02.39 1.41 0l9-9a.996.996 0 0 0 0-1.41zM14 14.5V12h-4v3H8v-4c0-.55.45-1 1-1h5V7.5l3.5 3.5-3.5 3.5z"/>
          </svg>
        </span>
        <div>
          <div class="preset-name">${escapeHtml(p.name)}</div>
          <div class="preset-desc">${escapeHtml(p.description)}</div>
        </div>
      `;
      row.addEventListener("click", pick);
      listEl.appendChild(row);

      const mChip = document.createElement("button");
      mChip.className = "preset-chip";
      mChip.textContent = p.name.split(" (")[0];
      mChip.addEventListener("click", pick);
      mobileStripEl.appendChild(mChip);

      const chip = document.createElement("button");
      chip.className = "preset-chip";
      chip.textContent = p.name.split(" (")[0];
      chip.addEventListener("click", pick);
      chipsEl.appendChild(chip);
    }
  } catch {
    dot.className = "status-dot status-error";
    dot.title = "Backend offline";
  }
}

// Bootstrap
async function bootstrap() {
  syncMobileControlOffsets();
  try {
    const [cfgRes, meRes] = await Promise.all([
      fetch("/api/auth/config"),
      fetch("/api/auth/me"),
    ]);
    const cfg = await cfgRes.json();
    const me = await meRes.json();
    state.authRequired = Boolean(cfg.auth_required);
    state.googleClientId = cfg.client_id || null;

    if (state.authRequired && !me.authenticated) {
      showAuthGate();
      return;
    }
    if (state.authRequired && me.authenticated) {
      state.user = me;
      updateAccountUi();
    }
  } catch {
    // Proceed to health check if auth endpoints unavailable
  }
  await loadAppData();
}

bootstrap();
