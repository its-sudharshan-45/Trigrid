# Trigrid — Deployment Guide (v1.0.0)

> Production shape: one backend container + one frontend (nginx) container +
> external PostgreSQL 17 (Supabase managed PostgreSQL only, or any PG 17).
> No Redis, Kafka or MongoDB is required. This guide assumes a Docker host;
> TLS is terminated by the host's reverse proxy / load balancer.

## Architecture

```
Internet ──HTTPS──> Host reverse proxy / LB (owner-provided, terminates TLS)
                      │
                      ├─ /        → frontend container (nginx, static SPA, :8080 in-container)
                      └─ /api/    → backend container (Spring Boot, :8080 in-container)
                                        │ Flyway migrations on boot
                                        ▼
                              PostgreSQL 17 — `trigrid` schema
                              (Supabase managed PG or any PG 17)
```

Routing `/` → frontend and `/api/` → backend on the **same origin** is the
recommended topology: CORS then only needs the single public origin, and the
frontend can be built with the default `VITE_API_BASE_URL=/api`.
If the API lives on a separate origin instead, build the frontend with
`TRIGRID_API_BASE_URL=https://<api-host>/api` and list that origin in
`TRIGRID_CORS_ORIGINS`.

**Single backend instance for v1.0.** Execution is restart-safe (PostgreSQL-backed
durable tasks, leases, recovery sweep), but rate limiters are in-process and the
schedulers/pollers run on every instance. Running a second replica is not unsafe
for execution correctness (claiming uses `FOR UPDATE SKIP LOCKED` + leases), but it
multiplies auth/webhook rate limits and poller load — treat scale-out as future work
and document it if you deviate.

## Prerequisites

- Docker Engine + Compose v2 on the host.
- PostgreSQL 17 reachable from the backend container (Supabase session pooler or
  direct connection; see `ENVIRONMENT_SETUP.md` for the Flyway URL caveat).
- A reverse proxy (nginx/Caddy/Traefik/cloud LB) able to terminate TLS and route
  `/` and `/api/` as above — or accept the frontend container's HTTP port directly
  for an internal-only deployment.

## Check the database BEFORE first boot (V13/V14 verification)

Phase 11 (V13) and Phase 12 (V14) migrate on backend boot via Flyway. Before the
first production boot, a person with Supabase SQL Editor access must confirm what
already ran, because Phases 5–11 also shipped manual `docs/sql/*.sql` twins:

1. Does table `trigrid.flyway_schema_history` exist, and which versions are recorded?
2. Do tables `trigrid.audit_logs` (V13) and indexes from V14 already exist?
   (V13/V14 are idempotent — `IF NOT EXISTS` — so Flyway applying them after a
   manual twin run is harmless; the failure mode to avoid is a *partially* applied
   manual run.)

Read-only checks (run in the Supabase SQL Editor; the project team does **not**
run these for you):

```sql
-- Flyway history (may error if the table does not exist yet — that is the answer)
select version, description, success from trigrid.flyway_schema_history order by installed_rank;

-- Objects that must exist after a healthy boot
select table_name from information_schema.tables
 where table_schema = 'trigrid' and table_name in ('audit_logs','organizations','execution_tasks');

select indexname from pg_indexes
 where schemaname = 'trigrid'
   and indexname in ('idx_audit_logs_org_created','idx_workflows_org_updated','idx_executions_org_created');
```

**Canonical path: let Flyway do it.** Start the backend once against the target
database and let it apply pending migrations. Use `docs/sql/phase*.sql` manual twins
only when your DBA process requires pre-application — and then expect Flyway to
re-run idempotent statements on boot. Never run the aggregates
`docs/sql/phase-2-workflow-schema.sql` / `phase-4-execution-schema.sql`: they are
marked SUPERSEDED in Phase 12 (pre-V8…V14).

## Configure

```bash
cp .env.example .env.prod   # then fill real secrets (see ENVIRONMENT_SETUP.md)
chmod 600 .env.prod
```

Key values for the proxied topology:

```bash
TRIGRID_DB_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require&currentSchema=trigrid
TRIGRID_DB_USER=postgres.<project-ref>
TRIGRID_DB_PASSWORD=<from Supabase secrets>
TRIGRID_FLYWAY_URL=jdbc:postgresql://<direct-host>:5432/postgres?sslmode=require&currentSchema=trigrid
TRIGRID_JWT_SECRET=<openssl rand -base64 48>
TRIGRID_ENCRYPTION_KEY=<openssl rand -base64 32>
TRIGRID_ENCRYPTION_KEY_VERSION=1
TRIGRID_CORS_ORIGINS=https://<your-frontend-origin>
TRIGRID_PUBLIC_BASE_URL=https://<your-backend-public-origin>
TRIGRID_FRONTEND_BASE_URL=https://<your-frontend-origin>
TRIGRID_API_BASE_URL=/api        # consumed by docker-compose.prod.yml at build time
```

