# MuleTrace ML Service

Python FastAPI service returning a risk score and plain-English reasons on `POST /score` (port `8000`).

## Run locally (from `ml-service/`)

```powershell
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\uvicorn app:app --port 8000
```

## Test

```powershell
.venv\Scripts\pytest -v
```

Tests do not require the dataset or a trained model file (CI-safe). If `model/xgb_model.json`
is missing, `MuleScorer` automatically falls back to the agreed backup rule (`rule-stub-1`).

## Retrain (needs `HI-Small_Trans.csv` in `ml-service/data/`, gitignored)

```powershell
.venv\Scripts\pip install -r requirements-train.txt
.venv\Scripts\python train.py
```

## Stage 2 real results (`model/metrics.json`)

Trained on IBM AML `HI-Small` (same-currency US Dollar, Sep 1–10 2022, self-transfers dropped):
- **1,668,677 transfers**, **1,668 laundering (0.100%)**, strict chronological 70/15/15 split.
- Test holdout (`250,191` rows, `335` laundering): **PR-AUC `0.0096`** (~7.2× random baseline `0.0013`).
- At `0.80` cutoff: **precision `0.0081`**, **recall `0.4299`** (`TP=144, FP=17,725, FN=191`).
- At `0.50` cutoff: **precision `0.0042`**, **recall `0.8060`** (`TP=270, FP=64,278, FN=65`).
- Inference + native TreeSHAP latency: **`2.33 ms/call`**. Model size: **`225.3 KB`**.
- **Demo scam check (honest finding):** Pure `xgb-1` scores C's 4th transfer at **`0.532`** (and C's 1st transfer at **`0.638`**), so it does **not** flag the demo scam at `0.80` because IBM `HI-Small` contains giant corporate hub accounts (`fan_out_24h` mean `754` normal vs `1,078` laundering) unlike a retail mule account. As planned in `docs/design.md`, we should use and openly disclose the backup velocity rule for the live 4-way split demo.
