# MuleTrace

When someone is scammed, the money reaches one account and is quickly split across "mule"
accounts. MuleTrace watches transfers, spots an account passing scam money on, traces how
much reached each account, freezes the main suspect and holds only the scam amount in the
others.

**All data is simulated.** There is no connection to any real bank or UPI.

Built for Hack-Mas. Detecting mule accounts is not new (RBI's MuleHunter.ai does it). Our
focus is tracing the money and holding only part of a balance (aligned with RBI's 27 Nov
2026 temporary-hold direction, effective 1 July 2027).

- Design: [`docs/design.md`](docs/design.md)
- API contracts: [`contracts/`](contracts/README.md)
- Rules for the two AI agents: [`AGENTS.md`](AGENTS.md)
- Real bugs & learnings: [`docs/challenges.md`](docs/challenges.md)

![MuleTrace Dashboard](docs/dashboard.png)

## Scale, Safety & 3-Step Rollout (Added 30 Dec)

- **Speed & Concurrency:** Apache Kafka (`muletrace.transfers`) event stream + Redis 24h rolling sorted-set counters + MySQL pessimistic row locks (`SELECT ... FOR UPDATE`, ordered by account ID) + optional `Idempotency-Key` header on `POST /api/transfers`.
- **Security (RBAC):** Spring Security stateless HTTP Basic with BCrypt demo roles (override via env vars `MULETRACE_*_PASSWORD`):
  - `viewer` / `viewer-demo` — read-only dashboard & audit trail
  - `maker` / `maker-demo` — simulator, allowlist, Co-pilot `Approve Hold`, **Request Release**
  - `checker` / `checker-demo` — approve/reject Maker-Checker requests, rollout modes, direct `Release`
  - `admin` / `admin-demo` — all roles *(still blocked from approving its own Maker request!)*
- **Maker-Checker Release:** `MAKER` submits `POST /api/cases/{id}/release-requests`; a *different* `CHECKER`/`ADMIN` approves (`maker != checker` enforced server-side).
- **Immutable Audit Log:** Append-only `audit_logs` table protected by MySQL `BEFORE UPDATE` and `BEFORE DELETE` triggers.
- **Allowlists:** Verified employers/merchants (`POST /api/allowlist`) are skipped on salary day with `ALLOWLIST_SKIP` logged.
- **3-Step Safe Rollout Modes:** `SHADOW` (log alert only, ₹0 held) → `COPILOT` (wait for analyst `Approve Hold`) → `AUTO_HOLD` (automatic freeze & partial holds).

## Run Full Stack Locally

Needs Java 25 and Docker Desktop:

```bash
docker compose up -d          # MySQL 8.4 (:3308), Redis 7 (:6379), Kafka 3.9 KRaft (:9092)
# wait ~25s, then create test DB once:
docker exec muletrace-mysql mysql -uroot -proot-local -e \
  "CREATE DATABASE IF NOT EXISTS muletrace_test; GRANT ALL ON muletrace_test.* TO 'muletrace'@'%'"

cd backend
DB_PASSWORD=muletrace-local ./mvnw spring-boot:run   # http://localhost:8080
```

Tests (requires MySQL, Redis, and Kafka running):

```bash
cd backend
DB_PASSWORD=muletrace-local ./mvnw -B verify
```

ML service (optional — see [`ml-service/README.md`](ml-service/README.md)):

```bash
cd ml-service
.venv\Scripts\uvicorn app:app --port 8000
```
