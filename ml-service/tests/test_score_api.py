import json
from pathlib import Path

from fastapi.testclient import TestClient

from app import app
from scorer import STUB_VERSION, MuleScorer
from train import RollingFeatureTracker
from features import FEATURE_NAMES, compute_features, parse_utc

REPO_ROOT = Path(__file__).resolve().parents[2]
SCORE_REQUEST_PATH = REPO_ROOT / "contracts" / "score-request.json"
SCORE_RESPONSE_PATH = REPO_ROOT / "contracts" / "score-response.json"
FEATURE_CASES_PATH = REPO_ROOT / "contracts" / "feature-cases.json"

client = TestClient(app)


def test_score_matches_contract_shape() -> None:
    request_payload = json.loads(SCORE_REQUEST_PATH.read_text(encoding="utf-8"))
    expected_shape = json.loads(SCORE_RESPONSE_PATH.read_text(encoding="utf-8"))

    response = client.post("/score", json=request_payload)
    assert response.status_code == 200

    body = response.json()
    assert set(body.keys()) == set(expected_shape.keys())
    assert body["transactionId"] == request_payload["transactionId"]
    assert isinstance(body["riskScore"], float)
    assert 0.0 <= body["riskScore"] <= 1.0
    assert isinstance(body["reasons"], list)
    assert all(isinstance(r, str) for r in body["reasons"])
    assert isinstance(body["modelVersion"], str) and body["modelVersion"]


def test_score_rejects_missing_feature() -> None:
    response = client.post(
        "/score",
        json={"transactionId": 1, "features": {"out_in_ratio_24h": 0.5}},
    )
    assert response.status_code == 422


def test_stub_fallback_when_model_file_missing(tmp_path: Path) -> None:
    missing_model = tmp_path / "does_not_exist.json"
    stub_scorer = MuleScorer(model_path=missing_model)
    assert not stub_scorer.is_model_loaded

    high_risk = {
        "out_in_ratio_24h": 0.64,
        "amount_in_ratio_24h": 0.16,
        "fan_out_24h": 4,
        "fan_in_24h": 1,
        "out_count_24h": 4,
        "receiver_fan_in_24h": 1,
    }
    prob, reasons, version = stub_scorer.score(high_risk)
    assert prob == 0.90
    assert version == STUB_VERSION
    assert len(reasons) == 2

    low_risk = {
        "out_in_ratio_24h": 0.16,
        "amount_in_ratio_24h": 0.16,
        "fan_out_24h": 1,
        "fan_in_24h": 1,
        "out_count_24h": 1,
        "receiver_fan_in_24h": 1,
    }
    prob_low, reasons_low, ver_low = stub_scorer.score(low_risk)
    assert prob_low < 0.80
    assert reasons_low == []
    assert ver_low == STUB_VERSION


def test_rule_mode_flags_demo_even_when_model_exists() -> None:
    rule_scorer = MuleScorer(mode="rule")
    assert not rule_scorer.is_model_loaded
    high_risk = {
        "out_in_ratio_24h": 0.64,
        "amount_in_ratio_24h": 0.16,
        "fan_out_24h": 4,
        "fan_in_24h": 1,
        "out_count_24h": 4,
        "receiver_fan_in_24h": 1,
    }
    prob, reasons, version = rule_scorer.score(high_risk)
    assert prob == 0.90
    assert version == STUB_VERSION
    assert len(reasons) == 2


def test_rolling_tracker_matches_contract_features() -> None:
    """Guarantees train.py uses the exact same feature formulas as features.py."""
    data = json.loads(FEATURE_CASES_PATH.read_text(encoding="utf-8"))
    for case in data["cases"]:
        tracker = RollingFeatureTracker()
        target_id = case["scoreTransactionId"]
        result = None
        for tx in case["transactions"]:
            if tx["status"] != "COMPLETED" or tx["id"] > target_id:
                continue
            ts_sec = int(parse_utc(tx["createdAt"]).timestamp())
            amt_cents = int(round(tx["amount"] * 100))
            feats = tracker.process(ts_sec, tx["from"], tx["to"], amt_cents)
            if tx["id"] == target_id:
                result = dict(zip(FEATURE_NAMES, feats))
                break

        expected = compute_features(case["transactions"], target_id)
        for name in FEATURE_NAMES:
            assert abs(result[name] - expected[name]) <= 0.0001, (
                f"{case['name']} {name}: tracker={result[name]} vs features={expected[name]}"
            )
