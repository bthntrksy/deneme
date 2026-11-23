from typing import Literal
from pydantic import BaseModel, Field, model_validator

PlaceId = str | int

NodeType = Literal[
    "START_ACCOMMODATION",
    "ATTRACTION",
    "MANDATORY_RESTAURANT",
    "TIME_WINDOW_BREAK",
    "END_ACCOMMODATION",
]


class AccommodationNode(BaseModel):
    name: str = Field(default="Konaklama", min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)


class PlaceNode(BaseModel):
    place_id: PlaceId
    name: str = Field(..., min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    node_type: Literal[
        "ATTRACTION", "MANDATORY_RESTAURANT", "TIME_WINDOW_BREAK"
    ] = "ATTRACTION"
    visit_duration_minutes: int = Field(default=60, ge=0, le=480)
    open_minute: int = Field(default=540, ge=0, le=1440)   # 09:00
    close_minute: int = Field(default=1200, ge=0, le=1440) # 20:00
    priority: int = Field(default=1, ge=1, le=5)

    @model_validator(mode="after")
    def validate_time_window(self) -> "PlaceNode":
        if self.close_minute < self.open_minute:
            raise ValueError("close_minute, open_minute degerinden kucuk olamaz.")
        return self


class RouteOptimizationRequest(BaseModel):
    days: int = Field(..., ge=1, le=14)
    day_start_minute: int = Field(default=540, ge=0, le=1440)  # 09:00
    day_end_minute: int = Field(default=1200, ge=0, le=1440)   # 20:00
    transport_mode: Literal["driving", "walking", "cycling"] = "driving"
    accommodation: AccommodationNode
    places: list[PlaceNode] = Field(default_factory=list)

    @model_validator(mode="after")
    def validate_day_window(self) -> "RouteOptimizationRequest":
        if self.day_end_minute <= self.day_start_minute:
            raise ValueError("day_end_minute, day_start_minute degerinden buyuk olmalidir.")
        return self


class ScheduledStop(BaseModel):
    order: int
    place_id: PlaceId | None = None
    name: str
    node_type: NodeType
    lat: float
    lng: float
    arrival_minute: int
    departure_minute: int
    travel_minutes_from_prev: int
    distance_km_from_prev: float


class DayItinerary(BaseModel):
    day: int
    total_travel_minutes: int
    total_distance_km: float
    stops: list[ScheduledStop]


class RouteOptimizationResponse(BaseModel):
    days: list[DayItinerary]
    unassigned_place_ids: list[PlaceId] = Field(default_factory=list)