# MuleTrace project design
Dec 29, 2026 · @atharva

## What we are building
MuleTrace watches simulated bank transfers, spots an account that is passing scam money on, follows that money, and freezes what is left.

In a typical scam, the victim pays one account. That account quickly splits the money across several mule accounts, which withdraw it. Blocking only the first account is too late, so we act on the whole trail.

| Must work | Only if time is left | Not building |
|---|---|---|
| Transfer simulator with a “run scam” button | LLM case report | Login and user roles |
| Risk score from the ML model | Release button for wrongly held money | Real UPI or bank connection |
| Money tracing and freezing | Questions and answers on a case | Kafka, Redis, microservices |
| One dashboard screen with the graph | Hosted deployment | Mobile app |

This is the default plan if Hack-Mas gives no topic or a broad one. A specific problem statement replaces it.

## Architecture
There are two services: a Spring Boot backend that owns all the data, and a Python service that only returns a score.

![Architecture](architecture.png)

Steps 1 to 3 run for every transfer, and step 4 only when the score is high. MySQL is drawn once, but steps 3 to 5 use it too.

- One worker thread handles all transfers. Money can’t move while a trace is running, so there are no locks to get wrong. This limits speed, which is fine for a demo.
- The transfer is saved before the model is called. A slow HTTP call must not keep a database transaction open.
- The backend serves the dashboard as static files, so there is no separate frontend project.

## Database
Four MySQL tables are enough. Money columns are DECIMAL(15,2), never DOUBLE.

| Table | Columns |
|---|---|
| accounts | id, holder_name, balance, held_amount, status (ACTIVE, FROZEN), created_at |
| transactions | id, from_account_id, to_account_id (null for a withdrawal), amount, type (TRANSFER, WITHDRAWAL), status (COMPLETED, BLOCKED), risk_score, created_at |
| fraud_cases | id, trigger_transaction_id, suspect_account_id, risk_score, reasons (JSON), source_amount, held_amount, withdrawn_amount, status (OPEN, CLOSED), report, created_at |
| case_accounts | case_id, account_id, role (VICTIM, SUSPECT, MULE), tainted_amount, held_amount |

An account can spend balance - held_amount. Holding only the scam money keeps an innocent person’s own money usable.

- Index transactions on (from_account_id, created_at) and (to_account_id, created_at). Every risk feature reads one of these.
- case_accounts has the primary key (case_id, account_id).
- The table is called fraud_cases because CASE is a reserved word in MySQL.

## API contract
**Added on 30 Dec:** login with a staff role and a security role. See `contracts/README.md`.

Both of us build against this contract, so agree on it in the first hour and don’t change it alone.

### Backend to model: POST /score
```json
{
  "transactionId": 1042,
  "features": {
    "out_in_ratio_24h": 0.64,
    "amount_in_ratio_24h": 0.16,
    "fan_out_24h": 4,
    "fan_in_24h": 1,
    "out_count_24h": 4,
    "receiver_fan_in_24h": 1
  }
}
```

```json
{
  "transactionId": 1042,
  "riskScore": 0.91,
  "reasons": [
    "Sent out 64% of the money received in 24 hours",
    "Paid 4 different accounts in 24 hours"
  ],
  "modelVersion": "xgb-1"
}
```
The backend waits 500 ms at most. If the model is slow or down, it uses this rule: 4 or more receivers and at least 60% of the money sent on gives a score of 0.90.

**Changed on 30 Dec:** the rule now always decides, and the model's score is only logged. See `docs/challenges.md`.

### Dashboard to backend

| Endpoint | What it does |
|---|---|
| POST /api/transfers | Make one transfer or withdrawal |
| POST /api/simulator/start | Start normal traffic |
| POST /api/simulator/scam | Run the scam scenario |
| POST /api/simulator/reset | Restore the starting data between demo runs |
| GET /api/transactions?afterId= | New transactions since the last poll |
| GET /api/cases | List of cases |
| GET /api/cases/{id} | Graph nodes, edges, reasons and totals |
| POST /api/cases/{id}/release | Release the hold on one account |
| POST /api/cases/{id}/report | Generate the LLM report |

The dashboard polls every 2 seconds. WebSocket adds work and looks the same in a demo.

