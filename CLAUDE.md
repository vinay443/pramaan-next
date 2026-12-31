# CLAUDE.md — Pramaan Next

Guidance for AI assistants and contributors. Keep responses concise.

## Stack

- **Java 21 + Spring Boot** — backend / core services (`backend-java/`)
- **Go** — agents / technical collectors (`agents-go/`)
- **React + TypeScript** — frontend (`frontend-react/`)
- **PostgreSQL / pgvector / object storage (MinIO)** — persistence (`infra/`, root `podman-compose.yml`)
- **No Python** anywhere in the stack.

## Isolation

- The existing ECS codebase is **read-only reference** (separate repo, `../ecs-enterprise-backup`).
- **Never modify any file outside `pramaan-next/`.**
- **Never import or copy runtime code from the old ECS.** Reference it for behavior and contracts only; reimplement in this stack.

## Team ownership

| Path              | Owner      |
|-------------------|------------|
| `backend-java/`   | Teammate 1 |
| `contracts/`      | Teammate 1 |
| `infra/`          | Teammate 1 |
| `agents-go/`      | Teammate 2 |
| `frontend-react/` | Teammate 3 |

Coordinate before changing files outside your area.

## Rules

- **`./start.sh` is the only way to run things.** Every feature must work by running `./start.sh` and picking a
  menu option: no environment variables, flags or extra commands. Setup (certificates, packages, profiles,
  waiting for containers) belongs in `start.sh` or `podman-compose.yml`. What cannot work that way must say why
  in the UI (e.g. "Collection failed: ...").
- **Reuse before creating.** Check for an existing endpoint/service/contract before adding one.
- **No duplicate APIs or services.**
- **Mock or simulate** external systems that are unavailable locally.
- Run **focused tests only** (the tests relevant to the change), not full suites.
- **Never commit or push unless explicitly requested.**
- Keep Claude responses concise.

## Layout

| Path             | Stack                               | Purpose                         |
|------------------|-------------------------------------|---------------------------------|
| `backend-java/`  | Java 21, Spring Boot, Maven Wrapper | Core backend service            |
| `agents-go/`     | Go 1.23                             | Agent / collector runtime       |
| `frontend-react/`| React 18 + TypeScript + Vite        | Web UI                          |
| `contracts/`     | OpenAPI, protobuf                   | Shared cross-service interfaces |
| `infra/`         | SQL init, service notes             | Local infra config              |
| `docs/`          | Markdown                            | Setup and design docs           |

Root `podman-compose.yml` (run with Podman, never Docker) runs PostgreSQL, pgvector, and MinIO for local dev.

## Common commands

```bash
# infra
export PODMAN_COMPOSE_PROVIDER=podman-compose
podman machine start         # if not already running
podman compose up -d
podman compose down          # add -v to wipe data volumes

# backend
cd backend-java && ./mvnw verify        # mvnw.cmd on Windows
./backend-java/run-local.sh             # manual run against Podman Postgres — waits for pg_isready, avoids the start-order race below

# agents
cd agents-go && go build ./... && go test ./...

# frontend
cd frontend-react && npm install && npm run build
```

See `docs/DEVELOPER_SETUP.md` for tool installation and verification.

## Decision log

- **2026-12-30** — **Known behaviour, deliberately left as is:** with `pramaan.ai.vector-store=pgvector`
  (the default profile, so `start.sh` D and L), the **whole application** (JPA and Flyway, not only embeddings)
  uses the `pramaan_vectors` database in the `pgvector` container (port 5434). `pramaan` on the `postgres`
  container (port 5433) holds no application tables. Cause: the `pgVectorDataSource` bean in `AiConfig` is the
  only `DataSource` bean, so Spring Boot does not create the one from `spring.datasource.*`, and
  `PRAMAAN_DB_URL` has no effect. Do not "fix" without a data migration: existing records would disappear from
  the app. R (`dev` profile, `memory` vector store) is unaffected. The Phase 1 Postgres controls (DB-001,
  PGX-001) open their own connection to `spring.datasource.url`; the other live Postgres queries use the
  application's `JdbcTemplate` and therefore read pgvector. To throw away-test a migration, override
  `PRAMAAN_AI_PGVECTOR_URL`, not `PRAMAAN_DB_URL`. This supersedes the "pgvector is not wired" statement in
  the 2026-09-15 entry below.
