# How MuleTrace works

MuleTrace spots an account passing on scam money, traces that money across accounts, and holds
only the scam amount. **All data is simulated.**

## 1. The problem

A victim is tricked into paying one account. That account quickly splits the money across "mule"
accounts, which take it out as cash. Freezing only the first account is too late, and freezing
whole accounts also locks people's own money. MuleTrace follows the money and holds just the
traced part.

## 2. The big picture

```mermaid
flowchart LR
    B["Browser<br/>dashboard and pages"] -->|"HTTP + login token"| S["Spring Boot<br/>port 8080"]
    S -->|"accounts, payments, cases"| M[("MySQL 8.4")]
    S -->|"live counters"| R[("Redis")]
    S -->|"POST /score, 500 ms limit"| P["Python model service<br/>port 8000"]
```

| Part | Technology | Its job |
|---|---|---|
| Site and dashboard | HTML, CSS, JavaScript, Cytoscape.js | Shows the money graph and figures; buttons call the API |
| Backend | Java 25, Spring Boot, Spring Security, Spring Data JPA, Flyway | Moves money, applies the rule, traces, holds, logs in users |
| Database | MySQL 8.4 | The one source of truth |
| Counters | Redis 7 | Counts of the last 24 hours, for display only |
| Model | Python, FastAPI, XGBoost | Scores each transfer; the score is shown, not acted on |
| Packaging | Docker Compose | Starts all four services together |
| Checks | JUnit 5, pytest, GitHub Actions | Tests on every push |

## 3. What happens to one payment

```mermaid
sequenceDiagram
    participant C as Browser or simulator
    participant W as Transfer worker
    participant DB as MySQL
    participant ML as Model service
    C->>W: from, to, amount
    W->>DB: move the money and save the row (one transaction)
    Note over W,DB: BLOCKED if the sender is frozen or cannot spend it
    W->>DB: compute 6 features with SQL
    W->>ML: POST /score
    ML-->>W: score (only logged and shown)
    W->>W: rule: paid 4+ accounts AND sent out 60%+ in 24 h
    alt flagged
        W->>DB: trace the money, freeze the suspect, hold the traced amounts, open a case
    end
    W-->>C: saved transaction
```

- **One worker thread** handles all money moves, so two payments can never spend the same money.
- The transfer is **committed before** the model is called, so a slow model loses nothing.
- **Spendable money** is `balance - held_amount`. A `FROZEN` account cannot send anything.
- Money out includes cash withdrawals. Fan-out counts transfers only. Blocked rows are ignored.

## 4. Spring Boot: the layers

| Package | What is in it | Start reading at |
|---|---|---|
| `controller` | Turns web requests into method calls | `TransferController`, `CaseController` |
| `service` | All decisions and logic | `TransferService`, `RiskService`, `Tracer`, `CaseService` |
| `repository` | Database queries | `FeatureRepository` (the 6 features in plain SQL) |
| `entity`, `dto` | Table rows; request and reply shapes | `Transaction`, `CaseResponse` |
| `config` | Login rules | `SecurityConfig` |

Flyway creates the tables from `resources/db/migration` when the app starts. Hibernate only
checks that the classes match them.

### The tracing (`Tracer.java`)

It replays payments oldest first and keeps, for each account, how much scam money it holds:

1. A payment carries `min(amount, scam money in the sender)` to the receiver.
2. Money arriving at the suspect from someone else counts as the **source**; that sender is a victim.
3. A withdrawal moves the carried part to **withdrawn**.
4. After the alert the traced money is on hold and cannot move.

It checks every time that **source = held + withdrawn**. It assumes scam money leaves an account
before the owner's own money does.

### The 6 features

`out_in_ratio_24h`, `amount_in_ratio_24h`, `fan_out_24h`, `fan_in_24h`, `out_count_24h`,
`receiver_fan_in_24h`. The exact formulas are in `contracts/README.md`, and Java and Python are
both tested against `contracts/feature-cases.json`.

## 5. The model, honestly

XGBoost, trained on the public IBM AML HI-Small dataset. On the test split its PR-AUC was
**0.0096** (`ml-service/model/metrics.json`), and it scored our demo scam below the 0.80 cut-off.
So **the rule decides** and the model's score is only shown. Never say the model catches the scam.

## 6. Database design

