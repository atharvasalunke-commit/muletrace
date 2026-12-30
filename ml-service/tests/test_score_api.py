import json
from pathlib import Path

from fastapi.testclient import TestClient

from app import app

REPO_ROOT = Path(__file__).resolve().parents[2]
SCORE_REQUEST_PATH = REPO_ROOT / "contracts" / "score-request.json"
SCORE_RESPONSE_PATH = REPO_ROOT / "contracts" / "score-response.json"

client = TestClient(app)


def test_score_matches_contract_shape_and_flags_demo() -> None:
    request_payload = json.loads(SCORE_REQUEST_PATH.read_text(encoding="utf-8"))
    expected_shape = json.loads(SCORE_RESPONSE_PATH.read_text(encoding="utf-8"))

    response = client.post("/score", json=request_payload)
    assert response.status_code == 200

    body = response.json()
    assert set(body.keys()) == set(expected_shape.keys())
    assert body["transactionId"] == request_payload["transactionId"]
    assert isinstance(body["riskScore"], float)
    assert 0.0 <= body["riskScore"] <= 1.0
    assert body["riskScore"] >= 0.80
    assert isinstance(body["reasons"], list) and len(body["reasons"]) > 0
    assert all(isinstance(r, str) for r in body["reasons"])
    assert isinstance(body["modelVersion"], str) and body["modelVersion"]


def test_score_low_risk_transfer_is_not_flagged() -> None:
    payload = {
        "transactionId": 2,
        "features": {
            "out_in_ratio_24h": 0.16,
            "amount_in_ratio_24h": 0.16,
            "fan_out_24h": 1,
            "fan_in_24h": 1,
            "out_count_24h": 1,
            "receiver_fan_in_24h": 1,
        },
    }
    response = client.post("/score", json=payload)
    assert response.status_code == 200

    body = response.json()
    assert body["transactionId"] == 2
    assert body["riskScore"] < 0.80
    assert body["reasons"] == []


def test_score_rejects_missing_feature() -> None:
    response = client.post(
        "/score",
        json={"transactionId": 1, "features": {"out_in_ratio_24h": 0.5}},
    )
    assert response.status_code == 422
