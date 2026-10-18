# ECS Docker Low-Memory AI Deployment Design

**Date:** 2026-08-10

**Status:** Approved by the user for specification and review

## Goal

Deploy the current DrivingTest project to the Ubuntu 22.04 ECS at `120.26.50.6` for a low-traffic graduation-project demonstration. The deployment must use Docker, keep DashScope chat and the student driving Agent available, and avoid local Milvus because the ECS has only about 1.6 GiB of RAM.

## Confirmed constraints

- The ECS is Ubuntu 22.04 64-bit with SSH on port 22.
- The ECS has about 1.6 GiB RAM, a 1 GiB swap file, and about 30 GiB free on a 40 GiB root disk.
- Expected traffic is small and demonstration-oriented.
- There is no domain name yet; the first public URL is `http://120.26.50.6/`.
- Docker Engine and Docker Compose are installed and running on the ECS.
- Existing Alibaba Cloud/UFW rules belong to the server environment and must not be removed without a separate decision.
- The repository contains substantial uncommitted user changes. Existing application files must remain untouched unless a deployment defect proves a code change is necessary.

## Architecture

Docker Compose runs four application services on one private Compose network:

1. `mysql`: MySQL 8 with a named data volume and first-start initialization from `database/jiakao_yidiantong.sql`.
2. `redis`: Redis with append-only persistence and a password, without a published host port.
3. `backend`: the current Spring Boot jar executed by a Java 17 runtime image. The jar is built on the workstation and mounted read-only so the ECS does not perform a Maven build.
4. `frontend`: Nginx serving the locally built Vue `dist` directory on host-local port 8081.

Milvus, etcd, and MinIO are intentionally absent. The existing host Nginx remains the public edge on port 80 and proxies `/api` to the backend container on host-local port 8080 and browser traffic to the frontend container on host-local port 8081. MySQL and Redis remain reachable only through the Compose network.

## AI behavior

The server environment sets:

```text
AI_AGENT_ENABLED=true
AI_RAG_ENABLED=false
```

DashScope API access is required for model-backed chat and Agent responses, so `DASHSCOPE_API_KEY` is stored only in the server deployment environment. The Agent still executes its database-backed tools for mock-exam statistics, wrong-book data, and student profile data. Its knowledge-search tool receives the existing disabled/unavailable result and the service returns the project’s transparent degraded response; no Milvus connection is attempted during normal startup.

## Build and artifact flow

The workstation has Java 17, Maven, Node.js, and Docker. Because direct Docker Hub access times out from this ECS while `docker.m.daocloud.io` is reachable, the runtime image references use that Docker Hub proxy. The deployment flow is:

1. Run backend tests and package the current source into `artifacts/backend.jar` on the workstation.
2. Run the Vue production build and copy `vue/dist` to `artifacts/frontend-dist`.
3. Transfer only the reviewed source SQL, deployment files, jar, and frontend distribution to `/opt/drivingtest`.
4. Run official Java 17, Nginx, MySQL, and Redis images on the ECS. No Maven or Node toolchain is required on the ECS.

Generated artifacts, `.env` files, node modules, IDE metadata, logs, and SSH material are excluded from the transfer and are never committed.

## Configuration boundaries

The server-only deployment environment supplies:

- MySQL root and application-user passwords.
- Redis password.
- A freshly generated `JWT_SECRET`.
- `DASHSCOPE_API_KEY` and any required backend Amap service credentials.
- Internal service names: `mysql`, `redis`, and the database name `jiakao_yidiantong`.
- `SPRING_DATASOURCE_URL` using `mysql:3306`, `REDIS_HOST=redis`, and the disabled-RAG switches.

The frontend is built with `VITE_BASE_URL=/api`. The existing Amap browser configuration remains a client-side build value and must use an appropriate IP/domain whitelist; it is not used as a backend secret.

## Resource and reliability policy

The Compose configuration uses conservative limits suitable for the observed ECS:

- Spring Boot: approximately 384–512 MiB, with a bounded Java heap.
- MySQL: approximately 256–384 MiB and a small InnoDB buffer pool.
- Redis: approximately 64 MiB.
- Nginx: approximately 32 MiB.

The exact limits are verified against startup logs and available memory before AI smoke tests. All services use `restart: unless-stopped`; Docker logs use rotation; named database and Redis volumes are preserved across application updates. The deployment never uses `docker compose down -v` as a normal rollback step.

## Database lifecycle

On a new named MySQL volume, the main SQL file is imported automatically into `jiakao_yidiantong`. After the first successful startup, a logical backup is taken before applying the ordered migration files:

```text
database/migrations/V20260728__p0_mock_exam_security.sql
database/migrations/V20260728__p1_business_consistency.sql
database/migrations/V20260729__ai_history_persistence.sql
database/migrations/V20260729__ai_rag_index_state.sql
```

The P0/P1 migrations’ integrity checks are preserved. If a migration stops because existing data violates its precondition, deployment pauses for review instead of bypassing the check.

## Network and access

The existing host Nginx serves `http://120.26.50.6/` and proxies API requests without removing the `/api` context path. The Compose frontend and backend bind only to `127.0.0.1:8081` and `127.0.0.1:8080`; the ECS security group and UFW continue to expose only the existing public HTTP entry point. Existing server rules for other services are left unchanged, but the final verification checks that this Compose stack does not publish MySQL or Redis.

HTTPS is deferred until a domain is available. Once a domain exists, the next change can add DNS, certificate issuance, HTTPS redirection, and an Amap domain whitelist without changing the internal service topology.

## Verification and rollback

Verification covers:

- SSH key-only access and Docker/Compose health.
- `docker compose config` without unresolved variables.
- MySQL schema and question-row count.
- Redis health and backend connectivity.
- Vue HTML at `/` and a non-502 `/api/auth/login` response.
- Backend restart with persistent MySQL/Redis volumes.
- Student Agent response with `AI_RAG_ENABLED=false`, including transparent knowledge-tool degradation.
- Browser login and main-page API calls through Nginx.

Before any update, save the current jar/image references and a `mysqldump --single-transaction`. Rollback restores the previous jar/config and database backup when needed; it does not delete named volumes.

## Scope exclusions

- No Milvus installation on the current ECS.
- No domain purchase, ICP filing, HTTPS certificate, or Alibaba Cloud console automation.
- No changes to business Java/Vue code unless runtime verification identifies a deployment-specific defect.
- No exposure of root passwords, database passwords, DashScope keys, Amap secrets, or SSH private keys in chat or Git.
