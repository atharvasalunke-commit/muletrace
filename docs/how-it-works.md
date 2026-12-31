# How MuleTrace works

This page explains the whole project in simple words. Read sections 1 to 5 to understand the
idea. Read the rest to understand how it is built.

**All data is simulated.** MuleTrace is not connected to any bank.

| If you want | Read |
|---|---|
| The idea | [1. The problem](#1-the-problem), [2. The idea](#2-the-idea) |
| One scam from start to end | [3. One scam, rupee by rupee](#3-one-scam-rupee-by-rupee) |
| How a mule is caught and money is traced | [4. The rule](#4-how-a-mule-is-spotted-the-rule), [5. The tracing](#5-how-the-money-is-traced) |
| Several banks | [6. Several banks](#6-a-mule-with-accounts-at-several-banks) |
| How it is built | [7](#7-the-parts-and-what-each-one-does) to [11](#11-the-pages) |
| Questions a judge may ask | [13. Questions and answers](#13-questions-and-answers) |

### Words used here

| Word | Meaning |
|---|---|
| **Victim** | The person who was tricked into paying |
| **Suspect** | The account that got the victim's money and passed it on |
| **Mule** | An account that receives scam money and moves it further or takes it out as cash |
| **Held money** | Money that is still in the account but locked, so it cannot be spent |
| **Frozen account** | An account that cannot send any money at all |
| **Trail** | The path the scam money took from account to account |

## 1. The problem

A scammer tricks someone into paying ₹50,000. The money does not stay in that first account. In
minutes it is split across several mule accounts, and the mules take it out as cash.

A bank then has two bad choices:

- **Freeze only the first account.** Too late: most of the money has already left it.
- **Freeze every account the money touched.** Unfair: some of those people also have their own
  honest money in there, and now they cannot use it.

## 2. The idea

Think of the scam money as **red water** poured into a row of buckets that already hold clean
water. MuleTrace remembers how much red water went into each bucket. Then it locks only that much,
and leaves the clean water alone.

It does this in four steps:

1. **Spot** the account that is passing money on too quickly.
2. **Trace** where the money went.
3. **Hold** only the scam amount in each account, and freeze the suspect.
4. **Let a person decide.** A security officer can release money if it was a mistake.

## 3. One scam, rupee by rupee

This is the first sample scam, with its original amounts. (**Run a scam** changes the amounts each
time, but the steps are the same.)

| Step | What happens | What MuleTrace thinks |
|---|---|---|
| 1 | Victim pays **C** ₹50,000 | One payment. Normal. |
| 2 | C pays **M1** ₹8,000 | C paid 1 account. Normal. |
| 3 | C pays **M2** ₹8,000 | C paid 2 accounts. Normal. |
| 4 | C pays **M3** ₹8,000 | C paid 3 accounts and sent on 48%. Not enough yet. |
| 5 | M1 takes out ₹8,000 in **cash** | This money is gone. |
| 6 | C pays **M4** ₹8,000 | C has now paid **4 accounts** and sent on **64%**. **Alert!** |
| 7 | C tries to pay **M5** ₹8,000 | **Blocked.** C is frozen. |

At step 6 MuleTrace follows the ₹50,000 and finds:

| Account | Scam money still there | What is done |
|---|---|---|
| Victim | ₹0 | Nothing. A victim is never held. |
| C | ₹18,000 | Frozen, and ₹18,000 held |
| M1 | ₹0 | Nothing left to hold: it was taken as cash |
| M2 | ₹8,000 | ₹8,000 held |
| M3 | ₹8,000 | ₹8,000 held |
| M4 | ₹8,000 | ₹8,000 held |

```
₹50,000 stolen  =  ₹42,000 held (saved)  +  ₹8,000 withdrawn (lost)
```

**Look at M2.** It had ₹5,000 of its own before the scam, so it now has ₹13,000. MuleTrace holds
₹8,000, and M2 can still spend the other **₹5,000**. That is the whole point of the project.

## 4. How a mule is spotted: the rule

After every completed transfer, MuleTrace looks at the sender's last 24 hours and asks two questions:

1. Did this account pay **4 or more different accounts**?
2. Did it send out **60% or more** of the money it received?

If both answers are yes, the payment gets a risk score of **0.90**. Otherwise it gets **0.10**.
Anything from **0.80** up opens a case.

Both questions are needed. A person paying four bills from savings answers yes only to the first.
A person sending most of a gift to one relative answers yes only to the second.

**It can be wrong.** An employer who gets money from a client and pays ten salaries looks just like
a mule. There are three answers to that:

- A security officer can mark the employer as a **verified account**, so it is never a suspect. If it
  is the suspect in an open case, that case is closed and the money released, after a warning.
- A security officer can press **False alarm**, which releases everyone in the case.
- **Shadow mode** shows what would have been held, and holds nothing. The dashboard also shows how much
  more money left because nothing was stopped. A bank could use it to test the rule safely.

### What about the machine learning model?

There is one, and we are honest about it. We trained XGBoost on a public IBM dataset. On the test
data its score was poor (PR-AUC **0.0096**), and it did not flag our sample scam. So **the rule
makes every decision**. The model's score is only shown on screen next to it.

## 5. How the money is traced

The code is in `Tracer.java`. It reads the completed payments of the last 24 hours, oldest first,
and keeps a note of how much scam money is in each account.

1. **Money coming into the suspect is the scam amount.** Whoever sent it is a victim, unless they
   had already received scam money.
2. **When an account pays someone, its scam money leaves first.** If M1 holds ₹8,000 of scam money
   and pays ₹10,000, then ₹8,000 of that payment is scam money and ₹2,000 is M1's own.
3. **When a mule takes out cash, that part is lost.**
4. **After the alert, held money cannot move,** so the trail stops growing.

This also works along a chain. If M1 passes the money to N1, and N1 to N2, it is followed all the way.

**How do we know it is right?** After every trace the code checks this sum:

```
scam amount = money still in the accounts + money withdrawn
```

If it is wrong by even one paisa, the code stops with an error instead of holding a wrong amount.

### What "held" means

Every account stores its `balance` and its `held_amount`. What the owner can spend is:

```
balance - held_amount
```

So nothing is taken from anyone. The money stays in the account, locked, until a person decides.

## 6. A mule with accounts at several banks

Some mules move the money to **their own account at another bank** before taking it out. Each bank
then sees only one half of the story, and neither half looks strange:

```mermaid
flowchart LR
    V["Victim<br/>HDFC"] -->|"50,000"| R1["Ravi<br/>HDFC"]
    R1 -->|"4,000"| C1["Cash"]
    R1 -->|"46,000 at 09:20"| R2["Ravi<br/>SBI"]
    R2 -.->|"46,000 BLOCKED"| C2["Cash"]
```

- **HDFC alone** sees one payment in and one big payment out. Nobody was paid four times. No alert.
- **SBI alone** sees Ravi receive money and take it out. No alert.
- **Both together** see scam money leaving within minutes. **Alert.**

On **Upload file**, one file can hold a section for each bank. MuleTrace checks every bank alone,
then all of them in time order. There it uses one extra rule:

> Someone received at least ₹10,000 and moved **80% or more** of it to their own account at another
> bank **within 60 minutes**.

They are then frozen at every bank, so the last withdrawal is blocked. In this example ₹46,000 is
held and ₹4,000 is lost. The results page shows one circle for each account at each bank.

**Two honest points.** People are matched by **name only**; real banks would need a shared identity
number and permission to compare. And the bank names are real, but every person, account and payment
under them is made up.

### Where the uploaded data comes from

Nobody can get real scam data, so the page writes a **prompt**. You paste it into an AI tool, and it
answers with made-up payments for the scenarios you ticked. For several banks, the server picks 2 to
4 of five main Indian banks at random and gives one prompt for all of them.

The prompt tells only the story and its rules, for example "the mule moves the rest to their own
account at the next bank". The AI tool invents every name, amount and time. MuleTrace never sees the
prompt, and nothing in the file says who the mule is.

You can then see the results on their own page, which saves nothing on the server, or press **Show
on live dashboard**, which replaces the sample data until you go back to it.

## 7. The parts, and what each one does

```mermaid
flowchart LR
    B["Browser<br/>the pages you see"] -->|"asks and shows"| S["Spring Boot<br/>the brain, port 8080"]
    S -->|"accounts, payments, cases"| M[("MySQL<br/>the memory")]
    S -->|"live counts, wrong passwords"| R[("Redis<br/>short-term notes")]
    S -->|"asks for a score"| P["Python model<br/>a second opinion, port 8000"]
```

| Part | Made with | In simple words | If it stops |
|---|---|---|---|
| Pages | HTML, CSS, JavaScript, Cytoscape.js | Draw the graph and the figures | Nothing to look at |
| Backend | Java 25, Spring Boot | Moves money, applies the rule, traces, holds | Everything stops |
| Database | MySQL 8.4 | Remembers everything. The rule always reads from here | Everything stops |
| Short-term notes | Redis 7 | Counts wrong passwords, remembers logged out passes, and keeps quick counts of the last 24 hours for the screen | Scams are still caught and login works, but without the password limit, and a stolen pass works until it expires |
| Model | Python, FastAPI, XGBoost | Gives a score that is only shown | Scams are still caught |

The live dashboard asks the backend for news every 2 seconds.

## 8. What happens inside, for one payment

```mermaid
sequenceDiagram
    participant C as Browser or simulator
    participant W as Backend (one worker)
    participant DB as MySQL
    participant ML as Model
    C->>W: pay 8,000 from C to M4
    W->>DB: can C spend it? move the money and save it
    W->>DB: what did C do in the last 24 hours?
    W-)ML: what do you think? (does not wait)
    W->>W: check the rule
    alt the rule says yes
        W->>DB: trace, open a case, freeze C, hold the scam money
    end
    W-->>C: done
    ML--)DB: a score, saved later and only shown
```

Three choices here matter:

- **One worker does all money moves, one at a time,** like a bank with a single cashier. Two
  payments can never spend the same rupee.
- **Nothing waits for the model.** The payment is saved first and the score arrives a moment later. If
  the model is slow or off, payments are not affected.
- **The same request sent twice pays once,** if it carries the same `Idempotency-Key`.

### The six facts about a sender

Each is worked out in plain SQL over the last 24 hours. The rule uses the first two. All six go to
the model.

| Fact | Meaning |
|---|---|
| `out_in_ratio_24h` | Money sent out ÷ money received (cash withdrawals count as sent out) |
| `fan_out_24h` | How many different accounts it paid |
| `fan_in_24h` | How many different accounts paid it |
| `out_count_24h` | How many transfers it made |
| `amount_in_ratio_24h` | This payment ÷ money received |
| `receiver_fan_in_24h` | How many different accounts paid this receiver |

### Where to find it in the code

Everything is under `backend/src/main/java/com/muletrace/`.

| Folder | Its job | Start with |
|---|---|---|
| `controller` | Receives requests from the pages | `TransferController`, `CaseController` |
| `service` | Makes the decisions | `TransferService`, `RiskService`, `Tracer`, `CaseService` |
| `repository` | Talks to the database | `FeatureRepository` |
| `entity`, `dto` | The shape of table rows, requests and answers | `Transaction`, `CaseResponse` |
| `config` | Who may do what | `SecurityConfig` |

If you read only two files, read **`RiskService`** (the rule) and **`Tracer`** (the tracing).

## 9. The database

| Table | One row is |
|---|---|
| `accounts` | One bank account: its balance, how much is held, and whether it is frozen |
| `transactions` | One payment or cash withdrawal, completed or blocked |
| `fraud_cases` | One scam that was caught: the suspect, the reasons and the amounts |
| `case_accounts` | One account's part in one case: victim, suspect or mule, and how much is held |
| `model_scores` | What the model said about one payment |
| `users` | One login, with a role |
| `dashboards`, `dashboard_widgets` | A user's own page, and the panels on it |
| `allowlist` | One verified account |
| `audit_log` | One action: who did what, and when. Rows are only ever added |
| `settings` | A switch, such as Auto hold or Shadow |
| `idempotency_keys` | A request that was already paid, so it is not paid twice |

**`case_accounts` is the most important one.** One case has many accounts, and one account can be in
many cases. This table joins them, and it is what lets us hold a different amount in each account.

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

Flyway creates these tables when the app starts, from `backend/src/main/resources/db/migration`.
Money is stored as `DECIMAL(15,2)`, because ordinary decimal numbers in code can lose paise.

## 10. Logging in

- Passwords are never stored. Only a scrambled form (BCrypt) is, and it cannot be turned back.
- After login the browser keeps a signed pass (a JWT) that works for 8 hours.
- After 5 wrong passwords, that username has to wait 5 minutes. Redis counts the tries.
- Logging out stops the pass everywhere, even a stolen copy. Redis remembers it until it would have
  expired.
- There are two roles, and a role cannot be changed after signing up:

| | Staff | Security officer |
|---|---|---|
| See cases, run the demo, upload files | Yes | Yes |
| Release held money, close a false alarm | No | Yes |
| Verify accounts, change the mode, open Admin | No | Yes |

**Other protections**

| Attack | What stops it |
|---|---|
| Another website sends a request in your name | The server checks which site asked, and refuses |
| Someone gets a script into a page | The browser runs only the scripts we listed |
| Guessing passwords | 5 tries for a username, and 50 for one computer, every 5 minutes |
| Making endless accounts | 20 every 10 minutes from one computer |
| One user taking the whole server | 50 requests at once for each user, and an upload lets other payments in between |
| Sending a huge file to crash the server | Anything over 1 MB is refused before it is read |

**Everyone's data is separate.** Each person who signs up gets a block of 10,000 account numbers with
their own copy of the sample accounts. User 3, for example, has accounts 30001 to 30044, and their
uploads start at 31000. The server looks up the block from the login, so nobody can see or change
another user's payments, cases, mode or activity log. The built-in `staff` and `security` logins share
one block, so that security can release a case that staff can see.

The server checks the role on every request, so hiding a button is not the only protection.

## 11. The pages

| Page | Address | What it is for |
|---|---|---|
| Live dashboard | `/` | Watch payments, run a scam, see cases, release money |
| My dashboard | `/me` | Your own choice of panels |
| Upload file | `/upload` | Get a prompt, then check your own made-up data |
| Results | `/results` | The graph and tables for your file, with HTML and CSV downloads |
| Admin | `/admin` | Security officers only |
| Log in, Create an account | `/login`, `/register` | |

The case report on the live dashboard is written from the case's own data with a fixed template. No
AI writes it.

## 12. What it cannot do

- **It finds splitting, not everything.** Money passed along one account at a time is not flagged on
  the live dashboard.
- **Careful mules can hide,** for example by paying only three accounts or waiting a day.
- **Honest accounts can be flagged,** which is why a person can always release them.
- **Everything a suspect received in the last 24 hours is treated as scam money,** even an honest part.
- **One worker is enough for a demo,** not for a real bank's traffic.
- **Anyone can sign up,** even as a security officer. That is only for the demo.
- **A registered user works alone.** Only the built-in `staff` and `security` logins share cases.

## 13. Questions and answers

**Why not freeze the whole account?**
A mule may also have a salary or savings there. We lock the scam amount, and they keep the rest.

**Why is the suspect frozen completely, then?**
The suspect is the account that was passing the scam money on, so it has to be stopped at once.

**What if you are wrong?**
A security officer releases the money, and the activity log records who did it and when.

**Does AI catch the scam?**
No. A clear rule does, and we can explain every alert. The model's score is only shown.

**Why have a model that decides nothing?**
We tested it honestly, saw that it was not good enough, and did not let it decide.

**Is this a new idea?**
Detecting mules is not new; RBI's MuleHunter.ai does it. Our focus is tracing the money and holding
only part of a balance.

**Why MySQL and Redis?**
MySQL is the truth and must never be wrong. Redis does three smaller jobs: it blocks password
guessing, remembers who logged out, and keeps the live counts. It suits them because it deletes old
entries by itself. None of them decides who is frozen, so with Redis off scams are still caught.

**Is any of this data real?**
No. The bank names are real, but every person, account and payment is made up.

## 14. Test it yourself

How to start the site is in the [README](../README.md#how-to-run-it).

1. Open `/` without logging in. You should land on the login page.
2. Create a staff user. Staff should not see **Admin** or be able to release money.
3. Log in as `security`. Press **Reset**, then **Start normal payments**. No case should open.
4. Press **Reset**, then **Run a scam**. One case opens, and scam amount = held + withdrawn.
5. Press **Reset**, pick **Shadow**, then **Run a scam**. You should see what would be held, and no case.
6. Press **Reset** and **Run a scam**. Release one mule's money, then press **Write report**.
7. In **Admin**, press **False alarm** and read the activity log.
8. In **Upload file**, tick **All of them**, press **Fill with sample data**, then **Check all banks
   together**. You should get four cases, and the salary day should not be one of them.
9. Stop the model and run the scam again. It is still caught.
