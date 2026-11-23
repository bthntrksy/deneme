from collections import defaultdict
from decimal import Decimal, ROUND_HALF_UP
import heapq

from app.schemas.finance import (
    SettlementRequest,
    SettlementResponse,
    TransferInstruction,
    UserBalance,
    UserId,
)


def _to_cents(amount: Decimal) -> int:
    return int((amount * Decimal("100")).to_integral_value(rounding=ROUND_HALF_UP))


def _cents_to_decimal(cents: int) -> Decimal:
    return (Decimal(cents) / Decimal("100")).quantize(Decimal("0.01"))


def calculate_min_transfers(request: SettlementRequest) -> SettlementResponse:
    paid_cents: dict[UserId, int] = defaultdict(int)
    owed_cents: dict[UserId, int] = defaultdict(int)
    participants: list[UserId] = []
    seen: set[UserId] = set()

    def _register(uid: UserId) -> None:
        if uid not in seen:
            seen.add(uid)
            participants.append(uid)

    for expense in request.expenses:
        _register(expense.payer_id)
        amount_cents = _to_cents(expense.amount)
        paid_cents[expense.payer_id] += amount_cents

        if expense.custom_shares:
            for share in expense.custom_shares:
                _register(share.user_id)
                owed_cents[share.user_id] += _to_cents(share.amount)
        else:
            unique_members = list(dict.fromkeys(expense.split_between))
            base_share, remainder = divmod(amount_cents, len(unique_members))
            for idx, member_id in enumerate(unique_members):
                _register(member_id)
                owed_cents[member_id] += base_share + (1 if idx < remainder else 0)

    balances: list[UserBalance] = []
    raw_debtors: list[tuple[UserId, int]] = []
    raw_creditors: list[tuple[UserId, int]] = []

    for uid in participants:
        p = paid_cents[uid]
        o = owed_cents[uid]
        net = p - o
        balances.append(
            UserBalance(
                user_id=uid,
                total_paid=_cents_to_decimal(p),
                total_owed=_cents_to_decimal(o),
                net_balance=_cents_to_decimal(net),
            )
        )
        if net < 0:
            raw_debtors.append((uid, -net))
        elif net > 0:
            raw_creditors.append((uid, net))

    transfers: list[TransferInstruction] = []

    # 1. Asama: Birebir esit borc-alacaklari tek transferde kapat
    creditors_by_amount: dict[int, list[UserId]] = defaultdict(list)
    for uid, amt in raw_creditors:
        creditors_by_amount[amt].append(uid)

    remaining_debtors: list[tuple[int, str, UserId]] = []
    for uid, amt in raw_debtors:
        if creditors_by_amount[amt]:
            creditor_id = creditors_by_amount[amt].pop(0)
            transfers.append(
                TransferInstruction(
                    from_user_id=uid,
                    to_user_id=creditor_id,
                    amount=_cents_to_decimal(amt),
                )
            )
        else:
            heapq.heappush(remaining_debtors, (-amt, str(uid), uid))

    remaining_creditors: list[tuple[int, str, UserId]] = []
    for amt, uids in creditors_by_amount.items():
        for uid in uids:
            heapq.heappush(remaining_creditors, (-amt, str(uid), uid))

    # 2. Asama: Kalanlari en buyuk borclu ve en buyuk alacakli eslestirmesiyle kapat
    while remaining_debtors and remaining_creditors:
        neg_debt, _, debtor_id = heapq.heappop(remaining_debtors)
        neg_credit, _, creditor_id = heapq.heappop(remaining_creditors)

        debt = -neg_debt
        credit = -neg_credit
        transfer_cents = min(debt, credit)

        transfers.append(
            TransferInstruction(
                from_user_id=debtor_id,
                to_user_id=creditor_id,
                amount=_cents_to_decimal(transfer_cents),
            )
        )

        if debt > transfer_cents:
            rem_debt = debt - transfer_cents
            heapq.heappush(remaining_debtors, (-rem_debt, str(debtor_id), debtor_id))
        if credit > transfer_cents:
            rem_credit = credit - transfer_cents
            heapq.heappush(remaining_creditors, (-rem_credit, str(creditor_id), creditor_id))

    return SettlementResponse(
        currency=request.currency,
        balances=balances,
        transfers=transfers,
        total_transfer_count=len(transfers),
    )