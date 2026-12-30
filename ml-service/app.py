"""FastAPI risk scoring service.

Contract: POST /score on port 8000.
Uses the trained XGBoost model (`ml-service/model/xgb_model.json`) with native
TreeSHAP reasons when available, and falls back to the agreed backup rule when
no model file is present (e.g. in CI).
"""

from fastapi import FastAPI
from pydantic import BaseModel, Field

from scorer import MuleScorer

app = FastAPI(title="MuleTrace ML Service")
scorer = MuleScorer()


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


@app.post("/score", response_model=ScoreResponse)
def score_transaction(request: ScoreRequest) -> ScoreResponse:
    risk_score, reasons, model_version = scorer.score(request.features.model_dump())
    return ScoreResponse(
        transactionId=request.transactionId,
        riskScore=risk_score,
        reasons=reasons,
        modelVersion=model_version,
    )
