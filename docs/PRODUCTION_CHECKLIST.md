# Trigrid — Production Readiness Checklist (v1.0.0)

> Tick each item with evidence before calling a deployment "production". Items
> marked ☐-owner need a human (host/Supabase owner); the agent cannot verify them.
> See `PHASE12_IMPLEMENTATION.md` for what was implemented/tested in Phase 12 and
> `PHASE12_SECURITY_REVIEW.md` for residual risks.

## Baseline & migrations

- [x] Phase 11 committed as its own change (`0755871`) before Phase 12 work
- [ ] ☐-owner Supabase read-only verification done (Flyway history + V13/V14 objects) — `DEPLOYMENT_GUIDE.md`
- [x] Migrations V0_1…V14 reviewed: ordered, additive, idempotent where re-runnable
- [x] Stale `docs/sql/phase-2/4-*.sql` aggregates marked SUPERSEDED (do-not-run)

## Configuration & secrets

- [x] `prod` profile forced in the backend image; secrets have no defaults there
- [x] `.env.example` placeholders only (LLM placeholder defect fixed)
- [x] No secrets in repo, logs, API responses or the frontend bundle (only public `VITE_API_BASE_URL`)
- [ ] ☐-owner `.env.prod` created on the host from a secret store (mode 600), never committed
- [ ] ☐-owner `TRIGRID_CORS_ORIGINS` = exact public frontend origin(s), no wildcards
- [x] Encryption-key rotation supported (`TRIGRID_ENCRYPTION_PREVIOUS_KEY`) — rotate per security review

## Containers & deployment

- [x] Backend multi-stage image (build → JRE, non-root), frontend multi-stage image (node → nginx)
- [x] Healthchecks + restart policy + graceful shutdown in prod compose
- [x] Stack smoke-validated locally with the real images (see implementation doc)
- [ ] ☐-owner TLS terminated at host proxy/LB; `/` → frontend, `/api/` → backend same-origin
- [ ] ☐-owner Backend port not published publicly (localhost/compose-network only)
- [ ] ☐-owner Database backups enabled and one restore rehearsed

## Security

- [x] Explicit security headers on the API (frame deny, nosniff, HSTS, CSP, referrer, permissions)
- [x] Auth endpoints rate-limited; webhook/AI limiters on in prod
- [x] Org isolation + RBAC + fail-closed audit reads verified by existing suites
- [ ] ☐-owner Provider OAuth apps (Google/Slack/GitHub) have the production redirect URIs registered
- [ ] ☐-owner AI provider key set (or deliberately left blank to disable AI)
- [x] Known limitations accepted/documented: access-token-only sessions, Slack PKCE absence, in-process limiters (see security review)

## Observability

- [x] Structured logs with `traceId` correlation (`X-Request-Id` ≡ log `traceId` ≡ audit `request_id`)
- [x] `/actuator/health` minimal public shape; details authorized-only
- [x] Phase 5 execution monitoring + Phase 11 audit feed are the single sources (no duplicates added)
- [ ] ☐-owner Container stdout shipped to the chosen log aggregator with retention

## Testing evidence (Phase 12 runs — see implementation doc for counts)

- [x] Backend unit tests + ArchUnit green
- [x] Backend Testcontainers integration tests green (full Flyway chain V0_1…V14 on fresh PG 17)
- [x] Frontend Vitest suite green; strict typecheck green; OpenAPI contract check green
- [x] Frontend production build green (code-split)
- [x] Playwright smoke suite green against the Docker prod stack
- [ ] ☐-owner Manual matrix with real Google/Slack/GitHub/AI credentials (owner-assisted; never faked)
- [x] CI gates PRs: backend verify + frontend chain + Docker image builds; no auto-deploy

## Release

- [x] Version `1.0.0` in `backend/pom.xml` and `frontend/package.json`
- [x] Release notes drafted (`PHASE12_IMPLEMENTATION.md`)
- [ ] GitHub tag/release — **only on explicit authorization**
- [ ] Production deploy — **only on explicit authorization** with owner-supplied host/credentials
