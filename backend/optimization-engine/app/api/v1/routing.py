from fastapi import APIRouter, HTTPException, status

from app.schemas.routing import (
    DayRecalculationRequest,
    RouteOptimizationRequest,
    RouteOptimizationResponse,
)
from app.services.routing.solver import DayEndExceededError, optimize_itinerary, recalculate_day

router = APIRouter(prefix="/optimize/routes", tags=["Routing"])


@router.post("/plan", response_model=RouteOptimizationResponse)
def create_optimized_route(
    payload: RouteOptimizationRequest,
) -> RouteOptimizationResponse:
    try:
        return optimize_itinerary(payload)
    except DayEndExceededError as exc:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=str(exc),
        ) from exc


@router.post("/recalculate-day", response_model=RouteOptimizationResponse)
def recalculate_route_day(
    payload: DayRecalculationRequest,
) -> RouteOptimizationResponse:
    try:
        return recalculate_day(payload)
    except DayEndExceededError as exc:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=str(exc),
        ) from exc
