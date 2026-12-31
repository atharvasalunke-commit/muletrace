# Deploying MuleTrace on Railway

Four services: MySQL, Redis, the model (`ml-service`) and the backend. Allow about 30 minutes the
first time. All data is simulated.

Railway is retiring `railway.toml`, so every setting below is entered by hand. Railway finds the
two Dockerfiles by itself.

## 1. Project and databases

1. Go to <https://railway.com>, sign in with GitHub, and choose **New Project > Empty Project**.
2. **Create > Database > MySQL**, then **Create > Database > Redis**. Wait until both are online.

## 2. The model

1. **Create > GitHub Repo > muletrace**. Rename the service to `ml-service`.
2. **Settings**: Root Directory `/ml-service`, Watch Paths `/ml-service/**`, Healthcheck Path `/docs`.
3. **Variables**: `PORT=8000`. The backend needs it to find the model.

If it is off, scams are still caught, because the rule decides.

## 3. The backend

1. **Create > GitHub Repo > muletrace** again. Rename the service to `backend`.
2. **Settings**: Root Directory `/backend`, Watch Paths `/backend/**`, Healthcheck Path `/login`.
3. **Variables > Raw Editor**:

```env
DB_URL=jdbc:mysql://${{MySQL.MYSQLHOST}}:${{MySQL.MYSQLPORT}}/${{MySQL.MYSQLDATABASE}}
DB_USER=${{MySQL.MYSQLUSER}}
DB_PASSWORD=${{MySQL.MYSQLPASSWORD}}
SPRING_DATA_REDIS_HOST=${{Redis.REDISHOST}}
SPRING_DATA_REDIS_PORT=${{Redis.REDISPORT}}
SPRING_DATA_REDIS_PASSWORD=${{Redis.REDISPASSWORD}}
ML_URL=http://${{ml-service.RAILWAY_PRIVATE_DOMAIN}}:${{ml-service.PORT}}
STAFF_PASSWORD=
SECURITY_PASSWORD=
JWT_SECRET=
```

   The names before the dot must match the service names on the canvas. Fill in the last three with new
   values, not the ones from your laptop. `openssl rand -hex 32` makes a good one. Never put them in Git.
4. **Settings > Networking > Generate Domain** gives the public link.

## 4. Check the link

Register, press **Run scam**, and check that MySQL, Redis and the model show as connected. Then
open a case and generate its report.

## 5. Making the credit last

- Memory is the main cost. The image already limits it: all four services together used about 590 MB
  on a laptop. See the **Usage** page for the real number.
- Watch Paths stop a change to the documents from starting a new build.
- To save a little more, add `--innodb-buffer-pool-size=64M --max-connections=30` to the end of the MySQL
  start command.
- Delete the project when judging is over.

Anyone with the link can register, also as a security officer. They only see their own data. That is
for the demo.
