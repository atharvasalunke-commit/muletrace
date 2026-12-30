"""Train XGBoost on IBM AML HI-Small using the exact 6 MuleTrace features.

Design rules honored:
- Single currency (US Dollar -> US Dollar) so ratios make sense.
- Drops self-transfers (from == to, mostly Reinvestment) and the sparse
  post-simulation tail after 2022/09/10 (where normal traffic stopped).
- Exact rolling 24-hour window features in integer cents matching features.py.
- Strict chronological split (70% train / 15% val / 15% test) — no future leakage.
- Handles ~0.1% class imbalance via scale_pos_weight.
- Reports honest precision, recall, F1, PR-AUC, and demo scam scores (never made up).
"""

from collections import defaultdict, deque
from datetime import datetime, timezone
import csv
import json
from pathlib import Path
import time

import numpy as np
import xgboost as xgb

from features import FEATURE_NAMES
from scorer import MuleScorer

BASE_DIR = Path(__file__).resolve().parent
DATA_PATH = BASE_DIR / "data" / "HI-Small_Trans.csv"
MODEL_DIR = BASE_DIR / "model"
MODEL_PATH = MODEL_DIR / "xgb_model.json"
METRICS_PATH = MODEL_DIR / "metrics.json"
FEATURE_CASES_PATH = BASE_DIR.parent / "contracts" / "feature-cases.json"

WINDOW_SECONDS = 24 * 3600
RATIO_CAP = 10.0
LAST_FULL_DAY = "2022/09/10"
CURRENCY = "US Dollar"


class RollingFeatureTracker:
    """O(1)-amortized rolling 24h feature tracker matching features.py exactly."""

    def __init__(self, window_seconds: int = WINDOW_SECONDS) -> None:
        self.window_seconds = window_seconds
        self.queue: deque[tuple[int, int, int | None, int]] = deque()
        self.money_in: defaultdict[int, int] = defaultdict(int)
        self.money_out: defaultdict[int, int] = defaultdict(int)
        self.out_count: defaultdict[int, int] = defaultdict(int)
        self.in_senders: defaultdict[int, dict[int, int]] = defaultdict(dict)
        self.out_receivers: defaultdict[int, dict[int, int]] = defaultdict(dict)

    def _dec(self, table: defaultdict[int, dict[int, int]], owner: int, peer: int) -> None:
        counts = table[owner]
        new_val = counts[peer] - 1
        if new_val <= 0:
            del counts[peer]
            if not counts:
                del table[owner]
        else:
            counts[peer] = new_val

    def _evict_before(self, cutoff_ts: int) -> None:
        q = self.queue
        while q and q[0][0] < cutoff_ts:
            _, frm, to, amt_cents = q.popleft()
            self.money_out[frm] -= amt_cents
            if self.money_out[frm] == 0:
                del self.money_out[frm]
            if to is not None:
                self.out_count[frm] -= 1
                if self.out_count[frm] == 0:
                    del self.out_count[frm]
                self._dec(self.out_receivers, frm, to)
                self.money_in[to] -= amt_cents
                if self.money_in[to] == 0:
                    del self.money_in[to]
                self._dec(self.in_senders, to, frm)

    def process(
        self, ts_sec: int, frm: int, to: int | None, amt_cents: int
    ) -> tuple[float, float, int, int, int, int] | None:
        """Add event and return the 6 features (None for withdrawals where to is None)."""
        self._evict_before(ts_sec - self.window_seconds)
        self.queue.append((ts_sec, frm, to, amt_cents))

        self.money_out[frm] += amt_cents
        if to is not None:
            self.out_count[frm] += 1
            out_map = self.out_receivers[frm]
            out_map[to] = out_map.get(to, 0) + 1
            self.money_in[to] += amt_cents
            in_map = self.in_senders[to]
            in_map[frm] = in_map.get(frm, 0) + 1

        if to is None:
            return None

        m_in = self.money_in.get(frm, 0)
        if m_in == 0:
            out_in_ratio = 0.0
            amount_in_ratio = 0.0
        else:
            out_in_ratio = min(self.money_out.get(frm, 0) / m_in, RATIO_CAP)
            amount_in_ratio = min(amt_cents / m_in, RATIO_CAP)

        fan_out = len(self.out_receivers.get(frm, ()))
        fan_in = len(self.in_senders.get(frm, ()))
        o_count = self.out_count.get(frm, 0)
        recv_fan_in = len(self.in_senders.get(to, ()))
        return (out_in_ratio, amount_in_ratio, fan_out, fan_in, o_count, recv_fan_in)


