from decimal import Decimal
from typing import Literal

from pydantic import BaseModel, Field, model_validator

from app.schemas.common import Currency, HoursConfidence

PlaceNodeType = Literal[
    "ATTRACTION",
    "MANDATORY_RESTAURANT",
]


class CandidatePlace(BaseModel):
    place_id: str | int
    name: str = Field(..., min_length=1)
    category: str = Field(default="general")
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    tags: list[str] = Field(default_factory=list)
    opening_hours_raw: str | None = Field(default=None, max_length=255)
    open_minute: int | None = Field(default=None, ge=0, le=1440)
    close_minute: int | None = Field(default=None, ge=0, le=1440)
    hours_confidence: HoursConfidence | None = None
    estimated_cost: Decimal | None = Field(default=None, ge=0)

    @model_validator(mode="after")
    def validate_hours(self) -> "CandidatePlace":
        if (self.open_minute is None) != (self.close_minute is None):
            raise ValueError("open_minute ve close_minute birlikte gonderilmelidir.")
        if self.open_minute is not None and self.close_minute <= self.open_minute:
            raise ValueError("close_minute, open_minute degerinden buyuk olmalidir.")
        return self


class DiscoveryRequest(BaseModel):
    city: str = Field(..., min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    currency: Currency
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
    opening_hours_raw: str | None = None
    hours_confidence: HoursConfidence
    estimated_cost: Decimal = Field(..., ge=0)
    currency: Currency
    match_score: float = Field(..., ge=0.0, le=1.0)
    reason: str


class DiscoveryResponse(BaseModel):
    city: str
    places: list[DiscoveredPlace]
    strategy_used: Literal["llm_curated", "heuristic_fallback"]
