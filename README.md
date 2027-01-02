# Trigrid

> **Build once. Automate everything.**

Trigrid is a full-stack workflow automation platform. Users design workflows
visually (triggers, conditions, parallels, loops, variables), and the backend
executes them asynchronously with retries, idempotency, durable task recovery and
full execution history — organized into multi-tenant organizations with role-based
access control and an append-only audit log.

> **Current status:** Phases 0–11 are implemented and Phase 12 (production
> readiness) is complete in the working tree: production containers, security
> hardening, measured performance fixes, structured logging, a hardened CI
> pipeline and this documentation set. Target release: **v1.0.0** (see
> [`docs/PRODUCTION_CHECKLIST.md`](docs/PRODUCTION_CHECKLIST.md) for the release gate).

## Core Features

- **Visual workflow builder** — React Flow canvas with typed node configuration,
  serialization/validation, versioning and activation lifecycle.
- **Execution engine** — PostgreSQL-backed durable tasks (`SKIP LOCKED` claiming,
  leases, recovery sweep), state-machine enforcement, per-step attempts,
  idempotency keys, timeouts and cancellation.
- **Advanced flows** — conditionals, parallel branches/joins, loops, workflow
  variables/transforms, merge steps and sub-workflows.
- **Triggers** — manual, scheduled, app-event and HMAC-signed webhook triggers
  (rate-limited, payload-capped).
- **Reliability (Phase 5)** — configurable retries with backoff/jitter, failure
  classification, dead-lettering of unsafe-to-replay steps, manual retry, and
  reliability/failed-execution views.
- **Integrations (Phase 7)** — credential registry (AES-256-GCM encrypted),
  hardened outbound HTTP (SSRF guards, size/timeout caps), inbound/outbound
  webhook request history.
- **OAuth application connectors (Phase 8)** — PKCE + hashed single-use state;
  Google Sheets, Slack and GitHub actions with encrypted token storage and
  connect/disconnect lifecycle.
- **AI workflow builder (Phase 9)** — drafts-only generation from natural language
  against any OpenAI-compatible provider, with strict validation and a debug
  runner; disabled (503) when no provider key/model is configured.
- **Organizations & RBAC (Phase 10)** — multi-tenancy, OWNER/ADMIN/EDITOR/VIEWER
  roles, invitations, `X-Organization-Id` scoping on every resource family.
- **Audit logging (Phase 11)** — append-only `audit_logs` with masked metadata,
  fail-closed reads (OWNER/ADMIN), and an activity-feed UI with filtering.

## Technology Stack

| Layer | Technologies |
|---|---|
| **Frontend** | React 18, TypeScript (strict), Vite 6, Tailwind CSS, React Flow (`@xyflow/react`), Axios, Zustand, Zod, Vitest + Testing Library, Playwright (smoke) |
| **Backend** | Java 21, Spring Boot 3.4 (Web, Security, Data JPA, Validation, Actuator, Mail), Maven, JJWT, BCrypt, Flyway, springdoc OpenAPI |
| **Database** | PostgreSQL 17 — local Docker for dev/Testcontainers; hosted **Supabase as managed PostgreSQL only** in production (no Supabase Auth/Storage/Realtime client usage; optional Supabase Auth token validation for Google sign-in) |
| **Infrastructure** | Docker & Docker Compose (dev dependencies + production app images), GitHub Actions CI |

There is deliberately **no Redis, Kafka or MongoDB**: the PostgreSQL `execution_tasks`
table is the durable queue, and rate limiting is in-process (v1.0 runs a single
backend instance — see [`docs/DEPLOYMENT_GUIDE.md`](docs/DEPLOYMENT_GUIDE.md)).

## Architecture Overview

Trigrid is a **modular monolith** with feature-based package boundaries enforced by
ArchUnit tests:

- **Frontend (`frontend/`)** — visual editor, dashboards, execution monitoring,
  audit activity, admin pages. Talks only to the backend REST API. Holds the access
  token in memory only (a page refresh requires signing in again — a deliberate,
  security-conservative choice).
- **Backend (`backend/`)** — single deployable Spring Boot application
  (`auth`, `user`, `workflow`, `trigger`, `execution`, `engine`, `action`,
  `integration`, `ai`, `connector`, `oauth`, `organization`, `audit`, `security`,
  `common`, `config`). Stateless JWT; per-request organization context from the
  `X-Organization-Id` header, re-verified in services on every operation.
- **Database (`trigrid` schema)** — Flyway-managed (`V0_1`…`V14`), Hibernate
  `ddl-auto=validate`. Row-level security policies exist for Supabase PostgREST
  defence-in-depth; the application layer is the tenancy boundary.
