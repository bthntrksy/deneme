from fastapi import APIRouter

from app.schemas.routing import RouteOptimizationRequest, RouteOptimizationResponse
from app.services.routing.solver import optimize_itinerary

router = APIRouter(prefix="/routing", tags=["Routing"])


@router.post("/optimize", response_model=RouteOptimizationResponse)
async def create_optimized_route(
    payload: RouteOptimizationRequest,
) -> RouteOptimizationResponse:
    return optimize_itinerary(payload)