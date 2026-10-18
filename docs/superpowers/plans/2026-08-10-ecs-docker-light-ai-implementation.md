# ECS Docker Low-Memory AI Deployment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deploy the approved low-memory Docker architecture to the existing Ubuntu ECS while keeping DashScope chat and Agent enabled and RAG/Milvus disabled.

**Architecture:** Build the current Spring Boot jar and Vue distribution on the workstation. Transfer those artifacts to `/opt/drivingtest` and run them with official Java 17 and Nginx runtime containers. MySQL and Redis run as private Compose services with named volumes; Nginx is the only public application service.

**Tech Stack:** Docker Compose v5, Docker Hub images through `docker.m.daocloud.io`, Java 17, Nginx 1.27, MySQL 8, Redis 7, Spring Boot 3.2.5, Vue 3/Vite 5, DashScope.

---

### Task 1: Add deployment configuration without touching application code

**Files:**
- Create: `deploy/docker-compose.yml`
- Create: `deploy/nginx.conf`
- Create: `deploy/host-nginx.conf`
- Create: `deploy/.env.deploy.example`
- Modify: `.gitignore`

- [ ] **Step 1: Add ignored deployment artifact paths**

Append these rules to `.gitignore`:

```gitignore
/artifacts/
/deploy/.env.deploy
!deploy/.env.deploy.example
/tmp/git-index.lock.stale-*
```

- [ ] **Step 2: Add the Compose stack**

`deploy/docker-compose.yml` must define exactly four services: `mysql`, `redis`, `backend`, and `frontend`. It must use the following service boundaries:

```text
mysql    mysql:8.0          private, named volume, initial SQL mount
redis    redis:7-alpine     private, append-only, password protected
backend  eclipse-temurin:17-jre  host-local 127.0.0.1:8080:8080, read-only artifacts/backend.jar
frontend nginx:1.27-alpine  host-local 127.0.0.1:8081:80, read-only frontend-dist and nginx.conf
```

The backend environment must set `AI_AGENT_ENABLED=true`, `AI_RAG_ENABLED=false`, `REDIS_HOST=redis`, and a MySQL URL using host `mysql`. The Compose file must publish only host-local ports 8080 and 8081; it must not publish MySQL or Redis. The existing host Nginx uses `deploy/host-nginx.conf` as the public port-80 edge. The Compose file must set restart policies, healthchecks for MySQL and Redis, Docker log rotation, and conservative memory limits.

- [ ] **Step 3: Add Nginx routing**

`deploy/nginx.conf` must serve `/usr/share/nginx/html`, use `try_files $uri $uri/ /index.html` for Vue routes, and proxy `/api/` to `http://backend:8080` without stripping the `/api` prefix. Set a 20 MiB request limit and standard forwarding headers.

- [ ] **Step 4: Add a safe environment template**

`deploy/.env.deploy.example` may contain only safe variable names, empty API-key fields, and explanatory comments. It must define the database, Redis, JWT, DashScope, AI switches, Amap, and logging values needed by Compose. It must not contain a real password or key.

---

### Task 2: Build and verify workstation artifacts

**Files:**
- Create ignored: `artifacts/backend.jar`
- Create ignored: `artifacts/frontend-dist/`

- [ ] **Step 1: Run backend tests**

Run from `springboot`:

```powershell
mvn -q test
```

Expected: Maven exits with code 0. If tests fail, stop and report the exact failing test before deploying.

- [ ] **Step 2: Package the backend**

Run from `springboot`:

```powershell
mvn -q -DskipTests package
```

Copy the resulting `springboot/target/jiakao-ydt-server-1.0.0.jar` to `artifacts/backend.jar` and verify it is non-empty and newer than the build start time.

- [ ] **Step 3: Build the frontend without overwriting the existing `vue/dist`**

Run from `vue`:

```powershell
npm.cmd run build -- --outDir ../artifacts/frontend-dist
```

Use `npm.cmd ci` only when `vue/node_modules` is absent or can be safely recreated. This working tree contains existing uncommitted node-module changes, so preserve it and run the build with the installed dependencies. Expected: `artifacts/frontend-dist/index.html` exists and the command exits with code 0. The existing `vue/dist` directory is not used as the deployment artifact.

- [ ] **Step 4: Inspect generated content for accidental secrets**

Search only for obvious placeholder/API variable names in the generated files and confirm no backend `DASHSCOPE_API_KEY`, MySQL password, JWT secret, or SSH material appears. Amap browser values may be present by design, but their whitelist must be checked later.

---

### Task 3: Transfer reviewed files to the ECS

**Remote paths:**
- `/opt/drivingtest/deploy/`
- `/opt/drivingtest/artifacts/`
- `/opt/drivingtest/database/`

- [ ] **Step 1: Create remote directories**

```powershell
ssh -i C:\Users\ASUS\.ssh\drivingtest_ecs_ed25519 root@120.26.50.6 "install -d -m 750 /opt/drivingtest/deploy /opt/drivingtest/artifacts /opt/drivingtest/database/migrations"
```

- [ ] **Step 2: Transfer only the required files**