- **Execution (`engine/`, `action/`, `execution/`)** — durable PG task claims with
  leases; a 30-second recovery sweep reclaims expired work and dead-letters
  unsafe-to-replay steps as `UNCERTAIN_OUTCOME` for manual retry.

```
Browser ──> Frontend (nginx static / Vite dev) ──REST+JWT──> Backend (Spring Boot)
                                                                │
                                        PostgreSQL 17 (trigrid schema, Flyway)
```

## Folder Structure

```text
trigrid/
├── backend/                 # Spring Boot API (Dockerfile: production image)
│   ├── pom.xml
│   └── src/main/java/com/trigrid/
├── frontend/                # React SPA (Dockerfile + nginx.conf: production image)
│   ├── package.json
│   ├── e2e/                 # Playwright smoke suite (production stack)
│   └── src/
├── docker-compose.yml       # DEV dependencies only (postgres, redis, mailhog)
├── docker-compose.prod.yml  # PRODUCTION app tier (backend + frontend)
├── docs/                    # Design specs + phase docs (incl. Phase 12 set)
├── .github/workflows/ci.yml # CI gate (tests + Docker builds; no deploy)
├── .env.example             # Backend/container env template (placeholders only)
└── README.md
```

## Prerequisites

- Java 21, Maven 3.9+, Node 22, Docker + Compose v2 (for local PostgreSQL and
  production images). `openssl` (or PowerShell) to generate secrets.

## Local Setup

1. **Environment templates** (never commit filled copies):
   - Copy `.env.example` → `.env` and set real secrets.
     `TRIGRID_JWT_SECRET` (Base64, ≥32 decoded bytes, e.g. `openssl rand -base64 48`)
     and `TRIGRID_ENCRYPTION_KEY` (Base64, exactly 32 bytes,
     `openssl rand -base64 32`) are required — the backend fails fast without them.
   - Copy `frontend/.env.example` → `frontend/.env` (dev API base URL).
2. **Database**: `docker compose up -d postgres` (dev PostgreSQL on `:5432`).
   Redis/MailHog in the dev compose are optional local tools; the app does not
   require them.
3. **Backend** (profile `local` enables Swagger UI):
   ```bash
   cd backend
   mvn spring-boot:run -Dspring-boot.run.profiles=local
   ```
   Flyway migrates the `trigrid` schema on boot. Health: `GET /actuator/health`.
   API docs (local profile): `http://localhost:8080/swagger-ui.html`.
4. **Frontend**:
   ```bash
   cd frontend
   npm install
   npm run dev   # http://localhost:5173
   ```

## Environment Configuration

See [`docs/ENVIRONMENT_SETUP.md`](docs/ENVIRONMENT_SETUP.md) for profiles
(`local`/`prod`/`test`), every variable, secret generation and key rotation.
Rule of thumb: **secrets come from the environment only**, `prod` has no defaults,
and no secret ever belongs in a `VITE_*` variable (it would ship in the bundle).

## Database Setup

- **Local/CI:** Flyway applies `V0_1`…`V14` automatically on backend boot
  (Testcontainers runs the same chain on a fresh PostgreSQL 17).
- **Supabase (production):** use the session-pooler/direct JDBC URLs from
  `ENVIRONMENT_SETUP.md`, then **verify what already ran there before first boot**
  (the manual `docs/sql/*` twins from Phases 5–11): procedure and canonical
  Flyway-first path are in [`docs/DEPLOYMENT_GUIDE.md`](docs/DEPLOYMENT_GUIDE.md).
  Two aggregates are marked SUPERSEDED (Phase 2/4) — never run them.

## Build & Test Commands

### Backend
```bash
cd backend
mvn test        # unit tests + ArchUnit architecture checks
mvn verify      # unit + Testcontainers integration tests + JaCoCo report
```

### Frontend
```bash
cd frontend
npm run typecheck   # strict TypeScript (tsc --noEmit)
npm test            # Vitest + React Testing Library (unit/component)
npm run check:api   # verify committed schema.d.ts matches openapi.json (regen: npm run gen:api)
npm run build       # production build (typecheck + Vite)
npm run test:e2e    # Playwright smoke against a deployed stack (see below)
```

