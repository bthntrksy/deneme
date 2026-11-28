from fastapi import APIRouter

from app.schemas.routing import (
    DayRecalculationRequest,
    RouteOptimizationRequest,
    RouteOptimizationResponse,
)
from app.services.routing.solver import optimize_itinerary, recalculate_day

router = APIRouter(prefix="/optimize/routes", tags=["Routing"])


@router.post("/plan", response_model=RouteOptimizationResponse)
def create_optimized_route(
    payload: RouteOptimizationRequest,
) -> RouteOptimizationResponse:
    return optimize_itinerary(payload)


@router.post("/recalculate-day", response_model=RouteOptimizationResponse)
def recalculate_route_day(
    payload: DayRecalculationRequest,
) -> RouteOptimizationResponse:
    return recalculate_day(payload)
