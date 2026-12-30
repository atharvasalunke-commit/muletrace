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

## Run the backend

Needs Java 25 and Docker. Once, create the database with a password you choose:

```bash
echo 'DB_PASSWORD=choose-one' > backend/application-local.properties   # git-ignored
docker run -d --name muletrace-mysql -p 127.0.0.1:3308:3306 \
  -e MYSQL_ROOT_PASSWORD=choose-another -e MYSQL_DATABASE=muletrace \
  -e MYSQL_USER=muletrace -e MYSQL_PASSWORD=choose-one mysql:8.4
# wait about 30 seconds, then create the test database
docker exec muletrace-mysql mysql -uroot -pchoose-another -e \
  "CREATE DATABASE muletrace_test; GRANT ALL ON muletrace_test.* TO 'muletrace'@'%'"
```

Then:

```bash
docker start muletrace-mysql          # after a reboot
cd backend
./mvnw verify                         # tests
./mvnw spring-boot:run                # http://localhost:8080
curl -X POST localhost:8080/api/simulator/scam
curl localhost:8080/api/transactions
```

The model service is optional for the backend: see `ml-service/README.md`.

The dashboard is at http://localhost:8080/.

Extra scenarios, with the backend running (each one resets the data first):

```bash
backend/scripts/chain-scam.sh          # money passed along a chain: 45000 held, 5000 withdrawn
backend/scripts/employer-salaries.sh   # a false alarm: an employer is frozen at the 8th salary
```

Known limit: the rule looks for money being split, so a straight chain with one receiver at
each step is not flagged.

Status: the scam demo works end to end (42000 held, 8000 withdrawn). Releasing a hold and the
case report are not built yet.