### Case response: GET /api/cases/{id}
The backend and the dashboard are built by different agents, so this shape is fixed too. The lists are shortened here.
```json
{
  "id": 1,
  "status": "OPEN",
  "riskScore": 0.91,
  "reasons": ["Paid 4 different accounts in 24 hours"],
  "sourceAmount": 50000,
  "heldAmount": 42000,
  "withdrawnAmount": 8000,
  "accounts": [
    { "id": 1, "name": "Victim", "role": "VICTIM", "status": "ACTIVE", "heldAmount": 0 },
    { "id": 2, "name": "C", "role": "SUSPECT", "status": "FROZEN", "heldAmount": 18000 }
  ],
  "transfers": [
    { "id": 1037, "from": 1, "to": 2, "amount": 50000, "type": "TRANSFER", "status": "COMPLETED" }
  ]
}
```

## Detection, tracing and holding

### 1. Score the sender
Each transfer is scored on what its sender did in the last 24 hours, including this transfer.

| Feature | Formula |
|---|---|
| out_in_ratio_24h | Money out ÷ money in, capped at 10. Use 0 if nothing came in |
| amount_in_ratio_24h | This amount ÷ money in, capped at 10. Use 0 if nothing came in |
| fan_out_24h | Number of different accounts paid |
| fan_in_24h | Number of different accounts that paid the sender |
| out_count_24h | Number of outgoing transfers |
| receiver_fan_in_24h | Number of different accounts that paid this receiver |

The backend’s SQL and the training code must use exactly these formulas. If they differ, the model will look good in training and fail in the demo.

The features are ratios and counts, not rupee amounts, because the training data and our simulator use different amounts and currencies.

### 2. Follow the money
When the score reaches the cut-off (start at 0.80), go through the last 24 hours of completed transactions in order and track how much scam money each account holds.
```text
taint = 0 for every account, source = 0, withdrawn = 0

for each transaction t, oldest first:
    moved = min(t.amount, taint[t.from])
    taint[t.from] -= moved

    if t.to is the suspect:
        source += t.amount - moved
        moved = t.amount

    if t is a withdrawal:
        withdrawn += moved
    else:
        taint[t.to] += moved
```
This assumes scam money leaves an account before its other money does. It also handles money sent in circles, which a plain graph search does not.

Check after every trace: source = money still held + money withdrawn. If this fails, there is a bug.

### 3. Hold what is left

- Suspect account: set to FROZEN, so nothing can leave.
- Every other account with scam money: hold only that amount. The rest stays usable.
- Victims: shown on the graph, never held.
- Existing case: if a flagged account is already in an open case, update that case instead of opening another.

## Building with two AI agents
Atharva uses Claude Code and the teammate uses Antigravity CLI (agy). The two agents never see each other’s chat, so everything they must agree on lives in the repo.

| Path | Owner | Contents |
|---|---|---|
| AGENTS.md | Both | Shared rules |
| CLAUDE.md | Atharva | One line: @AGENTS.md |
| docs/design.md | Both | This document, exported as Markdown |
| contracts/ | Both | Sample JSON for each API and the shared feature test |
| backend/ | Claude Code | Spring Boot, except the dashboard folder |
| backend/src/main/resources/static/ | Antigravity | Dashboard |
| ml-service/ | Antigravity | Training code and /score |
| .github/workflows/ci.yml | Claude Code | Automatic tests on every push |

Antigravity reads AGENTS.md from the project folder. The CLAUDE.md line makes Claude Code load the same file.

### Starting AGENTS.md
```markdown

# MuleTrace rules

- Read docs/design.md before planning any work.
- Edit only the folders your human owns.
- Never change contracts/ or its expected values. Stop and ask instead.
- Do one stage at a time. Run the tests, then report what passed and failed.
- Never edit, skip or weaken a test just to make it or CI pass.
- Never make up model results. Report only numbers from a run.
- Do not add features, libraries or services that are not in the design.
- Read API keys from environment variables. Never commit keys or the dataset.
```

### The shared feature test
Put the demo transactions and their expected feature values in contracts/feature-cases.json. The Java code and the Python code must both pass it. For C’s fourth transfer, the expected values are 0.64, 0.16, 4, 1, 4 and 1, in the order of the feature table.

Without this test, two agents can read the same formula differently and nobody notices until the demo.

### Automatic tests (CI)
GitHub Actions runs both test suites on every push, so a change by one agent that breaks the other side shows up within minutes.

| Job | Setup | Runs |
|---|---|---|
| backend | Java version from pom.xml, MySQL 8.4 service | ./mvnw verify |
| ml-service | Python, requirements.txt | pytest |

- Both jobs run on every push, because a change in contracts/ can break either side.
- Two tests matter most: the shared feature test, and the tracing test that must end with ₹42,000 held and ₹8,000 withdrawn.
- CI never trains the model. Tests must not need the dataset, a trained model file or an API key.
- If CI is red, fix it before starting the next stage.
- Limit setup to 30 minutes. If it takes longer, drop CI and run the tests locally before each push.

