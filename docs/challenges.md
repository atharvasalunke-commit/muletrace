# Challenges

Real bugs we hit: what broke, why, and how it was fixed.

## The trained model did not flag the demo scam (30 Dec)

- **What broke:** `xgb-1` scored C's four splits 0.638, 0.586, 0.567 and 0.532, all below the
  0.80 cut-off. An ordinary payment with no money coming in scored 0.690. The design used the
  rule only when the model was down, so nothing would have been held.
- **Why:** the model learned from the public IBM dataset, which does not carry over to our
  pattern. Sanil found that its laundering accounts look like very large business hubs.
- **Fix:** the rule decides what is flagged. The model is still called and its score logged.

## A released account was held and frozen again (30 Dec)

- **What broke:** after Release, the next payment into the case, or the released account's next
  transfer, held or froze it again. Three tests failed.
- **Why:** release only set the held amount to 0. Each new trace recalculated it from scratch.
- **Fix:** `case_accounts.released` records the release. Traces and new alerts keep it.

## A six-bank story had the time 09:60 (31 Dec)

- **What broke:** with six banks, the made-up "moves between own banks" story could not be checked.
- **Why:** each hop added ten minutes to 09:10, so the fifth one was written as 09:60.
- **Fix:** hops are five minutes apart, and a test runs the story with six banks.

## A new user saw another user's data (31 Dec)

- **What broke:** someone who had just registered saw the cases from a file another user uploaded.
- **Why:** only the page layout belonged to a user. Accounts, payments, cases, the mode and the log were
  one shared set. The browser tab also kept the last user's results after logging out.
- **Fix:** each registered user has their own block of account and case numbers, and every query stays
  inside it. The login page clears the tab. `PrivateDataTest` checks that users cannot see, move,
  release or reset each other's data.

## A security check of our own site (31 Dec)

- **What we found:** another website could send requests with a logged-in user's session, a copied login
  token worked for 8 hours after logging out, requests had no size limit, sign-ups and usernames to
  guess had no limit, and the graph library was loaded from another site without a check.
- **Fix:** `RequestGuard`, `LoggedOutTokens`, `LoginLimiter` and `PagePolicy`, with one test for each hole
  in `SecurityHolesTest`.
- **Left open on purpose:** anyone can register as a security officer. That is only for the demo.

## One upload froze everyone else's payments (31 Dec)

- **What broke:** while one user loaded a file of 500 payments, another user's payment waited 18 seconds.
- **Why:** the whole file was one task on the single worker thread.
- **Fix:** each payment of a file is its own task, so others go in between. The longest wait we measured
  is now 0.28 seconds. The case list also went from 236 database queries to 8.

## ChatGPT's answers for several banks were refused (31 Dec)

- **What broke:** we first let an AI tool invent the whole scam, and our site refused its file.
- **Why:** the 40-character limit for a name also counted the bank after the `@`, so our own format could
  break it. ChatGPT also shortened bank names ("PNB Hyderabad") and wrote a move under both banks.
- **Fix:** the bank name no longer counts, short bank names are matched when only one bank fits, and a move
  written twice counts once. The prompt now rules out the rest, and unclear lines are still refused.
