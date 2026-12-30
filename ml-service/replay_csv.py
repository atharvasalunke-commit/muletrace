"""Replay real labeled IBM AML HI-Small rows (or any external CSV) live into MuleTrace.

Reads directly from `ml-service/data/HI-Small_Trans.csv` (gitignored) — never commits the dataset.
Works with RBAC (`maker:maker-demo` default) and sends an `Idempotency-Key` header on every transfer.

Examples:
  # Dry run (prints the exact IBM cluster that will be sent, no backend needed)
  .venv\\Scripts\\python replay_csv.py --dry-run

  # Live replay into Spring Boot backend (:8080) in front of judges
  .venv\\Scripts\\python replay_csv.py --url http://localhost:8080 --delay 1.5

  # Replay ANY custom external CSV (columns: id,from_id,to_id,amount,type)
  .venv\\Scripts\\python replay_csv.py --csv bank_export.csv --url http://localhost:8080
"""

import argparse
import csv
import time
from pathlib import Path

import httpx

DEFAULT_IBM_PATH = Path(__file__).resolve().parent / "data" / "HI-Small_Trans.csv"

# Real labeled USD fan-out cluster found in HI-Small_Trans.csv:
#   Suspect: ('024515', '80EBB2100') | 1 inflow $64,122.39 -> 6 labeled laundering outflows ($49,836.22, ratio 0.78)
IBM_SUSPECT = ("024515", "80EBB2100")
# Maps IBM account hashes cleanly onto MuleTrace's seeded accounts (1=Victim, 2=C, 3..7,8=mules)
IBM_ACCOUNT_MAP = {
    ("034098", "80EBB10E0"): 1,   # Victim
    ("024515", "80EBB2100"): 2,   # Suspect (C)
    ("011974", "8081B28A0"): 3,   # M1
    ("0223635", "8096E38C0"): 4,  # M2
    ("008354", "80DF9F310"): 5,   # M3
    ("019474", "810186B20"): 6,   # M4
    ("001", "800A8C770"): 7,      # M5
    ("0111764", "8091C3710"): 8,  # Asha / 6th receiver
}


def load_ibm_cluster(csv_path: Path) -> list[dict]:
    if not csv_path.exists():
        raise FileNotFoundError(f"IBM dataset not found at {csv_path}")
    events = []
    idx = 0
    with csv_path.open(newline="", encoding="utf-8") as f:
        reader = csv.reader(f)
        next(reader)
        for ts, fb, fa, tb, ta, ar, rc, ap, pc, pf, il in reader:
            if pc != "US Dollar" or rc != "US Dollar":
                continue
            fk = (fb, fa)
            tk = (tb, ta)
            if tk == IBM_SUSPECT and fk in IBM_ACCOUNT_MAP:
                idx += 1
                events.append({
                    "key": f"ibm-in-{ts}-{idx}",
                    "ts": ts,
                    "from": IBM_ACCOUNT_MAP[fk],
                    "to": IBM_ACCOUNT_MAP[tk],
                    "amount": round(float(ap), 2),
                    "type": "TRANSFER",
                    "label": int(il),
                    "raw": f"{fb}/{fa} -> {tb}/{ta} ({pf})",
                })
            elif fk == IBM_SUSPECT and tk in IBM_ACCOUNT_MAP and il == "1":
                idx += 1
                events.append({
                    "key": f"ibm-out-{ts}-{idx}",
                    "ts": ts,
                    "from": IBM_ACCOUNT_MAP[fk],
                    "to": IBM_ACCOUNT_MAP[tk],
                    "amount": round(float(ap), 2),
                    "type": "TRANSFER",
                    "label": int(il),
                    "raw": f"{fb}/{fa} -> {tb}/{ta} ({pf})",
                })
    events.sort(key=lambda e: e["ts"])
    return events


def load_custom_csv(csv_path: Path) -> list[dict]:
    events = []
    with csv_path.open(newline="", encoding="utf-8") as f:
        for i, row in enumerate(csv.DictReader(f), start=1):
            tx_type = (row.get("type") or "TRANSFER").strip().upper()
            to_val = row.get("to_id")
            events.append({
                "key": f"csv-{row.get('id') or i}",
                "ts": row.get("timestamp", ""),
                "from": int(row["from_id"]),
                "to": None if (tx_type == "WITHDRAWAL" or not to_val) else int(to_val),
                "amount": round(float(row["amount"]), 2),
                "type": tx_type,
                "label": int(row["is_laundering"]) if row.get("is_laundering") else None,
                "raw": f"row #{i}",
            })
    return events


def main() -> None:
    parser = argparse.ArgumentParser(description="Replay IBM HI-Small or custom CSV into MuleTrace")
    parser.add_argument("--csv", type=Path, default=None, help="Custom CSV (id,from_id,to_id,amount,type)")
    parser.add_argument("--ibm-csv", type=Path, default=DEFAULT_IBM_PATH, help="Path to HI-Small_Trans.csv")
    parser.add_argument("--url", default="http://localhost:8080", help="MuleTrace backend URL")
    parser.add_argument("--user", default="maker", help="RBAC username")
    parser.add_argument("--password", default="maker-demo", help="RBAC password")
    parser.add_argument("--delay", type=float, default=1.5, help="Seconds between transfers")
    parser.add_argument("--dry-run", action="store_true", help="Print events without sending")
    args = parser.parse_args()

    events = load_custom_csv(args.csv) if args.csv else load_ibm_cluster(args.ibm_csv)
    print(f"Loaded {len(events)} events ({'custom CSV' if args.csv else 'IBM HI-Small real cluster'}).")

    if args.dry_run:
        for e in events:
            print(f"  {e['ts']} | {e['from']} -> {e['to']} | {e['amount']:>10.2f} | label={e['label']} | {e['raw']}")
        return

    with httpx.Client(base_url=args.url, auth=(args.user, args.password), timeout=10.0) as client:
        for e in events:
            payload = {"from": e["from"], "to": e["to"], "amount": e["amount"], "type": e["type"]}
            res = client.post(
                "/api/transfers",
                json=payload,
                headers={"Idempotency-Key": e["key"]},
            )
            res.raise_for_status()
            body = res.json()
            print(
                f"tx #{body['id']} | {body['fromName']} -> {body['toName'] or 'CASH OUT'} "
                f"| {body['amount']:>10.2f} | {body['status']} | score={body['riskScore']} "
                f"| key={e['key']}"
            )
            if args.delay > 0:
                time.sleep(args.delay)


if __name__ == "__main__":
    main()