There is no automatic deployment. We add hosting only if the organisers ask for a live link.

### Prompt for every stage
```text
Read AGENTS.md and docs/design.md. Do only this stage: <stage from the plan>.
Show me a short plan first and wait. After I approve, build it, run the tests,
and tell me what works, what fails and what you assumed.
```

- Commit after every working stage, so a bad AI change can be undone in seconds.
- Pull before starting a stage and push when it works.
- Save usage limits for the second day. Don’t spend them on polish on 30 December.

## Who builds what, and when
The full loop, from scam button to held money on screen, should work by 7 PM on 30 December, with 11 PM as the hard limit. The time AI saves goes into testing, understanding the code and the demo.

| Time | Atharva (Claude Code) | Teammate (Antigravity) | Done when |
|---|---|---|---|
| 30 Dec, 9–10 AM | Read the announcement, create the repo, rules and contracts | Review the contracts, start the dataset download | Topic checked, contracts committed |
| 10 AM–1 PM | Tables, seed accounts, transfer worker, simulator, CI | Fake /score, first test, data cleaning, 6 features | A transfer gets a fake score, and CI is green |
| 1–4 PM | Feature queries, tracing, holds | Train XGBoost, add reasons, serve the real score | Both pass the feature test, and the trace gives ₹42,000 held |
| 4–7 PM | Connect the real model, case API | Dashboard, starting from the sample case JSON | Scam button shows held money on screen |
| 7–11 PM | Fix bugs, read the tracing code | Test normal traffic for false alarms, read the training code | Each of us can explain our part without AI |
| 11 PM–7 AM | Sleep | Sleep |  |
| 31 Dec, 7 AM–12 PM | LLM report, release button | Pick the cut-off, final results, dashboard polish | No new features after 12 PM |
| 12–4 PM | Rehearse, fix bugs | README, pitch | Three clean demo runs in a row |
| 4–7 PM | Record the demo video | Fill in the submission | Submitted by 7 PM |
| 7–9 PM | Buffer | Buffer | Hacking ends at 9 PM |

If we are behind at 11 PM, cut in this order: LLM report, release button, SHAP reasons (use fixed sentences). Never cut tracing.

### Model notes

- Data: the HI-Small file of the IBM anti-money-laundering dataset. It is synthetic and labels each laundering transaction. Keep one currency so the ratios make sense.
- Imbalance: about 0.1% of its transactions are laundering, so accuracy means nothing. Report precision and recall, and use scale_pos_weight.
- Split by time, not randomly, or the model sees the future.
- Test on our simulator before 7 PM. The model learns from different data, so good dataset results don’t prove it will catch our scam. If it doesn’t, use the backup rule and say so.

## Demo
The demo saves ₹42,000 of a ₹50,000 scam if the alert fires on the fourth split.

- Normal traffic is running and the graph is calm.
- Press “run scam”. The victim sends ₹50,000 to account C, which starts with ₹0.
- C sends ₹8,000 each to M1, M2, M3 and M4. M1 withdraws its ₹8,000 before the fourth transfer.
- The fourth transfer is flagged: C has sent on 64% of the money to 4 accounts.
- C is frozen with ₹18,000. M2, M3 and M4 have ₹8,000 each on hold.
- C tries to pay M5 and is blocked.
- The screen shows ₹42,000 held and ₹8,000 lost.

Use these numbers as the first test for the tracing code.

Also show an employer who receives money and pays 10 salaries. It looks like a mule account, so it may be flagged. If it is, use it to show the release button.

## Pitch
Finding a mule account is step one. We follow the money it already sent, and hold only the scam amount in each account.

Mule detection already exists in India. RBI’s MuleHunter.ai helps banks identify mule accounts. Mention it before the judges do, and don’t claim to be first.

The timing helps. RBI issued final rules on temporary holds for mule-linked accounts on 27 November 2026, effective 1 July 2027. Banks acting on their own detection are to prefer holding an amount over a whole account.

State the limits openly: all data is simulated, and following money between real banks would need them to share data.

## Ask the organisers

- [ ] Is there a theme or problem statement?
- [ ] Can we use code written before 30 December?
- [ ] Is AI-generated code allowed, and must we disclose it?
- [ ] What do we submit: repo, video, live link?
- [ ] Is the submission deadline 9 PM on 31 December?

The Hack-Mas page answered none of these when checked on 29 December. Its schedule closes registration at 9 AM on 30 December, the same time hacking starts.
