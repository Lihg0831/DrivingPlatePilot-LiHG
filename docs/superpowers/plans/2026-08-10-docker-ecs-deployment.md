# Alibaba ECS Docker Deployment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deploy the DrivingTest Vue/Spring Boot application to the Ubuntu 22.04 ECS at `120.26.50.6` with Docker Compose, MySQL, Redis, Milvus, and an HTTP reverse proxy suitable for a low-traffic graduation-project demonstration.

**Architecture:** Build the Spring Boot application as a Java 17 image and the Vue application as a Vite/Nginx image. Nginx is the only public application container and serves the Vue files while proxying `/api` to Spring Boot. MySQL, Redis, and the Milvus standalone dependency chain remain on the private Docker network; only the ECS security group ports 22, 80, and later 443 are exposed.

**Tech Stack:** Ubuntu 22.04, Docker Engine, Docker Compose, Spring Boot 3.2.5, Java 17, Vue 3/Vite 5, Nginx, MySQL 8, Redis 7, Milvus standalone, DashScope.

---

### Task 1: Establish revocable SSH access

**Files:**
- Create locally: `C:/Users/ASUS/.ssh/drivingtest_ecs_ed25519` and its `.pub` file outside the repository.
- Modify remotely: `/root/.ssh/authorized_keys`.

- [ ] **Step 1: Generate a deployment key on the operator workstation**

Run in PowerShell:

```powershell
ssh-keygen -t ed25519 -f C:\Users\ASUS\.ssh\drivingtest_ecs_ed25519 -C "drivingtest-deploy-2026-08-10"
Get-Content C:\Users\ASUS\.ssh\drivingtest_ecs_ed25519.pub
```

The second command prints only the public key. Do not transmit the private key.

- [ ] **Step 2: Add the public key through Alibaba Cloud Workbench or serial console**

Run the first command as the existing root user, paste the complete public-key line printed in Step 1 when the terminal waits for input, and press Enter. Then run the remaining commands:

```bash
install -d -m 700 /root/.ssh
read -r public_key
printf '%s\n' "$public_key" >> /root/.ssh/authorized_keys
chmod 600 /root/.ssh/authorized_keys
```

- [ ] **Step 3: Verify key-only access from the deployment workstation**

```powershell
ssh -i C:\Users\ASUS\.ssh\drivingtest_ecs_ed25519 -o BatchMode=yes -o StrictHostKeyChecking=accept-new root@120.26.50.6 "id -u; uname -a; docker --version 2>$null"
```

Expected: the first value is `0`, followed by the Ubuntu kernel information. Docker may not be installed yet and may produce no Docker line.

---

### Task 2: Prepare the ECS host and Docker runtime

**Files:**
- Create remotely: `/opt/drivingtest`.
- Create remotely: `/etc/apt/keyrings/docker.asc` and `/etc/apt/sources.list.d/docker.list`.

- [ ] **Step 1: Install Docker Engine and Compose**

Run remotely as root:

```bash
apt-get update
apt-get install -y ca-certificates curl gnupg openssl ufw
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
printf '%s\n' "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo \"$VERSION_CODENAME\") stable" > /etc/apt/sources.list.d/docker.list
apt-get update
apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker
docker version
docker compose version
```

Expected: Docker Engine and the Docker Compose plugin report installed versions.

- [ ] **Step 2: Configure the host firewall without losing SSH access**

The Alibaba Cloud security group must already permit TCP 22 from the administrator IP and TCP 80 from the Internet. Then run:

```bash
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable
ufw status verbose
```

Do not expose 8080, 3306, 6379, 19530, 9000, or 9001 through either the security group or UFW.

- [ ] **Step 3: Create the deployment directory**

```bash
install -d -m 750 /opt/drivingtest
```

---

### Task 3: Add reproducible Docker deployment artifacts

**Files:**
- Create: `deploy/backend.Dockerfile` for a Java 17 Spring Boot image.
- Create: `deploy/frontend.Dockerfile` for a Node build followed by Nginx static serving.
- Create: `deploy/nginx.conf` for Vue fallback routing and `/api` reverse proxying.
- Create: `deploy/docker-compose.yml` for backend, frontend, MySQL, Redis, etcd, MinIO, and Milvus.
- Create: `deploy/.env.deploy.example` containing variable names and safe defaults only.
- Create or modify: root, `springboot`, and `vue` `.dockerignore` files so local `node_modules`, build output, IDE files, logs, and secrets are not copied into images.

