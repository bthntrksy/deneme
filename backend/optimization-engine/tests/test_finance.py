from decimal import Decimal
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.finance import ExpenseItem, SettlementRequest
from app.services.finance.settlement import calculate_min_transfers

client = TestClient(app)


def test_chain_debt_simplifies_to_single_transfer():
    # Kaan, Yusuf icin 100 TL oder; Yusuf da Batu icin 100 TL oder.
    # Zincirleme 2 transfer yerine tek transferle (Batu -> Kaan 100 TL) kapanmali.
    request = SettlementRequest(
        currency="TRY",
        expenses=[
            ExpenseItem(
                payer_id="kaan",
                amount=Decimal("200.00"),
                split_between=["kaan", "yusuf"],
            ),
            ExpenseItem(
                payer_id="yusuf",
                amount=Decimal("200.00"),
                split_between=["yusuf", "batu"],
            ),
        ],
    )

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 1
    assert result.transfers[0].from_user_id == "batu"
    assert result.transfers[0].to_user_id == "kaan"
    assert result.transfers[0].amount == Decimal("100.00")


def test_equal_split_handles_cent_rounding_without_loss():
    request = SettlementRequest(
        currency="TRY",
        expenses=[
            ExpenseItem(
                payer_id="kaan",
                amount=Decimal("100.00"),
                split_between=["kaan", "yusuf", "batu"],
            )
        ],
    )

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 2
    total_transferred = sum((t.amount for t in result.transfers), Decimal("0.00"))
    assert total_transferred == Decimal("66.66")
    assert sum((b.net_balance for b in result.balances), Decimal("0.00")) == Decimal("0.00")


def test_finance_settlement_endpoint_custom_shares():
    payload = {
        "currency": "TRY",
        "expenses": [
            {
                "payer_id": 1,
                "amount": "150.00",
                "custom_shares": [
                    {"user_id": 1, "amount": "50.00"},
                    {"user_id": 2, "amount": "100.00"},
                ],
            }
        ],
    }

    response = client.post("/internal/v1/finance/settlement", json=payload)

    assert response.status_code == 200
    data = response.json()
    assert data["total_transfer_count"] == 1
    assert data["transfers"][0]["from_user_id"] == 2
    assert data["transfers"][0]["to_user_id"] == 1
    assert Decimal(str(data["transfers"][0]["amount"])) == Decimal("100.00")


def test_finance_settlement_endpoint_rejects_mismatched_shares():
    payload = {
        "currency": "TRY",
        "expenses": [
            {
                "payer_id": 1,
                "amount": "100.00",
                "custom_shares": [
                    {"user_id": 1, "amount": "40.00"},
                    {"user_id": 2, "amount": "40.00"},
                ],
            }
        ],
    }

    response = client.post("/internal/v1/finance/settlement", json=payload)

    assert response.status_code == 422