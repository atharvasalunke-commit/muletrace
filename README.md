# MuleTrace

When someone is scammed, the money reaches one account and is quickly split across "mule"
accounts. MuleTrace watches transfers, spots an account passing scam money on, traces how
much reached each account, freezes the main suspect and holds only the scam amount in the
others.

**All data is simulated.** There is no connection to any real bank or UPI.

Built for Hack-Mas. Detecting mule accounts is not new (RBI's MuleHunter.ai does it). Our
focus is tracing the money and holding only part of a balance.

- Design: [`docs/design.md`](docs/design.md)
- API contracts: [`contracts/`](contracts/README.md)
- Rules for the two AI agents: [`AGENTS.md`](AGENTS.md)

Status: contracts ready, backend not built yet.
