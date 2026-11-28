from fastapi import APIRouter

from app.schemas.discovery import DiscoveryRequest, DiscoveryResponse
from app.services.discovery.recommender import discover_places

router = APIRouter(prefix="/optimize/places", tags=["Discovery"])


@router.post("/discover",response_model=DiscoveryResponse)
async def discover_city_places(payload: DiscoveryRequest) -> DiscoveryResponse:
    return await discover_places(payload)