- [ ] **Step 1: Define backend image behavior**

The backend image must compile with Java 17, run the generated Spring Boot jar, expose container port 8080, and receive all production values through environment variables. The image must not contain `.env` files, API keys, database passwords, or SSH material.

- [ ] **Step 2: Define frontend image behavior**

The frontend image must run `npm ci`, run `npm run build`, copy `vue/dist` to Nginx, and use `VITE_BASE_URL=/api`. Nginx must use `proxy_pass http://backend:8080;` without removing the `/api` prefix because the backend context path is `/api`.

- [ ] **Step 3: Define private service networking**

Compose must use service names rather than `127.0.0.1` for container-to-container connections:

```text
SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/jiakao_yidiantong
REDIS_HOST=redis
MILVUS_HOST=milvus-standalone
MILVUS_PORT=19530
```

Only the frontend/Nginx service publishes port 80. MySQL, Redis, Milvus, etcd, and MinIO use the internal Compose network and named volumes.

- [ ] **Step 4: Configure MySQL initialization**

Mount `database/jiakao_yidiantong.sql` into MySQL's initialization directory and set `MYSQL_DATABASE=jiakao_yidiantong`. The script is executed only when the named MySQL volume is first initialized. Never use `docker compose down -v` on a deployed instance unless the database has been backed up and data removal is intentional.

- [ ] **Step 5: Configure AI dependencies**

Because AI is enabled, Compose must start the Milvus dependency chain and the backend must receive `DASHSCOPE_API_KEY`, `AI_RAG_ENABLED=true`, `AI_AGENT_ENABLED=true`, `AI_EMBEDDING_MODEL=text-embedding-v4`, and the RAG collection settings. DashScope credentials are entered into the server-only deployment environment and never committed to Git or exposed to Vue.

---

### Task 4: Build and transfer the application without local secrets

**Files:**
- Transfer source and deployment artifacts to `/opt/drivingtest`.
- Create remotely: `/opt/drivingtest/.env.deploy` with operator-supplied secrets and runtime values.

- [ ] **Step 1: Verify the working tree and exclude generated material**

Before packaging, inspect `git status --short` and exclude `.git`, `node_modules`, `vue/dist`, IDE metadata, runtime logs, temporary files, and all `.env` files except a reviewed safe example. Keep `database/jiakao_yidiantong.sql` and the migration SQL files.

- [ ] **Step 2: Transfer the reviewed source tree**

Use the verified SSH key and `scp`/SFTP to transfer the source and deployment artifacts to `/opt/drivingtest`. Confirm the remote copy contains `springboot/pom.xml`, `vue/package.json`, `database/jiakao_yidiantong.sql`, and the `deploy` directory.

- [ ] **Step 3: Create the server-only environment file**

Generate strong values on the server:

```bash
openssl rand -base64 48
openssl rand -base64 32
```

Use the generated values for `JWT_SECRET`, the MySQL root password, and the Redis password. Add the operator's DashScope API key and existing Amap server credentials directly on the server. Set file permissions:

```bash
chmod 600 /opt/drivingtest/.env.deploy
```

The environment file must define the service names above, the database name `jiakao_yidiantong`, and the public frontend base URL `/api`.

---

### Task 5: Start services and apply database migrations safely

**Files:**
- Read: `database/migrations/V20260728__p0_mock_exam_security.sql`.
- Read: `database/migrations/V20260728__p1_business_consistency.sql`.
- Read: `database/migrations/V20260729__ai_history_persistence.sql`.
- Read: `database/migrations/V20260729__ai_rag_index_state.sql`.

- [ ] **Step 1: Validate the rendered Compose configuration**

```bash
cd /opt/drivingtest
docker compose --env-file .env.deploy -f deploy/docker-compose.yml config >/tmp/drivingtest-compose.yml
```

Expected: Compose renders successfully and the output contains no unresolved variable names. Do not print the environment file or the rendered configuration into chat because it contains secret values.

- [ ] **Step 2: Build and start the stack**

```bash
cd /opt/drivingtest
docker compose --env-file .env.deploy -f deploy/docker-compose.yml up -d --build
docker compose --env-file .env.deploy -f deploy/docker-compose.yml ps
```

