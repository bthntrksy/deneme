from decimal import Decimal
from uuid import UUID

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.schemas.finance import MinTransferRequest, MinTransferResponse, NetBalance
from app.services.finance.settlement import calculate_min_transfers

client = TestClient(app)

ENDPOINT = "/internal/v1/optimize/finance/min-transfer"
GROUP_ID = UUID(int=999)


def _uid(n: int) -> UUID:
    return UUID(int=n)


def _request(amounts: list[str], currency: str = "TRY") -> MinTransferRequest:
    return MinTransferRequest(
        group_id=GROUP_ID,
        currency=currency,
        balances=[
            NetBalance(user_id=_uid(i + 1), net_balance=Decimal(amount))
            for i, amount in enumerate(amounts)
        ],
    )


def _assert_fully_settled(request: MinTransferRequest, result: MinTransferResponse) -> None:
    remaining = {b.user_id: b.net_balance for b in request.balances}
    for transfer in result.transfers:
        assert transfer.amount > 0
        remaining[transfer.from_user_id] += transfer.amount
        remaining[transfer.to_user_id] -= transfer.amount
    assert all(value == Decimal("0") for value in remaining.values())


def test_chain_debt_collapses_to_single_transfer():
    request = _request(["100.00", "0.00", "-100.00"])

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 1
    assert result.transfers[0].from_user_id == _uid(3)
    assert result.transfers[0].to_user_id == _uid(1)
    assert result.transfers[0].amount == Decimal("100.00")
    assert result.group_id == GROUP_ID
    assert result.currency == "TRY"


def test_exact_solver_beats_plain_greedy():
    request = _request(["4.00", "3.00", "3.00", "-6.00", "-4.00"])

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 3
    _assert_fully_settled(request, result)


def test_independent_pairs_settle_with_one_transfer_each():
    request = _request(["50.25", "-50.25", "10.10", "-10.10", "7.00", "-7.00"])

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 3
    _assert_fully_settled(request, result)


def test_all_zero_balances_produce_no_transfers():
    request = _request(["0.00", "0.00", "0.00"])

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 0
    assert result.transfers == []


def test_cent_amounts_are_preserved():
    request = _request(["66.67", "-33.33", "-33.34"])

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 2
    _assert_fully_settled(request, result)


def test_large_group_falls_back_to_greedy_and_still_settles():
    amounts = ["190.00"] + ["-10.00"] * 19
    request = _request(amounts)

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == 19
    _assert_fully_settled(request, result)


def test_rejects_non_zero_sum():
    with pytest.raises(ValidationError):
        _request(["100.00", "-99.99"])


def test_rejects_duplicate_user():
    with pytest.raises(ValidationError):
        MinTransferRequest(
            group_id=GROUP_ID,
            currency="TRY",
            balances=[
                NetBalance(user_id=_uid(1), net_balance=Decimal("10.00")),
                NetBalance(user_id=_uid(1), net_balance=Decimal("-10.00")),
            ],
        )


def test_rejects_more_than_two_decimals():
    with pytest.raises(ValidationError):
        _request(["10.005", "-10.005"])


def test_rejects_empty_balances():
    with pytest.raises(ValidationError):
        MinTransferRequest(group_id=GROUP_ID, currency="TRY", balances=[])


def test_endpoint_returns_min_transfers():
    payload = {
        "group_id": str(GROUP_ID),
        "currency": "EUR",
        "balances": [
            {"user_id": str(_uid(1)), "net_balance": "150.00"},
            {"user_id": str(_uid(2)), "net_balance": "-100.00"},
            {"user_id": str(_uid(3)), "net_balance": "-50.00"},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 200
    data = response.json()
    assert data["group_id"] == str(GROUP_ID)
    assert data["currency"] == "EUR"
    assert data["total_transfer_count"] == 2
    received = sum(
        Decimal(str(t["amount"])) for t in data["transfers"] if t["to_user_id"] == str(_uid(1))
    )
    assert received == Decimal("150.00")


def test_endpoint_rejects_non_zero_sum():
    payload = {
        "group_id": str(GROUP_ID),
        "currency": "TRY",
        "balances": [
            {"user_id": str(_uid(1)), "net_balance": "100.00"},
            {"user_id": str(_uid(2)), "net_balance": "-40.00"},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 422


def test_endpoint_rejects_unsupported_currency():
    payload = {
        "group_id": str(GROUP_ID),
        "currency": "GBP",
        "balances": [
            {"user_id": str(_uid(1)), "net_balance": "10.00"},
            {"user_id": str(_uid(2)), "net_balance": "-10.00"},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 422


def test_endpoint_rejects_invalid_user_id():
    payload = {
        "group_id": str(GROUP_ID),
        "currency": "TRY",
        "balances": [
            {"user_id": "kaan", "net_balance": "10.00"},
            {"user_id": str(_uid(2)), "net_balance": "-10.00"},
        ],
    }

    response = client.post(ENDPOINT, json=payload)

    assert response.status_code == 422
