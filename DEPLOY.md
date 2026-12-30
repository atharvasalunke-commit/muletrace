# Deploying MuleTrace on Railway

This deploys MuleTrace's **4 services** (MySQL, Redis, Python ML service, Java 25 Spring Boot backend) in ~5–10 minutes from GitHub (`atharvasalunke-commit/muletrace`, branch `main`).

> All data in MuleTrace is simulated. Set real strong passwords for `STAFF_PASSWORD`, `SECURITY_PASSWORD`, and `JWT_SECRET` before sharing the public URL.

---

## 1. Create the Railway project
1. Go to <https://railway.app> and sign in with GitHub.
2. Click **New Project → Empty Project**.

---

## 2. Add MySQL & Redis
Inside your project canvas:
1. Click **+ Create → Database → Add MySQL**.
2. Click **+ Create → Database → Add Redis**.

Wait ~15 seconds for both to show **Online**.

---

## 3. Add the Python ML service (`ml-service`) *(optional)*
> MuleTrace's velocity rule still flags scams even if `ml-service` is offline; deploying it enables live `xgb-1` ML scores in the **Live Transfers** table.

1. Click **+ Create → GitHub Repo → `atharvasalunke-commit/muletrace`**.
2. Open the new service → **Settings → Source → Root Directory** → set to **`ml-service`**.
3. Railway automatically detects `ml-service/railway.toml` and `ml-service/Dockerfile` (excludes `data/`, `.venv/`, and CSVs).
4. Optional variable: `MULETRACE_MODE=xgb` (default; set to `rule` to skip XGBoost).
5. Deploy and note its private domain (under **Settings → Networking → Private Networking**). It listens on `$PORT` (default `8000`).

---

## 4. Add the Spring Boot backend (`backend`)
1. Click **+ Create → GitHub Repo → `atharvasalunke-commit/muletrace`**.
2. Open the new service → **Settings → Source → Root Directory** → set to **`backend`**.
3. Railway detects `backend/railway.toml` and builds with `eclipse-temurin:25-jdk` / `25-jre`.
   - Flyway migrations `V1`–`V7` run automatically on first boot.
   - `login-hero.mp4` (`3.74 MB`) is bundled inside the JAR automatically.
4. Go to **Variables → Raw Editor** and paste (replace the 3 placeholder values with your own secrets, and match the exact service names `MySQL`, `Redis`, `ml-service` shown on your Railway canvas):

```env
DB_URL=jdbc:mysql://${{MySQL.MYSQLHOST}}:${{MySQL.MYSQLPORT}}/${{MySQL.MYSQLDATABASE}}
DB_USER=${{MySQL.MYSQLUSER}}
DB_PASSWORD=${{MySQL.MYSQLPASSWORD}}
SPRING_DATA_REDIS_HOST=${{Redis.REDISHOST}}
SPRING_DATA_REDIS_PORT=${{Redis.REDISPORT}}
SPRING_DATA_REDIS_PASSWORD=${{Redis.REDISPASSWORD}}
ML_URL=http://${{ml-service.RAILWAY_PRIVATE_DOMAIN}}:${{ml-service.PORT}}
STAFF_PASSWORD=replace-with-strong-staff-password
SECURITY_PASSWORD=replace-with-strong-security-password
JWT_SECRET=replace-with-random-string-at-least-32-characters-long
```

*(Note: Generate a random `JWT_SECRET` in PowerShell with `[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Max 256 }))`. If you skip `ml-service`, you can omit `ML_URL`.)*

5. Go to **Settings → Networking → Generate Domain** to get your public `https://...up.railway.app` URL.
6. Wait ~2–3 minutes for the first Maven + Docker build; Railway checks `/login` (`healthcheckPath = "/login"`).

---

## 5. Before sharing publicly
- Update or remove the `DEMO ONLY` quick-fill buttons in `backend/src/main/resources/pages/login.html` if you changed `STAFF_PASSWORD` / `SECURITY_PASSWORD` away from `staff-demo` / `security-demo`.
- Open your generated `https://...up.railway.app/login`, sign in as `security`, click **Live graph**, verify **MySQL**, **Redis**, and **ML model service** show `Connected` / `UP`, and press **Run Scam**.
