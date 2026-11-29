import random
import time
from decimal import Decimal
from uuid import UUID

import pytest

from app.schemas.finance import MinTransferRequest, NetBalance
from app.services.finance.settlement import calculate_min_transfers


def _brute_force_min_transfers(balances: list[int]) -> int:
    debts = [b for b in balances if b != 0]

    def search(start: int) -> int:
        while start < len(debts) and debts[start] == 0:
            start += 1
        if start == len(debts):
            return 0
        best = len(debts)
        for other in range(start + 1, len(debts)):
            if debts[start] * debts[other] < 0:
                debts[other] += debts[start]
                best = min(best, 1 + search(start + 1))
                debts[other] -= debts[start]
        return best

    return search(0)


def _random_zero_sum(rng: random.Random, size: int) -> list[int]:
    values = [rng.choice([-1, 1]) * rng.randint(1, 6) * 500 for _ in range(size - 1)]
    values.append(-sum(values))
    return values


def _request(cents: list[int]) -> MinTransferRequest:
    return MinTransferRequest(
        group_id=UUID(int=1),
        currency="TRY",
        balances=[
            NetBalance(user_id=UUID(int=i + 10), net_balance=Decimal(c) / 100)
            for i, c in enumerate(cents)
        ],
    )


@pytest.mark.parametrize("seed", range(150))
def test_matches_exhaustive_search_on_random_groups(seed):
    rng = random.Random(seed)
    cents = _random_zero_sum(rng, rng.randint(2, 8))
    request = _request(cents)

    result = calculate_min_transfers(request)

    assert result.total_transfer_count == _brute_force_min_transfers(cents)
    remaining = {b.user_id: b.net_balance for b in request.balances}
    for transfer in result.transfers:
        assert transfer.amount > 0
        assert transfer.from_user_id != transfer.to_user_id
        remaining[transfer.from_user_id] += transfer.amount
        remaining[transfer.to_user_id] -= transfer.amount
    assert all(value == 0 for value in remaining.values())


def test_full_capacity_group_is_exact_and_fast():
    cents = [3000, -3000, 2000, -2000, 1000, -1000, 500, -500,
             1200, -1200, 900, -900, 700, -300, -400]
    request = _request(cents)

    started = time.perf_counter()
    result = calculate_min_transfers(request)
    elapsed = time.perf_counter() - started

    assert len(cents) == 15
    assert result.total_transfer_count == 15 - 7
    assert elapsed < 2.0
