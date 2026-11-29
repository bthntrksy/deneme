from fastapi import APIRouter, HTTPException, status

from app.schemas.discovery import DiscoveryRequest, DiscoveryResponse
from app.services.discovery.recommender import PlaceProviderUnavailableError, discover_places

router = APIRouter(prefix="/optimize/places", tags=["Discovery"])


@router.post("/discover", response_model=DiscoveryResponse)
async def discover_city_places(payload: DiscoveryRequest) -> DiscoveryResponse:
    try:
        return await discover_places(payload)
    except PlaceProviderUnavailableError as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