def parse_ibm_timestamp(ts: str) -> int:
    # Format: 'YYYY/MM/DD HH:MM'
    return int(
        datetime(
            int(ts[0:4]),
            int(ts[5:7]),
            int(ts[8:10]),
            int(ts[11:13]),
            int(ts[14:16]),
            tzinfo=timezone.utc,
        ).timestamp()
    )


def load_and_sort_rows() -> tuple[list[tuple[int, int, int, int, int]], dict[str, int]]:
    """Read HI-Small USD inter-account transfers through 2022/09/10 and sort by time."""
    acct_ids: dict[tuple[str, str], int] = {}
    rows: list[tuple[int, int, int, int, int]] = []
    stats = {
        "raw_rows": 0,
        "dropped_currency": 0,
        "dropped_tail_after_sep10": 0,
        "dropped_self_transfer": 0,
    }

    with DATA_PATH.open(newline="", encoding="utf-8") as f:
        reader = csv.reader(f)
        next(reader)  # header
        for ts, fb, fa, tb, ta, ar, rc, ap, pc, pf, il in reader:
            stats["raw_rows"] += 1
            if pc != CURRENCY or rc != CURRENCY:
                stats["dropped_currency"] += 1
                continue
            if ts[:10] > LAST_FULL_DAY:
                stats["dropped_tail_after_sep10"] += 1
                continue
            if fb == tb and fa == ta:
                stats["dropped_self_transfer"] += 1
                continue

            fk = (fb, fa)
            tk = (tb, ta)
            fid = acct_ids.get(fk)
            if fid is None:
                fid = len(acct_ids)
                acct_ids[fk] = fid
            tid = acct_ids.get(tk)
            if tid is None:
                tid = len(acct_ids)
                acct_ids[tk] = tid

            amt_cents = int(round(float(ap) * 100))
            if amt_cents <= 0:
                continue
            ts_sec = parse_ibm_timestamp(ts)
            rows.append((ts_sec, fid, tid, amt_cents, 1 if il == "1" else 0))

    stats["kept_rows"] = len(rows)
    stats["unique_accounts"] = len(acct_ids)
    # Python sort is stable; preserves CSV order within the same minute.
    rows.sort(key=lambda r: r[0])
    return rows, stats