Do not commit `.env.prod`.

## Deploy

```bash
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
docker compose -f docker-compose.prod.yml ps

# Verify
curl -fs https://<backend-public-origin>/actuator/health
# → {"status":"UP"}   (details are only shown to authorized callers)

# Application logs (structured, one line per event, traceId on every request line)
docker compose -f docker-compose.prod.yml logs -f backend | head -50
```

Then register an account in the UI and run the smoke flow (create a workflow,
execute it manually, check `/executions`).

### Behind a host proxy (typical)

The frontend container publishes `${TRIGRID_FRONTEND_PORT:-80}:8080` (plain HTTP
inside your network). Terminate TLS in nginx/Caddy/Traefik/LB and route:

- `/` → `127.0.0.1:<frontend-port>` (or the compose network)
- `/api/` → the backend. The compose file does not publish the backend port by
  default; either route via the compose network from a proxy container on the same
  network, or uncomment the `127.0.0.1:8080:8080` mapping for a host-level proxy.

Set `TRIGRID_FRONTEND_PORT` to a non-privileged host port (e.g. `8081`) when your
proxy already owns 80/443. The backend needs no published port in this topology
except for the proxy hop above.

> **Rate-limit note:** auth rate limiting keys on the client remote address as seen
> by the backend. Behind a proxy every browser appears as the proxy's address, so
> the effective auth limit becomes shared. If that matters, terminate at a proxy
> that preserves the real client address *and* plan a follow-up to trust exactly
> one proxy hop — do not enable blanket `X-Forwarded-For` trust.

## Update / rollback

- **Update:** pull/build the new images and recreate:
  `docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build`
  Flyway applies new migrations on boot (additive-only policy: migrations are never
  edited after release; roll-forward fixes ship as new versions).
- **Rollback (app):** redeploy the previous image tag
  (`trigrid-backend:1.0.0` / `trigrid-frontend:1.0.0` — retag accordingly).
  Database migrations are additive and backward compatible by policy, so an older
  binary tolerates newer schema; if a migration ever needs reversing, follow the
  rollback statements in the migration/`docs/sql` twin comments (indexes: drop;
  tables: V13 twin documents its rollback).

## Backup & restore (operator responsibility)

Trigrid stores everything in PostgreSQL. Back up the `trigrid` schema with your
provider's tooling (Supabase PITR/backups, or `pg_dump`) and test a restore into a
scratch database before relying on it. The application creates no other state:
refresh tokens do not exist, the queue is table-backed, and the frontend is static.

## Operations

- **Health:** `GET /actuator/health` (public, minimal body). Container healthchecks
  in the images/compose use it (backend) and `/healthz` (frontend).
- **Logs:** structured single-line console logs with `traceId` (the `X-Request-Id`
  response header). Ship container stdout to your log aggregator; no log files are
  written in the container.
- **Execution monitoring:** in-app (`/executions`, failed/reliability views) backed
  by Phase 5 tables — no separate metrics stack in v1.0.
- **Audit:** in-app activity feed (`/organizations/:id/activity`, OWNER/ADMIN) over
  the append-only `audit_logs` table (Phase 11).
- **Graceful shutdown:** SIGTERM drains HTTP (30 s budget); in-flight executions
  recover via the Phase 5 sweep after restart. Compose sets `stop_grace_period: 40s`.
- **Scaling limits (v1.0):** single backend instance; Hikari pool 8 default
  (`TRIGRID_DB_POOL_SIZE`); execution workers 4 default
  (`TRIGRID_EXECUTION_WORKER_THREADS`). Size these together on big hosts.

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Backend crash-loops, `TRIGRID_JWT_SECRET is not configured` | Missing/invalid secrets in `.env.prod` (fail-fast by design) |
| `relation ... does not exist` at boot | Wrong `currentSchema` in JDBC URL, or Flyway couldn't connect — check `TRIGRID_FLYWAY_URL` (poolers in transaction mode can't run DDL) |
| 401 on every UI call | Frontend built with wrong `VITE_API_BASE_URL`, or `TRIGRID_CORS_ORIGINS` missing the public origin |
| OAuth callback lands on error | Redirect URI in the provider console ≠ `<TRIGRID_PUBLIC_BASE_URL>/api/oauth/callback/<provider>` |
| Rate-limit (429) on auth | Shared proxy address bucket — see note above; raise `TRIGRID_AUTH_RATE_PER_MINUTE` deliberately if your topology requires it |
