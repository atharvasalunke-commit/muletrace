# Deploying MuleTrace on Railway

MuleTrace deploys cleanly as **1 Railway project** with **4 services**: MySQL, Redis, `ml-service`, and `backend` (which serves the dashboard HTML/CSS/JS directly — giving you **one public HTTPS URL** for judges!).

## Step-by-Step

1. Create a new project at [railway.app](https://railway.app) → **Deploy from GitHub repo** → pick `atharvasalunke-commit/muletrace`.
2. Add **MySQL** (`+ New` → `Database` → `MySQL`) and **Redis** (`+ New` → `Database` → `Redis`).
   - Open MySQL → **Query** tab and run once so Flyway can create the immutable `audit_logs` triggers:
     ```sql
     SET GLOBAL log_bin_trust_function_creators = 1;
     ```
3. Add **`ml-service`**:
   - `+ New` → `GitHub Repo` → same repo → **Settings → Root Directory:** `ml-service` (auto-detects `Dockerfile` + `railway.toml`).
   - Optional variable: `MULETRACE_MODE=xgb` (or `rule`).
   - No public domain needed — `backend` calls it privately over Railway's internal network.
4. Configure **`backend`**:
   - **Settings → Root Directory:** `backend` (auto-detects `Dockerfile` + `railway.toml`).
   - **Variables:**
     ```text
     DB_URL=jdbc:mysql://${{MySQL.MYSQLHOST}}:${{MySQL.MYSQLPORT}}/${{MySQL.MYSQLDATABASE}}
     DB_USER=${{MySQL.MYSQLUSER}}
     DB_PASSWORD=${{MySQL.MYSQLPASSWORD}}
     REDIS_HOST=${{Redis.REDISHOST}}
     REDIS_PORT=${{Redis.REDISPORT}}
     REDIS_PASSWORD=${{Redis.REDISPASSWORD}}
     ML_URL=http://${{ml-service.RAILWAY_PRIVATE_DOMAIN}}:8000
     GEMINI_API_KEY=<your-gemini-api-key-optional>
     MULETRACE_VIEWER_PASSWORD=<strong-password>
     MULETRACE_MAKER_PASSWORD=<strong-password>
     MULETRACE_CHECKER_PASSWORD=<strong-password>
     MULETRACE_ADMIN_PASSWORD=<strong-password>
     ```
   - **Settings → Networking → Generate Domain** → share that public HTTPS URL with judges!

## Verify After Deploy
1. Open the public HTTPS URL → **Analyst Sign In** modal loads.
2. Sign in as `checker` → verify **`Redis: UP`**, test **Rollout Mode**, **`Import CSV / LLM`** (convert a sentence to `id,from_id,to_id,amount,type` CSV and stream live!), **`Run Scam`**, and **Maker-Checker Approvals**.

## Security Reminder
Always override all four `MULETRACE_*_PASSWORD` variables before sharing a public link, and **never** commit `GEMINI_API_KEY` or `application-local.properties` to Git.