def build_feature_matrices(
    rows: list[tuple[int, int, int, int, int]],
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    n = len(rows)
    X = np.empty((n, len(FEATURE_NAMES)), dtype=np.float32)
    y = np.empty(n, dtype=np.int8)
    ts_arr = np.empty(n, dtype=np.int64)
    tracker = RollingFeatureTracker()

    for idx, (ts_sec, fid, tid, amt_cents, label) in enumerate(rows):
        feats = tracker.process(ts_sec, fid, tid, amt_cents)
        assert feats is not None
        X[idx] = feats
        y[idx] = label
        ts_arr[idx] = ts_sec
    return X, y, ts_arr


def eval_at_threshold(y_true: np.ndarray, probs: np.ndarray, threshold: float) -> dict:
    from sklearn.metrics import confusion_matrix, f1_score, precision_score, recall_score

    preds = (probs >= threshold).astype(np.int8)
    tn, fp, fn, tp = confusion_matrix(y_true, preds, labels=[0, 1]).ravel()
    return {
        "threshold": threshold,
        "precision": round(float(precision_score(y_true, preds, zero_division=0)), 4),
        "recall": round(float(recall_score(y_true, preds, zero_division=0)), 4),
        "f1": round(float(f1_score(y_true, preds, zero_division=0)), 4),
        "tp": int(tp),
        "fp": int(fp),
        "fn": int(fn),
        "tn": int(tn),
    }


def evaluate_demo_cases(scorer: MuleScorer) -> dict:
    data = json.loads(FEATURE_CASES_PATH.read_text(encoding="utf-8"))
    results = {}
    for case in data["cases"]:
        if case["name"] in (
            "demo: C's fourth transfer",
            "demo: C's first transfer ignores later ones",
        ):
            prob, reasons, ver = scorer.score(case["expected"])
            results[case["name"]] = {
                "features": case["expected"],
                "riskScore": round(prob, 4),
                "reasons": reasons,
                "modelVersion": ver,
                "flagged_at_0_80": prob >= 0.80,
            }
    return results


def main() -> None:
    t0 = time.perf_counter()
    print(f"Loading {DATA_PATH} ...")
    rows, stats = load_and_sort_rows()
    print(f"Loaded {stats['kept_rows']:,} USD transfers across {stats['unique_accounts']:,} accounts ({time.perf_counter()-t0:.1f}s)")

    t1 = time.perf_counter()
    print("Computing exact rolling 24h features ...")
    X, y, ts_arr = build_feature_matrices(rows)
    del rows
    print(f"Features built in {time.perf_counter()-t1:.1f}s | laundering={int(y.sum()):,} ({y.mean()*100:.3f}%)")

    # Strict chronological split: 70% train / 15% val / 15% test.
    n = len(y)
    train_end = int(n * 0.70)
    val_end = int(n * 0.85)
    # Snap split boundaries forward to next timestamp so identical-minute rows never straddle splits.
    while train_end < n and ts_arr[train_end] == ts_arr[train_end - 1]:
        train_end += 1
    while val_end < n and ts_arr[val_end] == ts_arr[val_end - 1]:
        val_end += 1

    X_train, y_train = X[:train_end], y[:train_end]
    X_val, y_val = X[train_end:val_end], y[train_end:val_end]
    X_test, y_test = X[val_end:], y[val_end:]

    pos = int(y_train.sum())
    neg = int(len(y_train) - pos)
    scale_pos_weight = neg / max(pos, 1)
    print(
        f"Split: train={len(y_train):,} (pos={pos:,}), "
        f"val={len(y_val):,} (pos={int(y_val.sum()):,}), "
        f"test={len(y_test):,} (pos={int(y_test.sum()):,}) | "
        f"scale_pos_weight={scale_pos_weight:.1f}"
    )

    dtrain = xgb.DMatrix(X_train, label=y_train, feature_names=list(FEATURE_NAMES))
    dval = xgb.DMatrix(X_val, label=y_val, feature_names=list(FEATURE_NAMES))
    dtest = xgb.DMatrix(X_test, label=y_test, feature_names=list(FEATURE_NAMES))

    params = {
        "objective": "binary:logistic",
        "eval_metric": "aucpr",
        "max_depth": 5,
        "eta": 0.08,
        "subsample": 0.8,
        "colsample_bytree": 0.9,
        "min_child_weight": 5,
        "scale_pos_weight": scale_pos_weight,
        "tree_method": "hist",
        "seed": 42,
    }

    t2 = time.perf_counter()
    booster = xgb.train(
        params,
        dtrain,
        num_boost_round=400,
        evals=[(dtrain, "train"), (dval, "val")],
        early_stopping_rounds=30,
        verbose_eval=50,
    )
    print(f"Trained in {time.perf_counter()-t2:.1f}s (best_iteration={booster.best_iteration})")

    val_probs = booster.predict(dval)
    test_probs = booster.predict(dtest)

    from sklearn.metrics import average_precision_score

    val_pr_auc = round(float(average_precision_score(y_val, val_probs)), 4)
    test_pr_auc = round(float(average_precision_score(y_test, test_probs)), 4)

    thresholds = [0.50, 0.70, 0.80, 0.90, 0.95]
    test_evals = [eval_at_threshold(y_test, test_probs, th) for th in thresholds]
    val_evals = [eval_at_threshold(y_val, val_probs, th) for th in thresholds]

    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    booster.save_model(str(MODEL_PATH))

    scorer = MuleScorer(MODEL_PATH)
    demo_results = evaluate_demo_cases(scorer)

    metrics = {
        "dataset": "IBM AML HI-Small (HI-Small_Trans.csv)",
        "cleaning": {
            **stats,
            "currency_filter": CURRENCY,
            "last_full_day": LAST_FULL_DAY,
            "laundering_total": int(y.sum()),
            "laundering_rate_pct": round(float(y.mean() * 100), 4),
        },
        "split": {
            "train_rows": int(len(y_train)),
            "train_pos": pos,
            "val_rows": int(len(y_val)),
            "val_pos": int(y_val.sum()),
            "test_rows": int(len(y_test)),
            "test_pos": int(y_test.sum()),
            "scale_pos_weight": round(float(scale_pos_weight), 2),
        },
        "model": {
            "version": "xgb-1",
            "best_iteration": int(booster.best_iteration),
            "val_pr_auc": val_pr_auc,
            "test_pr_auc": test_pr_auc,
            "model_size_kb": round(MODEL_PATH.stat().st_size / 1024, 1),
        },
        "val_thresholds": val_evals,
        "test_thresholds": test_evals,
        "demo_check": demo_results,
    }
    METRICS_PATH.write_text(json.dumps(metrics, indent=2), encoding="utf-8")

    print("\n=== TEST RESULTS (strict chronological holdout) ===")
    print(f"PR-AUC: val={val_pr_auc:.4f}, test={test_pr_auc:.4f}")
    for row in test_evals:
        print(
            f"  cutoff={row['threshold']:.2f} | precision={row['precision']:.4f} "
            f"recall={row['recall']:.4f} f1={row['f1']:.4f} "
            f"(TP={row['tp']} FP={row['fp']} FN={row['fn']})"
        )
    print("\n=== DEMO SCAM CHECK ===")
    print(json.dumps(demo_results, indent=2))


if __name__ == "__main__":
    main()