Transfer `deploy/docker-compose.yml`, `deploy/nginx.conf`, `deploy/host-nginx.conf`, `deploy/.env.deploy.example`, `artifacts/backend.jar`, the complete `artifacts/frontend-dist` directory, `database/jiakao_yidiantong.sql`, and the four `database/migrations/V*.sql` files. Do not transfer `.git`, `node_modules`, IDE files, logs, local `.env` files, or the SSH key.

- [ ] **Step 3: Verify remote checksums and file presence**

Run `Get-FileHash` locally for the jar and SQL file, `sha256sum` remotely for the same files, and compare the results. Verify the remote frontend contains `index.html` and the remote deployment directory contains the Compose and Nginx files.

---

### Task 4: Create the server-only runtime environment

**Remote file:** `/opt/drivingtest/deploy/.env.deploy`

- [ ] **Step 1: Generate non-chat secrets on the ECS**

Run remotely without printing the generated values:

```bash
openssl rand -base64 36
openssl rand -base64 48
openssl rand -base64 32
```

Use the results for the MySQL root password, JWT secret, and Redis password. Use a separate generated password for the MySQL application user.

- [ ] **Step 2: Create the environment file with AI RAG disabled**

Copy `deploy/.env.deploy.example` to `.env.deploy`, fill the generated database/JWT/Redis values, set `AI_AGENT_ENABLED=true`, `AI_RAG_ENABLED=false`, and enter the operator-provided DashScope API key on the ECS. Set mode and service values so the backend connects to `mysql` and `redis`, not `127.0.0.1`.

- [ ] **Step 3: Protect the environment file**

```bash
chmod 600 /opt/drivingtest/deploy/.env.deploy
```

Do not print the completed file in terminal output or chat.

---

### Task 5: Validate and start the low-memory Compose stack

- [ ] **Step 1: Render Compose without exposing secrets**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml config >/tmp/drivingtest-compose-rendered.yml
```

Expected: exit code 0 and no unresolved-variable error. Do not send the rendered file to chat.

- [ ] **Step 2: Pull only the runtime images**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml pull
```

- [ ] **Step 3: Start the stack**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml up -d
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml ps
```

Expected: MySQL and Redis become healthy; backend and frontend remain running. If the backend restarts, inspect its logs before proceeding.

- [ ] **Step 4: Confirm host port exposure**

```bash
docker ps --format '{{.Names}} {{.Ports}}'
ss -lntp
```

Expected: the host Nginx owns port 80; Compose binds only localhost ports 8080 and 8081, and no Compose container publishes 3306 or 6379.

---

### Task 6: Initialize, back up, and migrate the database

- [ ] **Step 1: Confirm initial schema**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -D "$MYSQL_DATABASE" -e "SHOW TABLES; SELECT COUNT(*) AS questions FROM biz_question;"'
```

- [ ] **Step 2: Create a protected initial backup**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml exec -T mysql sh -c 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction "$MYSQL_DATABASE"' > /opt/drivingtest/backup-initial.sql
chmod 600 /opt/drivingtest/backup-initial.sql
```

- [ ] **Step 3: Apply the four migrations in filename order**

Run each V migration through the MySQL service only after the backup succeeds. Preserve the P0/P1 integrity checks. If a migration exits non-zero, stop and report the database error; do not force it through.

- [ ] **Step 4: Verify migration tables and indexes**

Run the verification statements included at the end of each migration and confirm the AI history and RAG-state tables exist even though RAG itself is disabled.

---

### Task 7: Verify public application and AI behavior

- [ ] **Step 1: Verify Nginx and the Vue application**

```bash
curl -fsS http://127.0.0.1/ | head
curl -i -X POST http://127.0.0.1/api/auth/login -H 'Content-Type: application/json' -d '{}'
```

Expected: the root request returns Vue HTML and the login request returns an application response rather than 502/connection failure.

- [ ] **Step 2: Check backend logs for dependency failures**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml logs --tail=200 backend mysql redis frontend
```

Expected: no Milvus connection attempt is required, no password/API key is printed, and the backend reports successful MySQL/Redis connections.

- [ ] **Step 3: Restart the application containers**

```bash
cd /opt/drivingtest
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml restart backend frontend
docker compose --env-file deploy/.env.deploy -f deploy/docker-compose.yml ps
```

Expected: the named MySQL/Redis volumes remain intact and the application returns to the same state.

- [ ] **Step 4: Verify the AI endpoints with temporary test accounts**

Use a temporary student account to call the existing chat and `/api/ai/driving-agent/advice` endpoints. Confirm DashScope responds, `AI_RAG_ENABLED=false` is reported as transparent knowledge-tool degradation, and no Milvus connection error prevents the Agent response.

- [ ] **Step 5: Verify the public IP in a browser**

Open `http://120.26.50.6/`, test login and the key pages, and inspect browser network requests for `/api`. Confirm Amap requests use an allowed IP/origin before treating map-related behavior as verified.

---

### Task 8: Record operations and handoff

- [ ] **Step 1: Record safe update commands**

Document the Compose pull/restart commands and explicitly prohibit `docker compose down -v` during routine updates.

- [ ] **Step 2: Keep the database backup path and permissions**

Confirm `/opt/drivingtest/backup-initial.sql` is root-readable only and identify where future backups will be stored.

- [ ] **Step 3: Report final status**

Report the public URL, running services, migration status, AI/RAG mode, any remaining Amap whitelist action, and the exact verification evidence. Do not report or include secret values.