Expected: MySQL, Redis, etcd, MinIO, Milvus, backend, and frontend are running or healthy. If a service is restarting, stop and inspect its logs before proceeding.

- [ ] **Step 3: Confirm the initial schema and take a backup**

```bash
cd /opt/drivingtest
docker compose --env-file .env.deploy -f deploy/docker-compose.yml exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -D jiakao_yidiantong -e "SHOW TABLES; SELECT COUNT(*) AS questions FROM biz_question;"'
docker compose --env-file .env.deploy -f deploy/docker-compose.yml exec -T mysql sh -c 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction jiakao_yidiantong' > /opt/drivingtest/backup-initial.sql
chmod 600 /opt/drivingtest/backup-initial.sql
```

- [ ] **Step 4: Apply migrations in filename order after the backup**

Run the four `V*.sql` files in lexical order through the MySQL container and inspect each result. The P0 and P1 scripts intentionally stop on inconsistent existing data; do not bypass their checks. Re-run the verification queries included in each script and verify that the AI tables exist before enabling AI smoke tests.

---

### Task 6: Verify application, AI, and public access

**Files:**
- Read logs from the Docker Compose services.
- Optional later modification: `deploy/nginx.conf` only if a browser-specific fallback or upload limit is needed.

- [ ] **Step 1: Verify the frontend and proxy**

```bash
curl -fsS http://127.0.0.1/ | head
curl -i -X POST http://127.0.0.1/api/auth/login -H 'Content-Type: application/json' -d '{}'
```

The first request must return the Vue HTML. The second must return an application response, not a 502 or connection failure.

- [ ] **Step 2: Verify service logs and restart behavior**

```bash
cd /opt/drivingtest
docker compose --env-file .env.deploy -f deploy/docker-compose.yml logs --tail=200 backend frontend mysql redis milvus-standalone
docker compose --env-file .env.deploy -f deploy/docker-compose.yml restart backend frontend
docker compose --env-file .env.deploy -f deploy/docker-compose.yml ps
```

Expected: the backend reconnects to MySQL, Redis, and Milvus after restart and no credentials are printed in logs.

- [ ] **Step 3: Verify AI with temporary test accounts**

Use a temporary administrator JWT to call `/api/ai/rag/status` and index subjects 1 and 4 only after Milvus is healthy. Use a temporary student JWT to call `/api/ai/driving-agent/advice`. Confirm the response belongs to the authenticated student and that no real user credentials are written into the deployment plan or logs.

- [ ] **Step 4: Verify the public IP and Amap configuration**

Open `http://120.26.50.6/` in a browser, exercise login and the main pages, and inspect the browser network panel for `/api` responses. Add the public IP or future domain to the Amap JS API whitelist; do not disable key restrictions for a public deployment.

---

### Task 7: Operations, backup, and SSH cleanup

**Files:**
- Create remotely: a scheduled backup script under `/opt/drivingtest/ops/`.
- Create remotely: a Docker log-rotation configuration.

- [ ] **Step 1: Configure restart policies and logs**

All long-running services must use `restart: unless-stopped`. Configure Docker log rotation so a demo deployment cannot fill the disk.

- [ ] **Step 2: Schedule database backups**

Keep daily compressed `mysqldump --single-transaction` backups outside the MySQL data volume and test one restore into a separate temporary database before relying on the backup.

- [ ] **Step 3: Remove temporary root SSH access**

After deployment verification, create a dedicated deployment user with only the Docker and required administrative permissions, remove the temporary deployment public key from `/root/.ssh/authorized_keys`, and restrict the Alibaba Cloud security-group SSH source to the administrator IP.

- [ ] **Step 4: Record rollback commands**

Before every image update, save the current Compose image IDs and database backup. Roll back by restoring the previous image/tag and database backup if a migration or application update fails. Never remove named volumes during a normal application rollback.

---

## Self-review

- The server prerequisites, Docker-only deployment preference, no-domain HTTP access, low expected traffic, AI/DashScope requirement, Milvus requirement, database initialization, migrations, verification, and cleanup are all covered.
- The plan does not include production passwords, API keys, SSH private keys, or other secrets.
- The current repository has no Docker deployment artifacts, so Task 3 must be completed before remote startup.
