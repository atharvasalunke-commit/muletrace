# API contracts

These files are the agreement between `backend/`, `ml-service/` and the dashboard.
Do not change a file or an expected value here without both teammates agreeing.

## Login

Every page and API call needs a login. The browser uses the built-in page at `/login` (and
`/logout` to leave); scripts use basic auth. Users: `staff` and `security`. Without a login
the API answers 401. `POST /api/cases/{id}/release` needs `security`, otherwise it answers 403
with `error.json`.

## Conventions

- Backend: `http://localhost:8080`. Model service: `http://localhost:8000`.
- JSON field names are exactly as in the samples.
- Money is a JSON number in rupees, with up to 2 decimals.
- Times are ISO-8601 in UTC, for example `2026-12-30T10:00:00Z`.
- `type`: `TRANSFER` or `WITHDRAWAL`. A withdrawal has `"to": null`.
- Transaction `status`: `COMPLETED` or `BLOCKED`.
- Account `status`: `ACTIVE` or `FROZEN`. Role: `VICTIM`, `SUSPECT` or `MULE`.
- Errors: status 400 (bad request), 404 (not found) or 409 (conflict), with `error.json`.

## Seed accounts (restored by reset)

| id | name | used for |
|---|---|---|
| 1 | Victim | pays the scam money |
| 2 | C | main suspect, starts with 0 |
| 3 to 6 | M1 to M4 | mules |
| 7 | M5 | the payment to this account is blocked |
| 8 and up | other people | normal traffic and extra scenarios |

Normal traffic never uses accounts 1 to 7, so the demo numbers stay exact.

## Verified accounts and activity log

| Endpoint | Who | Body or response |
|---|---|---|
| GET /api/allowlist | any user | `[{"accountId":20,"name":"Employer","reason":"...","addedBy":"security","addedAt":"..."}]` |
| POST /api/allowlist | security | `{"accountId":20,"reason":"Registered employer"}`; answers with the list |
| DELETE /api/allowlist/{accountId} | security | `{"status":"REMOVED"}` |
| GET /api/counters | any user | `{"redis":"UP","accounts":[{"accountId":2,"name":"C","transfersOut":4,"receivers":4,"transfersIn":1,"payers":1}]}` |
| GET /api/audit | any user | newest first: `[{"id":1,"at":"...","actor":"security","action":"RELEASE","detail":"..."}]` |

A verified account is never flagged as a suspect, but scam money it receives is still held.
Reset empties the list and keeps the log. The page for both is `/admin`.

## Model service

| Endpoint | Request | Response |
|---|---|---|
| POST /score | `score-request.json` | `score-response.json` |

The rule decides what is flagged: `fan_out_24h >= 4` and `out_in_ratio_24h >= 0.6` gives 0.90,
otherwise 0.10, and the backend flags at 0.80 or more. The backend still calls the model, waits
500 ms at most and only logs its score. So `riskScore` and `reasons` in the backend API come from
the rule. Agreed on 30 Dec because the trained model did not flag the demo scam
(`docs/challenges.md`).

## Backend

| Endpoint | Request | Response |
|---|---|---|
| POST /api/transfers | `transfer-request.json` or `withdrawal-request.json` | `transfer-response.json` |
| POST /api/simulator/start | none | `simulator-start-response.json` |
| POST /api/simulator/scam | none | `simulator-scam-response.json` |
| POST /api/simulator/reset | none | `simulator-reset-response.json` |
| GET /api/transactions?afterId=0 | none | `transactions-response.json` |
| GET /api/cases | none | `cases-response.json` |
| GET /api/cases/{id} | none | `case-response.json` |
| POST /api/cases/{id}/release | `release-request.json` | same shape as `case-response.json` |
| POST /api/cases/{id}/report | none | `report-response.json` |

- `POST /api/transfers` returns 200 even when the transfer is `BLOCKED` (frozen sender, or
  not enough spendable money). 400 is for bad input, such as an unknown account.
- `scam` returns at once and the transfers then appear one by one. It returns 409 if the
  scam has already run since the last reset.
- `reset` also stops normal traffic. After calling it, the dashboard clears its graph and
  polls from `afterId=0`. Transaction ids are never reused.
- `transactions` lists ids greater than `afterId`, oldest first, at most 500. Use the last
  id received as the next `afterId`.
- `riskScore` is null for withdrawals, blocked transfers and transfers not scored yet. A
  poll can see a transfer before its score is saved, so use the case endpoints for alerts.
- `cases` is newest first, and empty (`[]`) when nothing is flagged.
- A case's `transfers` are the completed transactions that carried scam money. Blocked
  attempts appear only in `/api/transactions`.
- A case's `heldAmount` counts money held in suspect and mule accounts. Victims are never held.

## Shared feature test

`feature-cases.json` must pass in both Java and Python. For each case, compute the features
of the transaction `scoreTransactionId`, using only that case's `transactions`:

- The window is from 24 hours before that transaction's `createdAt` up to that
  transaction, both ends included. Later ids are not counted. Never use the current clock.
- Only `COMPLETED` transactions count.
- "Money out" is the sender's transfers and withdrawals. "Money in" is transfers to the sender.
- `fan_out_24h` and `out_count_24h` count transfers only.
- `receiver_fan_in_24h` counts different accounts that paid this transaction's receiver.
- Do not round. Compare ratios with a tolerance of 0.0001.