### Browser smoke test (production shape)
The frontend container proxies same-origin `/api/` to the backend, so the
prod compose stack is self-contained. It publishes on
`TRIGRID_FRONTEND_PORT` (default 80); set it to `8080` in `.env.prod` to match
the Playwright default, or override `E2E_BASE_URL`.
```bash
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
cd frontend && npm run test:e2e     # E2E_BASE_URL env var overrides http://localhost:8080
```
Counts from the Phase 12 verification run are recorded in
[`docs/PHASE12_IMPLEMENTATION.md`](docs/PHASE12_IMPLEMENTATION.md).

## Deployment

Production deployment (containers, proxy/TLS topology, pre-boot database
verification, update/rollback, troubleshooting) is documented in
[`docs/DEPLOYMENT_GUIDE.md`](docs/DEPLOYMENT_GUIDE.md); release readiness in
[`docs/PRODUCTION_CHECKLIST.md`](docs/PRODUCTION_CHECKLIST.md).
Nothing deploys automatically: CI only builds and tests.

```bash
cp .env.example .env.prod   # fill secrets; chmod 600
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
# Backend port is network-internal only; probe it inside the stack:
docker compose -f docker-compose.prod.yml --env-file .env.prod exec backend \
  wget -qO- http://127.0.0.1:8080/actuator/health   # → {"status":"UP"}
```

## Documentation

| Document | Contents |
|---|---|
| [`docs/01_PROJECT_OVERVIEW.md`](docs/01_PROJECT_OVERVIEW.md) · [`02_REQUIREMENTS`](docs/02_REQUIREMENTS.md) · [`03_SYSTEM_ARCHITECTURE`](docs/03_SYSTEM_ARCHITECTURE.md) · [`04_DATABASE_DESIGN`](docs/04_DATABASE_DESIGN.md) | Overview, requirements, architecture, schema design |
| [`docs/05_API_DOCUMENTATION.md`](docs/05_API_DOCUMENTATION.md) · [`06_WORKFLOW_ENGINE`](docs/06_WORKFLOW_ENGINE.md) · [`07_SECURITY`](docs/07_SECURITY.md) | API reference, engine design, security design |
| [`docs/08_IMPLEMENTATION_ROADMAP.md`](docs/08_IMPLEMENTATION_ROADMAP.md) · [`09_TESTING_STRATEGY`](docs/09_TESTING_STRATEGY.md) · [`10_DEVELOPMENT_GUIDELINES`](docs/10_DEVELOPMENT_GUIDELINES.md) | Roadmap, testing strategy, guidelines |
| [`docs/PHASE5_RELIABILITY.md`](docs/PHASE5_RELIABILITY.md) · [`PHASE6_ADVANCED_WORKFLOWS`](docs/PHASE6_ADVANCED_WORKFLOWS.md) · [`PHASE7_EXTERNAL_INTEGRATIONS`](docs/PHASE7_EXTERNAL_INTEGRATIONS.md) · [`PHASE8_OAUTH_APPLICATION_CONNECTORS`](docs/PHASE8_OAUTH_APPLICATION_CONNECTORS.md) | Reliability, advanced workflows, integrations, OAuth connectors |
| [`docs/PHASE9_AI_WORKFLOW_BUILDER.md`](docs/PHASE9_AI_WORKFLOW_BUILDER.md) · [`PHASE10_TEAM_COLLABORATION`](docs/PHASE10_TEAM_COLLABORATION.md) · [`PHASE11_IMPLEMENTATION`](docs/PHASE11_IMPLEMENTATION.md) | AI builder, organizations/RBAC, audit logging |
| [`docs/PHASE12_PLAN.md`](docs/PHASE12_PLAN.md) · [`PHASE12_IMPLEMENTATION`](docs/PHASE12_IMPLEMENTATION.md) · [`PHASE12_SECURITY_REVIEW`](docs/PHASE12_SECURITY_REVIEW.md) | **Phase 12: plan, implementation report, security review** |
| [`docs/DEPLOYMENT_GUIDE.md`](docs/DEPLOYMENT_GUIDE.md) · [`ENVIRONMENT_SETUP`](docs/ENVIRONMENT_SETUP.md) · [`PRODUCTION_CHECKLIST`](docs/PRODUCTION_CHECKLIST.md) | **Deployment, environment setup, release checklist** |

## Known Limitations (v1.0.0)

Documented in full in the Phase 12 security review / implementation report.
Headlines: access-token-only sessions (30-minute tokens, no refresh flow);
Slack OAuth without PKCE; in-process rate limiting (single-instance v1.0);
the DELAY node handler (needs durable WAITING execution support) and connector
triggers are not implemented — DELAY nodes validate and save but fail at
runtime with ACTION_NOT_SUPPORTED;
a few list endpoints remain unpaged (bounded by owner/organization).
