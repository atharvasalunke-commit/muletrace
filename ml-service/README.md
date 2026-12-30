# MuleTrace ML Service

Python FastAPI service returning a risk score on `POST /score` (port `8000`).

## Run locally (from `ml-service/`)

```powershell
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\uvicorn app:app --port 8000
```

## Test

```powershell
.venv\Scripts\pytest
```

Stage 1 uses a rule stub (`rule-stub-1`) matching the backup rule in `docs/design.md`.
The dataset goes in `ml-service/data/` and is gitignored (never committed).
