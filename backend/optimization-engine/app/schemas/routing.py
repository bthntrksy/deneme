from decimal import ROUND_CEILING, Decimal
from typing import Literal
from pydantic import BaseModel, Field, model_validator

from app.schemas.common import HoursConfidence

PlaceId = str | int

MAX_BUDGET_PER_PERSON = Decimal("9999999999.99")
CENT = Decimal("0.01")


def cost_in_cents(amount: Decimal) -> int:
    return int((amount * 100).to_integral_value(rounding=ROUND_CEILING))


def _validate_budget(budget: Decimal | None) -> None:
    if budget is None:
        return
    if not budget.is_finite() or budget < 0 or budget > MAX_BUDGET_PER_PERSON:
        raise ValueError("max_budget_per_person 0 ile 9999999999.99 arasinda olmalidir.")
    if budget != budget.quantize(CENT):
        raise ValueError("max_budget_per_person en fazla 2 ondalik basamak icermelidir.")

NodeType = Literal[
    "START_ACCOMMODATION",
    "ATTRACTION",
    "MANDATORY_RESTAURANT",
    "TIME_WINDOW_BREAK",
    "END_ACCOMMODATION",
]

WarningCode = Literal[
    "SOFT_WINDOW_RELAXED",
    "MEAL_REPLACED_BY_BREAK",
    "MEAL_NOT_SCHEDULED",
]

ExclusionCode = Literal[
    "OUTSIDE_OPENING_HOURS",
    "INSUFFICIENT_TIME",
    "NO_FEASIBLE_ROUTE",
    "BUDGET_LIMIT",
]

DistanceSource = Literal["OPENROUTESERVICE", "HAVERSINE"]

PolylineSource = Literal["OPENROUTESERVICE", "STRAIGHT_LINE"]


class AccommodationNode(BaseModel):
    name: str = Field(default="Konaklama", min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)


class PlaceNode(BaseModel):
    place_id: PlaceId
    name: str = Field(..., min_length=1)
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)
    node_type: Literal["ATTRACTION", "MANDATORY_RESTAURANT"] = "ATTRACTION"
    visit_duration_minutes: int = Field(default=60, ge=0, le=480)
    open_minute: int = Field(default=540, ge=0, le=1440)   # 09:00
    close_minute: int = Field(default=1200, ge=0, le=1440) # 20:00
    priority: int = Field(default=1, ge=1, le=5)
    hours_confidence: HoursConfidence = "AI_ESTIMATED"
    estimated_cost: Decimal = Field(default=Decimal("0.00"), ge=0)

    @model_validator(mode="after")
    def validate_time_window(self) -> "PlaceNode":
        if self.close_minute < self.open_minute:
            raise ValueError("close_minute, open_minute degerinden kucuk olamaz.")
        return self


class MealWindow(BaseModel):
    name: str = Field(default="Ogle yemegi", min_length=1, max_length=100)
    start_minute: int = Field(..., ge=0, le=1440)
    end_minute: int = Field(..., ge=0, le=1440)
    duration_minutes: int = Field(default=60, ge=15, le=180)

    @model_validator(mode="after")
    def validate_window(self) -> "MealWindow":
        if self.end_minute - self.start_minute < self.duration_minutes:
            raise ValueError("Yemek penceresi yemek suresinden kisa olamaz.")
        return self


def _default_meal_windows() -> list[MealWindow]:
    return [MealWindow(name="Ogle yemegi", start_minute=720, end_minute=840)]


class RouteOptimizationRequest(BaseModel):
    days: int = Field(..., ge=1, le=14)
    day_start_minute: int = Field(default=540, ge=0, le=1440)  # 09:00
    day_end_minute: int = Field(default=1200, ge=0, le=1440)   # 20:00
    transport_mode: Literal["driving", "walking", "cycling"] = "driving"
    accommodation: AccommodationNode
    places: list[PlaceNode] = Field(default_factory=list)
    meal_windows: list[MealWindow] = Field(default_factory=_default_meal_windows, max_length=3)
    max_budget_per_person: Decimal | None = None

    @model_validator(mode="after")
    def validate_day_window(self) -> "RouteOptimizationRequest":
        if self.day_end_minute <= self.day_start_minute:
            raise ValueError("day_end_minute, day_start_minute degerinden buyuk olmalidir.")
        _validate_meal_windows(self.meal_windows)
        _validate_budget(self.max_budget_per_person)
        return self


def _validate_meal_windows(meal_windows: list[MealWindow]) -> None:
    ordered = sorted(meal_windows, key=lambda m: m.start_minute)
    for previous, current in zip(ordered, ordered[1:]):
        if current.start_minute < previous.end_minute:
            raise ValueError("Yemek pencereleri birbiriyle cakisamaz.")


