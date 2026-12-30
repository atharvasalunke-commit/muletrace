# MuleTrace rules

MuleTrace spots an account passing on scam money, traces that money across accounts, and
holds only the scam amount. It is a hackathon demo: a small thing that works beats a big
one that doesn't. All data is simulated. Never claim otherwise.

## Before you work

- Read `docs/design.md` and `contracts/README.md`.
- Pull before starting. Commit only when tests pass, then `git pull --rebase` and push.
  Never force push.

## Who owns what

| Path | Owner |
|---|---|
| `backend/` (except the dashboard), `contracts/`, `.github/` | Atharva, with Claude Code |
| `ml-service/`, `backend/src/main/resources/static/` | Sanil, with Antigravity |

Edit only the folders your human owns.

## Rules

- Never change `contracts/` or its expected values. Stop and ask instead.
- Stop and ask on a merge conflict, when you need a password or key, or when the same
  problem has failed 3 times.
- Never edit, skip or weaken a test just to make it or CI pass.
- Never make up model results. Report only numbers from a run.
- Do not add features, libraries or services that are not in the design. No Kafka,
  WebSocket, React or microservices.
- Read API keys from environment variables. Never commit secrets or the dataset.
- Log real bugs in `docs/challenges.md`: what broke, why, how it was fixed.
- After each stage, report in under 10 lines: what works, how to try it, what you assumed,
  and the one piece of code your human should understand.

- Login with two roles, `staff` and `security`, was added on 30 Dec although the design lists
  it under "Not building". Only `security` can release a hold.

- Since 30 Dec anyone can register as staff or security, with JWT logins and a dashboard per
  user. Asked for by Atharva for the demo.
- A several-banks check was added on 30 Dec: one file with a section per bank, people matched by name (simulated).
  Asked for by Atharva. The server picks 2 to 4 of five real Indian banks at
  random and nothing about them is saved; all data under them is made
  up, and the page says so. That check also flags a move of 80% or more (from 10000) to one's own
  account at another bank within 60 minutes. The main dashboard rule is unchanged.
- Redis was added on 30 Dec for the live counters only. The rule always reads MySQL.

## Stack

Java 25, Spring Boot, Maven, MySQL 8.4, Spring Data JPA, Flyway, JUnit 5,
`application.properties`, layer-based packages, plain SQL for the features.
The model service is Python on port 8000. The backend is on port 8080.

## Rules that are easy to get wrong

- One worker thread handles all transfers. Commit a transfer before calling the model.
- The rule decides: `fan_out_24h >= 4` and `out_in_ratio_24h >= 0.6` gives 0.90. Flag at 0.80
  or more. The model is called (500 ms timeout) and its score is only logged. This replaces the
  "backup rule" wording in the design. Never tell judges the model catches the scam.
- Spendable money is `balance - held_amount`. A `FROZEN` account cannot send anything.
- Money out includes withdrawals. `fan_out` and `out_count` count transfers only.
  Ignore `BLOCKED` transactions. Withdrawals are not scored.
- After every trace: `source = total taint left + withdrawn`. Victims are never held.
