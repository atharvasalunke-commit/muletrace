"""FastAPI risk scoring service (Stage 1 stub using the agreed rule).

Contract: POST /score on port 8000.
Stage 2 replaces `stub_score` with the trained XGBoost model + SHAP reasons.
"""

from fastapi import FastAPI
from pydantic import BaseModel, Field

app = FastAPI(title="MuleTrace ML Service")

MODEL_VERSION = "rule-stub-1"
FLAG_FAN_OUT = 4
FLAG_OUT_IN_RATIO = 0.6


class Features(BaseModel):
    out_in_ratio_24h: float = Field(ge=0)
    amount_in_ratio_24h: float = Field(ge=0)
    fan_out_24h: int = Field(ge=0)
    fan_in_24h: int = Field(ge=0)
    out_count_24h: int = Field(ge=0)
    receiver_fan_in_24h: int = Field(ge=0)


class ScoreRequest(BaseModel):
    transactionId: int
    features: Features


class ScoreResponse(BaseModel):
    transactionId: int
    riskScore: float = Field(ge=0, le=1)
    reasons: list[str]
    modelVersion: str


def stub_score(features: Features) -> tuple[float, list[str]]:
    """Temporary scorer implementing the backup rule from docs/design.md."""
    if features.fan_out_24h >= FLAG_FAN_OUT and features.out_in_ratio_24h >= FLAG_OUT_IN_RATIO:
        pct = round(features.out_in_ratio_24h * 100)
        return (
            0.90,
            [
                f"Sent out {pct}% of the money received in 24 hours",
                f"Paid {features.fan_out_24h} different accounts in 24 hours",
            ],
        )
    return 0.10, []


@app.post("/score", response_model=ScoreResponse)
def score_transaction(request: ScoreRequest) -> ScoreResponse:
    risk_score, reasons = stub_score(request.features)
    return ScoreResponse(
        transactionId=request.transactionId,
        riskScore=risk_score,
        reasons=reasons,
        modelVersion=MODEL_VERSION,
    )
