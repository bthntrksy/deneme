from decimal import Decimal
from uuid import UUID

from pydantic import BaseModel, Field, model_validator

from app.schemas.common import Currency

CENT = Decimal("0.01")


class NetBalance(BaseModel):
    user_id: UUID
    net_balance: Decimal


class MinTransferRequest(BaseModel):
    group_id: UUID
    currency: Currency
    balances: list[NetBalance] = Field(..., min_length=1)

    @model_validator(mode="after")
    def validate_balances(self) -> "MinTransferRequest":
        seen: set[UUID] = set()
        total = Decimal("0")

        for item in self.balances:
            if item.user_id in seen:
                raise ValueError(
                    f"Ayni kullanici birden fazla kez gonderildi: {item.user_id}"
                )
            seen.add(item.user_id)

            if not item.net_balance.is_finite():
                raise ValueError("net_balance sonlu bir sayi olmalidir.")
            if item.net_balance != item.net_balance.quantize(CENT):
                raise ValueError(
                    "net_balance en fazla 2 ondalik basamak icermelidir."
                )

            total += item.net_balance

        if total != Decimal("0"):
            raise ValueError(
                f"Sifir toplam kurali ihlal edildi: bakiyelerin toplami {total}"
            )

        return self


class TransferInstruction(BaseModel):
    from_user_id: UUID
    to_user_id: UUID
    amount: Decimal


class MinTransferResponse(BaseModel):
    group_id: UUID
    currency: Currency
    transfers: list[TransferInstruction]
    total_transfer_count: int