```mermaid
erDiagram
    accounts ||--o{ transactions : sends
    accounts |o--o{ transactions : receives
    transactions ||--o{ fraud_cases : triggers
    accounts ||--o{ fraud_cases : "is suspect in"
    fraud_cases ||--|{ case_accounts : has
    accounts ||--o{ case_accounts : "appears in"
    accounts ||--o| allowlist : "may be verified"
    users ||--o| dashboards : owns
    dashboards ||--o{ dashboard_widgets : shows

    accounts {
        bigint id PK
        varchar holder_name
        decimal balance
        decimal held_amount
        varchar status "ACTIVE or FROZEN"
    }
    transactions {
        bigint id PK
        bigint from_account_id FK
        bigint to_account_id FK "empty for cash"
        decimal amount
        varchar type "TRANSFER or WITHDRAWAL"
        varchar status "COMPLETED or BLOCKED"
        double risk_score
        datetime created_at
    }
    fraud_cases {
        bigint id PK
        bigint trigger_transaction_id FK
        bigint suspect_account_id FK
        double risk_score
        json reasons
        decimal source_amount
        decimal held_amount
        decimal withdrawn_amount
        varchar status
        text report
    }
    case_accounts {
        bigint case_id PK, FK
        bigint account_id PK, FK
        varchar role "VICTIM SUSPECT MULE"
        decimal tainted_amount
        decimal held_amount
        boolean released
        varchar released_by
    }
    allowlist {
        bigint account_id PK, FK
        varchar reason
        varchar added_by
    }
    users {
        varchar username PK
        varchar password_hash "BCrypt"
        varchar role "STAFF or SECURITY"
    }
    dashboards {
        bigint id PK
        varchar username FK
        varchar title
    }
    dashboard_widgets {
        bigint dashboard_id PK, FK
        varchar widget PK
        int position
    }
```

Tables with no foreign keys: `audit_log` (who did what; rows are only added), `settings` (auto
hold or shadow mode), `idempotency_keys` (a repeated request does not pay twice) and
`model_scores` (what the model said).

Choices worth explaining:

- Money is `DECIMAL(15,2)`, never floating point.
- `transactions` is indexed on `(from_account_id, created_at)` and `(to_account_id, created_at)`,
  because every feature reads by account and time.
- `held_amount` sits on the account, so only the traced part is locked.

## 7. Login and roles

Passwords are stored as BCrypt hashes. Logging in gives a signed token (JWT, 8 hours), kept by
the browser in a `SameSite=Strict` cookie. Everyone who is logged in can use the demo; only
**security** can release a hold, dismiss a case, verify an account or change the mode.

## 8. Pages

| Address | What it does |
|---|---|
| `/login`, `/register` | Accounts |
| `/` | Live dashboard, for the sample data or an uploaded file: payments, scam, reset, graph, cases, release, report |
| `/me` | Your own choice of panels |
| `/upload` | Check your own made-up data, or compare several banks |
| `/results` | The file you just checked: pick a case, see its graph (one circle per account per bank) |
| `/admin` | Security officers only: mode, false alarms, verified accounts, audit log |

The dashboard asks the backend for news every 2 seconds. It does not use WebSocket.

## 9. Several banks

On `/upload` you tick what happens that day. If a mule uses several banks, the server picks 2 to 4
of five main Indian banks at random and `BankStoryService` writes one prompt that covers them all. The answer is one file with
a section for each bank, under a heading such as `for HDFC Bank Pune:`. `AnalysisService` splits
it, then checks each bank alone and all of them together, matching people by name. Besides the fan-out rule, this page flags **moving 80% or more (from 10,000) to your own
account at another bank within 60 minutes**. Nothing from this check is saved unless you press
"Show on dashboard". Bank names are real; every person and payment is made up.

## 10. Docker

To put the site online, `backend/Dockerfile` and
`ml-service/Dockerfile` build the two services; the steps are in `DEPLOY.md`.

For development, MySQL (port 3308) and Redis run in containers, while
the model and the backend run directly:

```bash
docker start muletrace-mysql muletrace-redis
cd ml-service && .venv/bin/uvicorn app:app --port 8000
cd backend && ./mvnw spring-boot:run
```

## 11. Manual test list

1. Open `/`. Without logging in you should land on `/login`.
2. Register a staff user; log in; check that staff cannot release a hold.
3. Log in as `security`. Press **Reset**, then **Start normal payments**: no case should appear.
4. Press **Reset**, then **Run a scam**: one case, and source = held + withdrawn.
5. Release one mule's hold, then generate the case report.
6. `/admin`: dismiss the case as a false alarm; read the audit log.
7. `/upload`: tick a scenario marked "several banks", then **Fill with sample data** and **Check all
   banks together**. Repeat with **All of them**: four trails, and the salary day is not one.
8. Stop the model service and run the scam again: it is still caught.

## 12. Limits

- All data is simulated, and there is no link to any bank's system.
- The rule is simple: innocent behaviour can match it, and careful mules can avoid it.
- Matching people across banks by name is a stand-in for a shared identity number.
- One worker thread is enough for a demo, not for a bank's traffic.