- **2026-12-30** — `start.sh` D/L/R always load the `phase1-local` Spring profile (strict predefined-query
  controls bound to the local containers) and pass the running container names to the backend, so a control
  whose container is down reports why. D skips `yugabytedb` below 5 GiB of Podman memory (`oracle` below
  2.5 GiB) and then stays `SIMULATED`. L also gets the `Asia/Kolkata` JVM timezone (was option D only).
- **2026-12-30** — Moved from Docker to Podman (`podman compose` with
  `PODMAN_COMPOSE_PROVIDER=podman-compose`; Windows uses the WSL Podman
  machine). `docker-compose.yml` is now `podman-compose.yml` with fully
  qualified images tagged as in `../ecs-poc-v2/podman-compose.yml`, so
  `postgres`, `pgvector`, `mysql`, `nginx`, `aerospike`, `minio` and `ubi9`
  float within a tag (this replaces the 2026-10-28 pinning and MinIO rebuild).
  MinIO is `cgr.dev/chainguard/minio` run as `0:0`; `rhel` is UBI9. Entries
  below that say Docker describe the same behavior under Podman. In Git Bash,
  set `MSYS_NO_PATHCONV=1` before `podman exec`/`run` with absolute container
  paths.
- **2026-09-15** — `pgvector` and `minio` containers start under `start.sh`
  option D (and option L) but are not currently wired into `backend-java`
  (`pramaan.ai.vector-store` defaults to memory / object store defaults to
  filesystem). This is intentional, not a bug — do not "fix" by adding
  pgvector/MinIO client wiring without a separate discussion.
- **2026-09-15** — Docker Postgres (option D, `run_demo`) fails to start with
  `FATAL: invalid value for parameter "TimeZone": "Asia/Calcutta"` on Windows
  hosts whose OS zone is "India Standard Time": pgjdbc sends this as a
  top-level startup-packet parameter (computed from the JVM's default
  `TimeZone`, independent of any `?options=...` JDBC URL override), and
  Postgres 16 dropped that legacy tz-database alias. Fixed by forcing
  `-Duser.timezone=Asia/Kolkata` as a JVM arg on the option-D backend launch
  only (`start.sh`'s `run_demo`, via `BACKEND_EXTRA_JVM_ARGS`). A `TZ`/`PGTZ`
  env var on the `postgres` service would NOT fix this — it only changes the
  container's own default zone, not the value the client sends, which is
  what Postgres validates and rejects.
- **2026-10-28** — Compose images pinned (no `:latest`). Upstream MinIO
  stopped publishing free Docker images in Oct 2025, so `quay.io/minio/minio`
  returned 401 on a clean Docker (aborting every other pull) and `minio/minio`
  on Docker Hub has no patched tag. MinIO is now the third-party rebuild
  `coollabsio/minio:RELEASE.2025-10-15T17-29-55Z` (patched 2025-10-15 release;
  local dev only; same entrypoint, `MINIO_ROOT_USER/PASSWORD`, ports, `/data`,
  and `mc ready local` healthcheck). Fallback if it ever disappears:
  `pgsty/minio` (community fork). Heavy LIVE-mode POC services (oracle,
  yugabyte, mysql, aerospike, rhel, nginx) are behind the `poc` compose profile
  so plain `docker compose up -d` stays light (postgres/pgvector/minio), but
  `start.sh` option D is the full demo and includes them by default
  (`WITHOUT_POC=1` opts out for low-resource machines; L is core only).
  `start.sh` D/L pre-pull images one at a time (3 attempts, backoff): a core
  pull failure is fatal with a retry command; a POC pull failure degrades —
  core (plus any POC services that did pull) starts and the backend stays
  SIMULATED. D sets `predefined-queries.mode=LIVE` only when every POC service
  is pulled and healthy (no partial LIVE); POC health timeouts only warn.

- **2026-09-15** — Manually chaining `docker compose up -d && cd backend-java
  && ./mvnw spring-boot:run` is a race: `docker compose up -d` returns as soon
  as the container process starts, not once Postgres accepts connections, so
  Flyway intermittently hits `Connection to localhost:5433 refused` on a cold
  start. `start.sh` already avoids this for its own flows (`wait_for_port` /
  `wait_for_container_healthy` before starting the backend). For manual runs
  outside `start.sh`, use `backend-java/run-local.sh`, which polls
  `pg_isready` on the `pramaan-postgres` container before handing off to
  Maven — do not reintroduce the bare `&&` chain in docs or scripts.
