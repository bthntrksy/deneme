from fastapi import APIRouter

from app.schemas.finance import MinTransferRequest, MinTransferResponse
from app.services.finance.settlement import calculate_min_transfers

router = APIRouter(prefix="/optimize/finance", tags=["Finance"])


@router.post("/min-transfer", response_model=MinTransferResponse)
async def optimize_min_transfer(payload: MinTransferRequest) -> MinTransferResponse:
    return calculate_min_transfers(payload)
