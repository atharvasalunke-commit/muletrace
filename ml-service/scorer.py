"""Model loading, XGBoost scoring, exact TreeSHAP reasons, and stub fallback.

Uses XGBoost's native TreeSHAP (`pred_contribs=True`) for fast, exact per-feature
contributions without extra runtime dependencies or Python-version friction.
"""

from pathlib import Path
import os
from typing import Any

import numpy as np
import xgboost as xgb

from features import FEATURE_NAMES

DEFAULT_MODEL_PATH = Path(__file__).resolve().parent / "model" / "xgb_model.json"
MODEL_VERSION = "xgb-1"
STUB_VERSION = "rule-stub-1"
FLAG_FAN_OUT = 4
FLAG_OUT_IN_RATIO = 0.6
REASON_THRESHOLD = 0.50


def format_reason(name: str, value: float | int) -> str:
    """Turn a feature name and value into a plain-English reason sentence."""
    if name == "out_in_ratio_24h":
        return f"Sent out {round(float(value) * 100)}% of the money received in 24 hours"
    if name == "amount_in_ratio_24h":
        return f"This transfer is {round(float(value) * 100)}% of money received in 24 hours"
    if name == "fan_out_24h":
        return f"Paid {int(value)} different accounts in 24 hours"
    if name == "fan_in_24h":
        return f"Received money from {int(value)} different accounts in 24 hours"
    if name == "out_count_24h":
        return f"Made {int(value)} outgoing transfers in 24 hours"
    if name == "receiver_fan_in_24h":
        return f"Receiver was paid by {int(value)} different accounts in 24 hours"
    return f"{name}={value}"


def stub_score(features: dict[str, Any]) -> tuple[float, list[str], str]:
    """Fallback rule matching docs/design.md when no trained model file exists."""
    if (
        features["fan_out_24h"] >= FLAG_FAN_OUT
        and features["out_in_ratio_24h"] >= FLAG_OUT_IN_RATIO
    ):
        reasons = [
            format_reason("out_in_ratio_24h", features["out_in_ratio_24h"]),
            format_reason("fan_out_24h", features["fan_out_24h"]),
        ]
        return 0.90, reasons, STUB_VERSION
    return 0.10, [], STUB_VERSION


class MuleScorer:
    """Loads an XGBoost model if present; otherwise falls back to `stub_score`."""

    def __init__(self, model_path: Path = DEFAULT_MODEL_PATH, mode: str | None = None) -> None:
        self.model_path = Path(model_path)
        self.mode = (mode if mode is not None else os.getenv("MULETRACE_MODE", "xgb")).strip().lower()
        self.booster: xgb.Booster | None = None
        if self.mode != "rule" and self.model_path.exists():
            booster = xgb.Booster()
            booster.load_model(str(self.model_path))
            self.booster = booster

    @property
    def is_model_loaded(self) -> bool:
        return self.booster is not None

    def score(self, features: dict[str, float | int]) -> tuple[float, list[str], str]:
        if self.booster is None:
            return stub_score(features)

        row = np.array(
            [[float(features[name]) for name in FEATURE_NAMES]], dtype=np.float32
        )
        dmatrix = xgb.DMatrix(row, feature_names=list(FEATURE_NAMES))

        prob = float(self.booster.predict(dmatrix)[0])
        prob = max(0.0, min(1.0, prob))

        reasons: list[str] = []
        if prob >= REASON_THRESHOLD:
            # Last column of pred_contribs is the bias term; first 6 align with FEATURE_NAMES.
            contribs = self.booster.predict(dmatrix, pred_contribs=True)[0][: len(FEATURE_NAMES)]
            ranked = sorted(
                zip(FEATURE_NAMES, contribs),
                key=lambda item: float(item[1]),
                reverse=True,
            )
            for name, contrib in ranked:
                if float(contrib) <= 0:
                    continue
                reasons.append(format_reason(name, features[name]))
                if len(reasons) == 2:
                    break

        return prob, reasons, MODEL_VERSION
