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

## How to run it

You need **Git, Java 25, Docker** and, for the optional model, **Python 3.13 or newer**. The
commands are for Linux, macOS or Git Bash on Windows. Start Docker before you begin.

### First time only

**1. Get the code**

```bash
git clone https://github.com/atharvasalunke-commit/muletrace.git
cd muletrace
```

**2. Choose your passwords.** This file stays on your computer; git ignores it. `STAFF_PASSWORD`
and `SECURITY_PASSWORD` are for logging in to the site.

```bash
cat > backend/application-local.properties <<'END'
DB_PASSWORD=choose-one
STAFF_PASSWORD=choose-one-for-staff
SECURITY_PASSWORD=choose-one-for-security
END
```

**3. Create the database and Redis.** `MYSQL_PASSWORD` must be the same as `DB_PASSWORD` above.

```bash
docker run -d --name muletrace-mysql -p 127.0.0.1:3308:3306 \
  -e MYSQL_ROOT_PASSWORD=choose-another -e MYSQL_DATABASE=muletrace \
  -e MYSQL_USER=muletrace -e MYSQL_PASSWORD=choose-one mysql:8.4
docker run -d --name muletrace-redis -p 127.0.0.1:6379:6379 redis:7-alpine
```

Wait about 30 seconds for MySQL. The app creates its own tables and sample data.

### Every time

**4. Start the site**

```bash
docker start muletrace-mysql muletrace-redis
cd backend
./mvnw spring-boot:run
```

Leave it running, open **http://localhost:8080** and log in as `security` or `staff` with the
password you chose. Type it yourself: the one already filled in is only an example. You can
also create your own user at `/register`. Press `Ctrl+C` to stop the site.

**5. Optional: start the model** in a second terminal, from the `muletrace` folder. Without it,
scams are still caught and only the model score is missing.

```bash
cd ml-service
python3 -m venv .venv                          # first time only
.venv/bin/pip install -r requirements.txt      # first time only
.venv/bin/uvicorn app:app --port 8000
```

On Windows use `python` and `.venv/Scripts/` instead of `python3` and `.venv/bin/`.

### Try it

1. Press **Run a scam** and watch the graph. After about 10 seconds a case opens.
2. Press **Start normal payments**: ordinary payments run and nothing is flagged.
3. Open **Upload file**, tick a scenario marked "several banks", press **Fill with sample data**,
   then **Check all banks together**.
4. Log in as `security` to release money or open **Admin**. **Reset** starts again.

### If something goes wrong

| What you see | What to do |
|---|---|
| `release version 25 not supported` | `java -version` must say 25; install it or set `JAVA_HOME` |
| `Communications link failure` | MySQL is not running or still starting: `docker start muletrace-mysql`, wait, try again |
| `Access denied for user 'muletrace'` | `DB_PASSWORD` is not the password MySQL was created with |
| `Port 8080 was already in use` | The site is already running in another terminal: stop that one |
| `Too many wrong passwords` | Wait 5 minutes, or run `docker exec muletrace-redis redis-cli del login:security` |
| Cannot log in | Use the password from `application-local.properties`, then restart the site |

### Run the tests

They need their own database, created once:

```bash
docker exec muletrace-mysql mysql -uroot -pchoose-another -e \
  "CREATE DATABASE muletrace_test; GRANT ALL ON muletrace_test.* TO 'muletrace'@'%'"
cd backend && ./mvnw verify
```

To put the site online, see [`DEPLOY.md`](DEPLOY.md).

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
   flagged. An activity log records who did what. Both are at `/admin`, for security only.
8. Redis blocks password guessing (5 wrong tries, then a 5 minute wait) and keeps live 24-hour
   activity counts. The rule does not read it.

An XGBoost model trained on a public IBM dataset is also called, but its score is only shown:
it did not flag our scam pattern. See [`docs/challenges.md`](docs/challenges.md).

At `/admin`, a security officer can also switch to **shadow mode** (the dashboard shows what would be held, and
nothing is held) or mark a case as a **false alarm**, which releases every account in it. A
payment sent twice with the same `Idempotency-Key` header is paid once.

The amounts change on every scam run. For the exact numbers above, set
`muletrace.simulator.random-amounts=false`.

**Your own data:** **Upload file** writes a prompt for an AI tool and takes the CSV it returns.
The result can replace the sample data on the live dashboard, or open on its own page, saved
nowhere, with an HTML or CSV download.

**Several banks:** one file can hold a section for each of 2 to 4 banks. Each bank is checked
alone and then all together, so a mule who moves money between their own banks is caught.
People are matched by name only. The bank names are real; everything under them is made up, and
no bank is connected to this project.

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
- Each registered user has their own private data; the built-in `staff` and `security` share one set.
- Anyone can register, even as a security officer. That is
  for the demo only; a real bank would use its own staff login.
- Following money between real banks would need them to share data.

Detecting mule accounts is not new (RBI's MuleHunter.ai does it). Our focus is tracing the
money and holding only part of a balance.

- How everything works, with the database design: [`docs/how-it-works.md`](docs/how-it-works.md)
- Design: [`docs/design.md`](docs/design.md)
- API contracts: [`contracts/`](contracts/README.md)
- Rules for the two AI agents: [`AGENTS.md`](AGENTS.md)

Built for Hack-Mas by Atharva and Sanil.
