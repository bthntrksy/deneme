import heapq
from decimal import Decimal
from uuid import UUID

from app.schemas.finance import (
    MinTransferRequest,
    MinTransferResponse,
    TransferInstruction,
)

EXACT_SOLVER_MAX_PARTICIPANTS = 15

CENT = Decimal("0.01")


def _to_cents(amount: Decimal) -> int:
    return int((amount * 100).to_integral_value())


def _cents_to_decimal(cents: int) -> Decimal:
    return (Decimal(cents) / Decimal(100)).quantize(CENT)


def _greedy_settle(entries: list[tuple[UUID, int]]) -> list[TransferInstruction]:
    creditors = [(-cents, uid) for uid, cents in entries if cents > 0]
    debtors = [(cents, uid) for uid, cents in entries if cents < 0]
    heapq.heapify(creditors)
    heapq.heapify(debtors)

    transfers: list[TransferInstruction] = []

    while creditors and debtors:
        neg_credit, creditor_id = heapq.heappop(creditors)
        neg_debt, debtor_id = heapq.heappop(debtors)

        credit = -neg_credit
        debt = -neg_debt
        amount = min(credit, debt)

        transfers.append(
            TransferInstruction(
                from_user_id=debtor_id,
                to_user_id=creditor_id,
                amount=_cents_to_decimal(amount),
            )
        )

        if credit > amount:
            heapq.heappush(creditors, (-(credit - amount), creditor_id))
        if debt > amount:
            heapq.heappush(debtors, (-(debt - amount), debtor_id))

    return transfers


def _max_zero_sum_groups(amounts: list[int]) -> list[list[int]]:
    n = len(amounts)
    size = 1 << n

    subset_sum = [0] * size
    for mask in range(1, size):
        low_bit = mask & -mask
        idx = low_bit.bit_length() - 1
        subset_sum[mask] = subset_sum[mask ^ low_bit] + amounts[idx]

    best = [0] * size
    for mask in range(1, size):
        top = 0
        rest = mask
        while rest:
            low_bit = rest & -rest
            if best[mask ^ low_bit] > top:
                top = best[mask ^ low_bit]
            rest ^= low_bit
        best[mask] = top + (1 if subset_sum[mask] == 0 else 0)

    order: list[int] = []
    mask = size - 1
    while mask:
        target = best[mask] - (1 if subset_sum[mask] == 0 else 0)
        rest = mask
        while rest:
            low_bit = rest & -rest
            if best[mask ^ low_bit] == target:
                order.append(low_bit.bit_length() - 1)
                mask ^= low_bit
                break
            rest ^= low_bit
    order.reverse()

    groups: list[list[int]] = []
    current: list[int] = []
    running = 0
    for idx in order:
        current.append(idx)
        running += amounts[idx]
        if running == 0:
            groups.append(current)
            current = []

    return groups


def calculate_min_transfers(request: MinTransferRequest) -> MinTransferResponse:
    entries: list[tuple[UUID, int]] = [
        (item.user_id, _to_cents(item.net_balance))
        for item in request.balances
        if item.net_balance != 0
    ]

    if len(entries) <= EXACT_SOLVER_MAX_PARTICIPANTS:
        groups = _max_zero_sum_groups([cents for _, cents in entries])
        transfers: list[TransferInstruction] = []
        for group in groups:
            transfers.extend(_greedy_settle([entries[i] for i in group]))
    else:
        transfers = _greedy_settle(entries)

    return MinTransferResponse(
        group_id=request.group_id,
        currency=request.currency,
        transfers=transfers,
        total_transfer_count=len(transfers),
    )
