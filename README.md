# MuleTrace

![CI](https://github.com/atharvasalunke-commit/muletrace/actions/workflows/ci.yml/badge.svg)

![Java 25](https://img.shields.io/badge/Java-25-b45309) ![Spring Boot 4](https://img.shields.io/badge/Spring_Boot-4-067647) ![MySQL 8.4](https://img.shields.io/badge/MySQL-8.4-3e2723) ![Redis 7](https://img.shields.io/badge/Redis-7-b42318) ![Simulated data](https://img.shields.io/badge/data-100%25_simulated-575049)

### Scammers move money in minutes. MuleTrace moves faster.

**Follow the scam money. Hold only the scam money.**

### 👉 [Try it live](https://muletrace.up.railway.app/register) (register in 10 seconds)

> **All data is simulated.** MuleTrace is not connected to any real bank or to UPI. Bank names are real,
> but every person, account and payment is made up.

![Dashboard after the demo scam](docs/dashboard.png)

## The problem

**11:00.** Someone gets a call from "the bank" and sends ₹50,000.<br>
**11:10.** The money is already being split across four strangers' accounts.<br>
**11:15.** One of them is at an ATM.

Freeze only the first account, and the money is gone. Freeze every account it touched, and you punish
people who keep their own honest money there. **MuleTrace takes the third way: it follows every rupee and
holds only the stolen part.**

## What MuleTrace does

1. **Spots** an account that is quickly passing money on.
2. **Traces** the scam money from account to account, payment by payment.
3. **Holds only the scam amount** in each account, so people can still use their own money.

In the demo, a victim pays ₹50,000 to account C, which splits it across mules. One mule withdraws ₹8,000.
The fourth split raises the alert: **₹42,000 is held, ₹8,000 is lost**, and C's next payment is blocked.
Held and lost always add up to the scam amount.

## Try it in 2 minutes

1. Open the [live site](https://muletrace.up.railway.app/register) and register as a
   **security officer**. You get your own private sample data.
2. Open the **Live dashboard** and press **Run a scam**. After about 10 seconds a case opens. The amounts are
   different every time.
3. Look at **why it was flagged**, then press **Generate report** and download the PDF.
4. **Release** a hold that you think is wrong, or switch to **Shadow** to see what would be held without holding
   anything.
5. Open **Upload file**, tick a scenario marked "several banks", press **Fill with sample data**, then
   **Check all banks together**. It finds a mule that each bank alone would miss.

## By the numbers

Measured on our own machine, with simulated data.

| | |
|---|---|
| **84%** | of the stolen money held in the standard demo scam: ₹42,000 of ₹50,000 |
| **100%** | of the scam money accounted for: held + lost must equal stolen after every trace |
| **18 s → 0.28 s** | longest wait for a payment while another user uploads a big file |
| **236 → 8** | database queries to load the case list |
| **104** | automated backend tests |

## Features

- **Live payment graph** that shows where the money went and where it was stopped
- **Partial holds:** only the traced scam money is held in a mule's account
- **Reasons for every alert,** and a case report as PDF, HTML, CSV or TXT
- **Shadow mode:** see what would be held without holding anything
- **Human control:** a security officer can release money or verify an honest account, and it is all logged
- **Your own data:** a prompt for any AI tool, which then invents the payments to check
- **Several banks:** finds a mule who moves money between their own accounts at different banks

## Project design

```mermaid
%%{init: {"flowchart": {"rankSpacing": 25, "nodeSpacing": 90, "subGraphTitleMargin": {"top": 4, "bottom": 22}}}}%%
flowchart TB
    B["<b>Browser</b><br/>dashboard, upload, admin<br/>asks every 2 seconds"]
    subgraph S["Spring Boot backend (Java 25)"]
        direction TB
        A["Login and API"] --> W["1. Transfer worker<br/>one payment at a time"]
        W --> F["2. Six facts about the sender<br/>last 24 hours, in SQL"]
        F --> R{"3. The rule<br/>4+ receivers and<br/>60%+ sent on?"}
        R -->|"yes"| T["4. Trace the money<br/>and hold what is left"]
        T --> C["5. Case, reasons, report"]
        R -->|"no"| N["Nothing happens"]
    end
    M[("<b>MySQL</b><br/>accounts, payments, cases")]
    D[("<b>Redis</b><br/>limits, logouts, live counts")]
    P["<b>Model service</b><br/>Python, XGBoost"]
    B <--> A
    W <--> M
    T <--> M
    A <--> D
    F -.->|"score is only shown"| P
```

**Choices we made, and why**

- **One worker handles all payments.** Two payments can never spend the same rupee, and money cannot move
  while it is being traced.
- **A clear rule decides, not the model.** We trained XGBoost on a public IBM dataset, but it scored poorly
  (PR-AUC 0.0096) and did not flag our scam. So its score is only shown, and every alert can be explained.
- **MySQL is the only source of truth.** The site still catches scams when Redis or the model is off.
- **Every trace is checked:** scam amount = money left + money withdrawn.
- **Each user has private data,** so people using the site at the same time do not disturb each other.

**Security:** BCrypt passwords, signed login cookies that stop working after logout, limits on password
guessing, sign-ups and traffic, requests from other websites refused, and a strict content policy in the
browser. We attacked our own site to test it.

| Part | Built with |
|---|---|
| Backend | Java 25, Spring Boot 4, Spring Security, Spring Data JPA, Flyway, Maven |
| Data | MySQL 8.4, Redis 7 |
| Model | Python, FastAPI, XGBoost |
| Pages | HTML, CSS, JavaScript, Cytoscape.js |
| Testing and hosting | JUnit 5, pytest, GitHub Actions, Docker, Railway |

## Database design

```mermaid
erDiagram
    accounts ||--o{ transactions : sends
    accounts |o--o{ transactions : receives
    transactions ||--o{ fraud_cases : triggers
    accounts ||--o{ fraud_cases : "is suspect in"
    fraud_cases ||--|{ case_accounts : has
    accounts ||--o{ case_accounts : "appears in"
    accounts ||--o| allowlist : "may be verified"
    transactions ||..o| model_scores : "scored by model"
    transactions ||..o| idempotency_keys : "paid once"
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
        double risk_score "from the rule"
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
        varchar status "OPEN or CLOSED"
        text report
    }
    case_accounts {
        bigint case_id PK, FK
        bigint account_id PK, FK
        varchar role "VICTIM, SUSPECT or MULE"
        decimal tainted_amount
        decimal held_amount
        boolean released
        varchar released_by
    }
```

- **`case_accounts` is the heart of it.** One case has many accounts, and one account can be in many cases.
  This table lets us hold a different amount in each one.
- **Money a person can spend** is `balance - held_amount`. A `FROZEN` account cannot send anything.
- Two more tables stand alone: `audit_log` (who did what) and `settings` (such as Shadow mode).

## Limits, honestly

- The rule looks for money being split, so a straight chain with one receiver per step is not flagged.
- An honest account that splits money the same way is flagged, and a person must release it.
- People are matched across banks by name only. Real banks would need to share an identity number.
- Anyone can register, even as a security officer. That is for the demo only.

Detecting mule accounts is not new (RBI's MuleHunter.ai does it). Our focus is tracing the money and
holding only part of a balance.

## Read more

[How everything works](docs/how-it-works.md) · [Problems we fixed](docs/challenges.md) ·
[Run it on your computer](docs/run-locally.md) · [Host it](DEPLOY.md) · [API contracts](contracts/README.md)

## Team

Built for Hack-Mas, with help from AI coding tools under the rules in [`AGENTS.md`](AGENTS.md).

- **Atharva:** backend, database, security
- **Sanil:** machine learning model

**Frontend by Sanil**
