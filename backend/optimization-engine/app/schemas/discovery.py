from typing import Literal
from pydantic import BaseModel, Field

PlaceNodeType = Literal[
    "ATTRACTION",
    "MANDATORY_RESTAURANT",
    "TIME_WINDOW_BREAK",
]


class CandidatePlace(BaseModel):
    place_id: str | int
    name: str = Field(..., min_length=1)
    category: str = Field(default="general")
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    tags: list[str] = Field(default_factory=list)


class DiscoveryRequest(BaseModel):
    city: str = Field(..., min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    radius_meters: int = Field(default=5000, ge=500, le=30000)
    interests: list[str] = Field(default_factory=list)
    dietary_preferences: list[str] = Field(default_factory=list)
    budget_level: Literal["low", "medium", "high"] = "medium"
    max_results: int = Field(default=10, ge=1, le=30)
    candidate_places: list[CandidatePlace] = Field(default_factory=list)


class DiscoveredPlace(BaseModel):
    place_id: str | int
    name: str
    category: str
    node_type: PlaceNodeType = "ATTRACTION"
    lat: float
    lng: float
    visit_duration_minutes: int = Field(default=60, ge=15, le=480)
    open_minute: int = Field(default=540, ge=0, le=1440)
    close_minute: int = Field(default=1200, ge=0, le=1440)
    match_score: float = Field(..., ge=0.0, le=1.0)
    reason: str


class DiscoveryResponse(BaseModel):
    city: str
    places: list[DiscoveredPlace]
    strategy_used: Literal["llm_curated", "heuristic_fallback"]