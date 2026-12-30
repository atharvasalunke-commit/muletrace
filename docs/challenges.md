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
