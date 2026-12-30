import json
from pathlib import Path

import pytest

from features import FEATURE_NAMES, compute_features

REPO_ROOT = Path(__file__).resolve().parents[2]
FEATURE_CASES_PATH = REPO_ROOT / "contracts" / "feature-cases.json"
TOLERANCE = 0.0001


def load_cases() -> list[dict]:
    data = json.loads(FEATURE_CASES_PATH.read_text(encoding="utf-8"))
    return data["cases"]


@pytest.mark.parametrize("case", load_cases(), ids=lambda c: c["name"])
def test_shared_feature_contract(case: dict) -> None:
    actual = compute_features(case["transactions"], case["scoreTransactionId"])
    expected = case["expected"]

    assert set(actual.keys()) == set(FEATURE_NAMES)
    for name in FEATURE_NAMES:
        if isinstance(expected[name], int) and name not in (
            "out_in_ratio_24h",
            "amount_in_ratio_24h",
        ):
            assert actual[name] == expected[name], f"{name} mismatch"
        else:
            assert actual[name] == pytest.approx(expected[name], abs=TOLERANCE), (
                f"{name} mismatch: got {actual[name]}, expected {expected[name]}"
            )
