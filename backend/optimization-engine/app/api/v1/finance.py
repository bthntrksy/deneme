from fastapi import APIRouter

from app.schemas.finance import SettlementRequest, SettlementResponse
from app.services.finance.settlement import calculate_min_transfers

router = APIRouter(prefix="/finance", tags=["Finance"])


@router.post("/settlement", response_model=SettlementResponse)
async def optimize_settlement(payload: SettlementRequest) -> SettlementResponse:
    return calculate_min_transfers(payload)