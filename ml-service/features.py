"""Exact 24-hour sender/receiver feature formulas shared with backend/.

See contracts/README.md and contracts/feature-cases.json for the contract.
Do not change these formulas unless both teammates agree and update contracts/.
"""

from datetime import datetime, timedelta, timezone
from decimal import Decimal
from typing import Any

RATIO_CAP = Decimal("10")
WINDOW = timedelta(hours=24)

FEATURE_NAMES = (
    "out_in_ratio_24h",
    "amount_in_ratio_24h",
    "fan_out_24h",
    "fan_in_24h",
    "out_count_24h",
    "receiver_fan_in_24h",
)


def parse_utc(timestamp: str) -> datetime:
    """Parse an ISO-8601 UTC string (e.g. '2026-12-30T10:00:00Z') to datetime."""
    dt = datetime.fromisoformat(timestamp.replace("Z", "+00:00"))
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def compute_features(
    transactions: list[dict[str, Any]], score_transaction_id: int
) -> dict[str, float | int]:
    """Compute the 6 risk features for `score_transaction_id`.

    Rules from contracts/README.md:
    - Window: [target.createdAt - 24h, target.createdAt], both ends included.
    - Later ids (id > score_transaction_id) are ignored.
    - Never uses the current wall clock.
    - Only COMPLETED transactions count.
    - Money out = sender's TRANSFER + WITHDRAWAL amounts.
    - Money in  = TRANSFER amounts received by the sender.
    - fan_out_24h and out_count_24h count TRANSFERs only.
    - receiver_fan_in_24h counts distinct senders who transferred to this receiver.
    - Ratios are capped at 10; 0 if money in is 0; never rounded.
    """
    target = next(
        (tx for tx in transactions if tx["id"] == score_transaction_id), None
    )
    if target is None:
        raise ValueError(f"Transaction {score_transaction_id} not found")
    if target["type"] != "TRANSFER" or target["to"] is None:
        raise ValueError("Only TRANSFER transactions can be scored")

    sender = target["from"]
    receiver = target["to"]
    target_time = parse_utc(target["createdAt"])
    window_start = target_time - WINDOW
    target_amount = Decimal(str(target["amount"]))

    money_in = Decimal("0")
    money_out = Decimal("0")
    fan_out_receivers: set[Any] = set()
    fan_in_senders: set[Any] = set()
    out_count = 0
    receiver_fan_in_senders: set[Any] = set()

    for tx in transactions:
        if tx["status"] != "COMPLETED":
            continue
        if tx["id"] > score_transaction_id:
            continue

        tx_time = parse_utc(tx["createdAt"])
        if tx_time < window_start or tx_time > target_time:
            continue

        amount = Decimal(str(tx["amount"]))
        is_transfer = tx["type"] == "TRANSFER"

        if tx["from"] == sender:
            # Withdrawals count as money out, but NOT in fan_out or out_count.
            money_out += amount
            if is_transfer and tx["to"] is not None:
                fan_out_receivers.add(tx["to"])
                out_count += 1

        if is_transfer and tx["to"] == sender:
            money_in += amount
            fan_in_senders.add(tx["from"])

        if is_transfer and tx["to"] == receiver:
            receiver_fan_in_senders.add(tx["from"])

    if money_in == 0:
        out_in_ratio = Decimal("0")
        amount_in_ratio = Decimal("0")
    else:
        out_in_ratio = min(money_out / money_in, RATIO_CAP)
        amount_in_ratio = min(target_amount / money_in, RATIO_CAP)

    return {
        "out_in_ratio_24h": float(out_in_ratio),
        "amount_in_ratio_24h": float(amount_in_ratio),
        "fan_out_24h": len(fan_out_receivers),
        "fan_in_24h": len(fan_in_senders),
        "out_count_24h": out_count,
        "receiver_fan_in_24h": len(receiver_fan_in_senders),
    }
