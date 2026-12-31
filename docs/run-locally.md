# Run MuleTrace on your computer

You need [Git](https://git-scm.com/downloads), [Java 25](https://adoptium.net/temurin/releases/?version=25)
and [Docker](https://docs.docker.com/get-started/get-docker/). Python 3.12 or newer is only for the optional
model. The commands are for Linux, macOS or **Git Bash** on Windows. Start Docker first.

## First time only

**1. Get the code**

```bash
git clone https://github.com/atharvasalunke-commit/muletrace.git
cd muletrace
```

**2. Create the settings, the database and Redis.** Paste this whole block. It makes random passwords and
saves them in a file that Git ignores, so there is nothing to choose or remember.

```bash
DB_PASSWORD=$(openssl rand -hex 16)
cat > backend/application-local.properties <<END
DB_PASSWORD=$DB_PASSWORD
STAFF_PASSWORD=$(openssl rand -hex 16)
SECURITY_PASSWORD=$(openssl rand -hex 16)
JWT_SECRET=$(openssl rand -hex 32)
END
docker run -d --name muletrace-mysql -p 127.0.0.1:3308:3306 \
  -e MYSQL_ROOT_PASSWORD=$(openssl rand -hex 16) -e MYSQL_DATABASE=muletrace \
  -e MYSQL_USER=muletrace -e MYSQL_PASSWORD=$DB_PASSWORD mysql:8.4
docker run -d --name muletrace-redis -p 127.0.0.1:6379:6379 redis:7-alpine
```

Wait about 30 seconds for MySQL to get ready.

## Every time

**3. Start the site**

```bash
docker start muletrace-mysql muletrace-redis
cd backend
./mvnw spring-boot:run
```

The first start downloads libraries, so it takes longer. When the terminal says `Started`, open
**<http://localhost:8080/register>** and create an account. Press `Ctrl+C` to stop the site.

**4. Optional: start the model** in a second terminal, from the `muletrace` folder. Without it, scams are
still caught and only the model score is missing.

```bash
cd ml-service
python3 -m venv .venv                          # first time only
.venv/bin/pip install -r requirements.txt      # first time only
.venv/bin/uvicorn app:app --port 8000
```

On Windows use `python` and `.venv/Scripts/` instead of `python3` and `.venv/bin/`.

## If something goes wrong

| What you see | What to do |
|---|---|
| `release version 25 not supported` | `java -version` must say 25; install it or set `JAVA_HOME` |
| `Communications link failure` | MySQL is not running or still starting: `docker start muletrace-mysql`, wait, try again |
| `Access denied for user 'muletrace'` | `DB_PASSWORD` in the settings file is not the one MySQL was created with. Remove the container with `docker rm -fv muletrace-mysql` (this deletes its data) and repeat step 2 |
| `The container name is already in use` | It exists from an earlier try. Skip to step 3, or remove it as above |
| `Port 8080 was already in use` | The site is already running in another terminal: stop that one |
| `Too many wrong passwords` | Wait 5 minutes, or run `docker exec muletrace-redis redis-cli del login:YOUR-USERNAME` |
| `Set STAFF_PASSWORD and SECURITY_PASSWORD` | The settings file is missing: repeat step 2 |

## Run the tests

They need their own database, created once:

```bash
docker exec muletrace-mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "
  CREATE DATABASE muletrace_test; GRANT ALL ON muletrace_test.* TO muletrace"'
cd backend
./mvnw verify
```

## More scenarios

With the site running, from the `muletrace` folder. They use the built-in `staff` and `security` logins, whose
passwords are in `backend/application-local.properties`, and reset that data first.

```bash
backend/scripts/chain-scam.sh          # money passed along a chain: 45000 held, 5000 withdrawn
backend/scripts/employer-salaries.sh   # a false alarm: an employer is frozen at the 8th salary
backend/scripts/employer-salaries.sh --verified   # the same, with the employer verified
```

To put the site online, see [`DEPLOY.md`](../DEPLOY.md).
