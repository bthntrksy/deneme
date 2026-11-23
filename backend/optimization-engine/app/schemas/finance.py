from decimal import Decimal
from pydantic import BaseModel, Field, model_validator

UserId = str | int


class ExpenseShare(BaseModel):
    user_id: UserId
    amount: Decimal = Field(..., ge=0)


class ExpenseItem(BaseModel):
    payer_id: UserId
    amount: Decimal = Field(..., gt=0)
    split_between: list[UserId] = Field(default_factory=list)
    custom_shares: list[ExpenseShare] | None = None

    @model_validator(mode="after")
    def validate_split(self) -> "ExpenseItem":
        if self.custom_shares:
            total_shares = sum((s.amount for s in self.custom_shares), Decimal("0"))
            if abs(total_shares - self.amount) > Decimal("0.01"):
                raise ValueError(
                    "custom_shares toplami harcama tutarina esit olmalidir."
                )
        elif not self.split_between:
            raise ValueError(
                "split_between veya custom_shares alanlarindan biri dolu olmalidir."
            )
        return self


class SettlementRequest(BaseModel):
    currency: str = Field(default="TRY", min_length=3, max_length=10)
    expenses: list[ExpenseItem] = Field(default_factory=list)


class UserBalance(BaseModel):
    user_id: UserId
    total_paid: Decimal
    total_owed: Decimal
    net_balance: Decimal


class TransferInstruction(BaseModel):
    from_user_id: UserId
    to_user_id: UserId
    amount: Decimal


class SettlementResponse(BaseModel):
    currency: str
    balances: list[UserBalance]
    transfers: list[TransferInstruction]
    total_transfer_count: int