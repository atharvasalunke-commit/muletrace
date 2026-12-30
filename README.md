# MuleTrace

![CI](https://github.com/atharvasalunke-commit/muletrace/actions/workflows/ci.yml/badge.svg)

When someone is scammed, the money reaches one account and is quickly split across "mule"
accounts that withdraw it. Blocking the first account is too late. MuleTrace spots an account
passing money on, traces how much scam money reached each account, freezes the main suspect
and **holds only the scam amount** in the others.

**All data is simulated.** There is no connection to any real bank or UPI.

![Dashboard after the demo scam](docs/dashboard.png)

## The demo

A victim pays ₹50,000 to account C, which splits it across mules. One mule withdraws ₹8,000.
The fourth split raises the alert: **₹42,000 is held, ₹8,000 is lost**, and C's next payment
is blocked.

## Run it

Needs Java 25 and Docker. Once, create the database with passwords you choose:

```bash
cat > backend/application-local.properties <<'END'   # git-ignored
DB_PASSWORD=choose-one
STAFF_PASSWORD=choose-one-for-staff
SECURITY_PASSWORD=choose-one-for-security
END
docker run -d --name muletrace-mysql -p 127.0.0.1:3308:3306 \
  -e MYSQL_ROOT_PASSWORD=choose-another -e MYSQL_DATABASE=muletrace \
  -e MYSQL_USER=muletrace -e MYSQL_PASSWORD=choose-one mysql:8.4
docker run -d --name muletrace-redis -p 127.0.0.1:6379:6379 redis:7-alpine
# wait about 30 seconds, then create the test database
docker exec muletrace-mysql mysql -uroot -pchoose-another -e \
  "CREATE DATABASE muletrace_test; GRANT ALL ON muletrace_test.* TO 'muletrace'@'%'"
```

```bash
docker start muletrace-mysql muletrace-redis   # after a reboot
cd backend
./mvnw verify                         # tests
./mvnw spring-boot:run                # the app, at http://localhost:8080
```

You can also register your own user at `/register`. Log in as `staff` (view and run the demo) or `security` (can also release holds). `/logout`
switches user.

Then click **Start Traffic** and **Run Scam**. **Reset** restores the starting data.

The model service is optional: see [`ml-service/README.md`](ml-service/README.md).

## How it works

![Architecture](docs/architecture.png)

1. One worker thread handles every transfer and saves it in MySQL.
2. Six features of the sender's last 24 hours are computed in plain SQL.
3. **A rule decides:** 4 or more receivers and at least 60% of the money received sent on.
4. A flagged account's money is followed transfer by transfer. After every trace,
   `source = scam money left + withdrawn`.
5. A person can release a hold that was wrong.
6. A case report is written from the case data by a fixed template, not by AI.
7. A security officer can mark an account as verified, such as an employer, so it is not
   flagged. An activity log records who did what. Both are at http://localhost:8080/admin.
8. Redis keeps live 24-hour activity counts, shown at `/admin`. The rule does not read them.

An XGBoost model trained on a public IBM dataset is also called, but its score is only logged:
it did not flag our scam pattern. See [`docs/challenges.md`](docs/challenges.md).

At `/admin`, a security officer can also switch to **shadow mode** (alerts are logged and
nothing is held) or mark a case as a **false alarm**, which releases every account in it. A
payment sent twice with the same `Idempotency-Key` header is paid once.

The amounts change on every scam run. For the exact numbers above, set
`muletrace.simulator.random-amounts=false`.

**Your own data:** `/upload` writes a prompt for an AI tool, takes the CSV it returns and
can show it on the dashboard (replacing the sample data until a reset) or only preview it
without saving anything.

## More scenarios

With the app running (each script resets the data first):

```bash
backend/scripts/chain-scam.sh          # money passed along a chain: 45000 held, 5000 withdrawn
backend/scripts/employer-salaries.sh   # a false alarm: an employer is frozen at the 8th salary
backend/scripts/employer-salaries.sh --verified   # the same, with the employer verified
```

## Limits

- The rule looks for money being split, so a straight chain with one receiver per step is
  not flagged.
- An honest account that splits money the same way is flagged, and a person must release it.
- Everything a suspect received in the last 24 hours is treated as scam money.
- There are only two fixed users. A real bank would use its own staff login.
- Following money between real banks would need them to share data.

Detecting mule accounts is not new (RBI's MuleHunter.ai does it). Our focus is tracing the
money and holding only part of a balance.

- Design: [`docs/design.md`](docs/design.md)
- API contracts: [`contracts/`](contracts/README.md)
- Rules for the two AI agents: [`AGENTS.md`](AGENTS.md)

Built for Hack-Mas by Atharva and Sanil.
