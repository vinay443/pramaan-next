# infra/

Local development infrastructure, orchestrated by the repo-root `podman-compose.yml`.

| Service      | Image                     | Host port | Purpose                        |
|--------------|---------------------------|-----------|--------------------------------|
| `postgres`   | `docker.io/library/postgres:16` | 5433      | Primary application database   |
| `pgvector`   | `docker.io/pgvector/pgvector:pg16` | 5434      | Vector store (pgvector)        |
| `minio`      | `cgr.dev/chainguard/minio:latest` | 9000/9001 | S3-compatible object storage   |

Init SQL under `postgres/init/` and `pgvector/init/` runs only on first start of an
empty data volume. To re-run it: `podman compose down -v` then `podman compose up -d`.

Credentials are local-only defaults and defined in `podman-compose.yml` /
`.env` at the repo root.