class VisitedStop(BaseModel):
    place_id: PlaceId | None = None
    name: str = Field(..., min_length=1)
    node_type: Literal["ATTRACTION", "MANDATORY_RESTAURANT", "TIME_WINDOW_BREAK"]
    lat: float | None = Field(default=None, ge=-90.0, le=90.0)
    lng: float | None = Field(default=None, ge=-180.0, le=180.0)
    arrival_minute: int = Field(..., ge=0, le=1440)
    departure_minute: int = Field(..., ge=0, le=1440)
    travel_minutes_from_prev: int = Field(default=0, ge=0)
    distance_km_from_prev: float = Field(default=0.0, ge=0.0)
    hours_confidence: HoursConfidence | None = None
    estimated_cost: Decimal = Field(default=Decimal("0.00"), ge=0)

    @model_validator(mode="after")
    def validate_stop(self) -> "VisitedStop":
        if self.departure_minute < self.arrival_minute:
            raise ValueError("departure_minute, arrival_minute degerinden kucuk olamaz.")
        has_coords = self.lat is not None and self.lng is not None
        if (self.lat is None) != (self.lng is None):
            raise ValueError("lat ve lng birlikte gonderilmelidir.")
        if self.node_type == "TIME_WINDOW_BREAK":
            if self.place_id is not None or has_coords:
                raise ValueError("Yemek molasinin mekani ve koordinati olamaz.")
        elif self.place_id is None or not has_coords:
            raise ValueError("Mekan duraklarinda place_id, lat ve lng zorunludur.")
        return self


class DayRecalculationRequest(BaseModel):
    day_number: int = Field(..., ge=1, le=14)
    day_start_minute: int = Field(default=540, ge=0, le=1440)
    day_end_minute: int = Field(default=1200, ge=0, le=1440)
    current_minute: int | None = Field(default=None, ge=0, le=1440)
    transport_mode: Literal["driving", "walking", "cycling"] = "driving"
    accommodation: AccommodationNode
    meal_windows: list[MealWindow] = Field(default_factory=_default_meal_windows, max_length=3)
    visited_stops: list[VisitedStop] = Field(default_factory=list)
    places: list[PlaceNode] = Field(default_factory=list)
    max_budget_per_person: Decimal | None = None

    @model_validator(mode="after")
    def validate_recalculation(self) -> "DayRecalculationRequest":
        if self.day_end_minute <= self.day_start_minute:
            raise ValueError("day_end_minute, day_start_minute degerinden buyuk olmalidir.")
        _validate_meal_windows(self.meal_windows)
        _validate_budget(self.max_budget_per_person)
        if self.max_budget_per_person is not None:
            visited_cost = sum(cost_in_cents(s.estimated_cost) for s in self.visited_stops)
            if visited_cost > cost_in_cents(self.max_budget_per_person):
                raise ValueError(
                    "Ziyaret edilmis duraklarin maliyeti max_budget_per_person degerini asiyor."
                )

        ordered = sorted(self.visited_stops, key=lambda s: s.arrival_minute)
        for previous, current in zip(ordered, ordered[1:]):
            if current.arrival_minute < previous.departure_minute:
                raise ValueError("Ziyaret edilmis duraklar zaman olarak cakisamaz.")
        for stop in ordered:
            if stop.arrival_minute < self.day_start_minute or stop.departure_minute > self.day_end_minute:
                raise ValueError("Ziyaret edilmis duraklar gun saatleri icinde olmalidir.")

        visited_ids = {str(s.place_id) for s in self.visited_stops if s.place_id is not None}
        place_ids = [str(p.place_id) for p in self.places]
        if len(place_ids) != len(set(place_ids)):
            raise ValueError("Ayni mekan birden fazla kez gonderildi.")
        if visited_ids & set(place_ids):
            raise ValueError("Ziyaret edilmis bir mekan yeniden planlanamaz.")
        return self


class Coordinate(BaseModel):
    lat: float
    lng: float


class ScheduledStop(BaseModel):
    order: int
    place_id: PlaceId | None = None
    name: str
    node_type: NodeType
    lat: float | None = None
    lng: float | None = None
    arrival_minute: int
    departure_minute: int
    travel_minutes_from_prev: int
    distance_km_from_prev: float
    time_window_start_minute: int | None = None
    time_window_end_minute: int | None = None
    is_soft_window_relaxed: bool = False
    is_visited: bool = False
    hours_confidence: HoursConfidence | None = None
    estimated_cost: Decimal = Decimal("0.00")


class RouteWarning(BaseModel):
    code: WarningCode
    day: int
    message: str
    place_id: PlaceId | None = None


class ExcludedPlace(BaseModel):
    place_id: PlaceId
    day: int
    reason_code: ExclusionCode
    reason: str


class DayItinerary(BaseModel):
    day: int
    relaxation_stage: int = Field(default=0, ge=0, le=3)
    total_travel_minutes: int
    total_distance_km: float
    distance_source: DistanceSource | None = None
    cluster_centroid: Coordinate | None = None
    encoded_polyline: str | None = None
    polyline_source: PolylineSource | None = None
    stops: list[ScheduledStop]


class RouteOptimizationResponse(BaseModel):
    days: list[DayItinerary]
    relaxation_level_reached: int = Field(default=0, ge=0, le=3)
    unassigned_place_ids: list[PlaceId] = Field(default_factory=list)
    excluded_places: list[ExcludedPlace] = Field(default_factory=list)
    warnings: list[RouteWarning] = Field(default_factory=list)
