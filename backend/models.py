from __future__ import annotations

from typing import Any
from pydantic import BaseModel, Field


class LatLon(BaseModel):
    lat: float = Field(..., ge=-90.0, le=90.0)
    lon: float = Field(..., ge=-180.0, le=180.0)


class RoutePreferences(BaseModel):
    avoid_highways: float = Field(0.8, ge=0.0, le=1.0, description="Avoid motorways & fast multi-lane merges")
    avoid_backroads: float = Field(0.75, ge=0.0, le=1.0, description="Avoid narrow/winding residential & rural backroads")
    avoid_turns: float = Field(0.7, ge=0.0, le=1.0, description="Prefer fewer turns and staying on the same road")
    avoid_left_turns: float = Field(0.8, ge=0.0, le=1.0, description="Extra penalty for left turns across traffic")
    avoid_roundabouts: float = Field(0.6, ge=0.0, le=1.0, description="Avoid roundabouts where simpler junctions exist")
    symmetry_strength: float = Field(0.85, ge=0.0, le=1.0, description="How strongly return route mirrors outbound route")
    max_detour_pct: float = Field(35.0, ge=5.0, le=150.0, description="Soft travel-time overhead limit vs fastest route (%)")
    corridor_radius_m: float = Field(80.0, ge=30.0, le=250.0, description="Corridor matching tolerance in meters")


class RoundTripRequest(BaseModel):
    origin: LatLon
    destination: LatLon
    preferences: RoutePreferences = Field(default_factory=RoutePreferences)
    include_alternatives: bool = True
    include_traffic: bool = True


class ManeuverItem(BaseModel):
    text: str
    sign: int
    distance_m: float
    time_s: float
    street_name: str = ""
    lat: float | None = None
    lon: float | None = None


class LegMetrics(BaseModel):
    distance_m: float
    duration_s: float
    total_turns: int
    left_turns: int
    sharp_turns: int
    roundabouts: int
    highway_pct: float
    main_road_pct: float
    backroad_pct: float
    road_class_switches: int
    avg_curvature: float
    simplicity_score: float
    named_roads: list[str]


class LegRoute(BaseModel):
    geometry: dict[str, Any]
    metrics: LegMetrics
    instructions: list[ManeuverItem]


class SymmetryMetrics(BaseModel):
    spatial_overlap_pct: float
    outbound_in_return_pct: float
    return_in_outbound_pct: float
    shared_road_names_pct: float
    shared_roads: list[str]
    symmetry_score: float


class TrafficLegEstimate(BaseModel):
    duration_s: float
    static_duration_s: float
    delay_s: float
    distance_m: float
    congestion_level: str = "light"  # "light" | "moderate" | "heavy"
    matched_corridor: bool = True


class LiveTrafficComparison(BaseModel):
    provider: str = "google_routes"
    fetched_at_utc: str
    cached: bool = False
    congestion_level: str = "light"  # overall worst congestion: "light" | "moderate" | "heavy"
    max_delay_s: float = 0.0
    fastest_outbound: TrafficLegEstimate
    fastest_return: TrafficLegEstimate
    fastest_total_s: float
    fastest_static_total_s: float
    fastest_delay_s: float
    fastest_congestion: str = "light"
    recommended_outbound: TrafficLegEstimate | None = None
    recommended_return: TrafficLegEstimate | None = None
    recommended_total_s: float | None = None
    recommended_delay_s: float | None = None
    recommended_congestion: str | None = None
    diff_vs_fastest_s: float | None = None
    summary_text: str = ""


class RoundTripPair(BaseModel):
    id: str
    strategy_label: str
    outbound: LegRoute
    return_leg: LegRoute
    symmetry: SymmetryMetrics
    shared_geometry: dict[str, Any]
    outbound_only_geometry: dict[str, Any]
    return_only_geometry: dict[str, Any]
    total_duration_s: float
    total_distance_m: float
    time_overhead_vs_fastest_pct: float
    avg_simplicity_score: float
    combined_score: float
    # Populated when Google Routes live traffic is enabled (apples-to-apples across every displayed card)
    live_outbound_s: float | None = None
    live_return_s: float | None = None
    live_total_s: float | None = None
    live_delay_s: float | None = None
    live_congestion: str | None = None


class RoundTripResponse(BaseModel):
    recommended: RoundTripPair
    fastest_baseline: RoundTripPair
    alternatives: list[RoundTripPair]
    compute_time_ms: int
    evaluated_pairs: int
    cached: bool = False
    traffic: LiveTrafficComparison | None = None
    traffic_status: str = "unavailable"  # "live" | "offline" | "quota_exceeded" | "unavailable"
    traffic_notice: str | None = None
