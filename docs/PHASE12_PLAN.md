# Phase 12 Plan — Production Readiness, Deployment & Final Release (v1.0.0)

> **Status: APPROVED AND IMPLEMENTED (2026-12-31).** Reviewer approved decisions
> D-1…D-7 as recommended in §11; implementation results are recorded in
> `docs/PHASE12_IMPLEMENTATION.md`. This document remains the analysis/gate record:
> §7–§11 below were proposals at approval time.

---

## 1. Baseline verified 2026-12-31 (analysis snapshot)

| Item | Evidence |
|---|---|
| Branch | `main`, HEAD `832c6b9` ("Merge pull request #6 …/development") |
| Remote sync | `git fetch origin` → `git rev-list --left-right --count HEAD...origin/main` = `0  0` (up to date; `pull` is a no-op — nothing to fast-forward) |
| Working tree | **Dirty — Phase 11 is implemented but uncommitted** (see §1.1) |
| Backend | Single-module Maven modular monolith, Spring Boot 3.4.1, Java 21 (`backend/pom.xml:8-21`), 308 main Java files, 13 `@RestController`s, 33 `@Service`s, 21 JPA repositories, 21 `@Entity`s (`TrigridApplication.java:9-17`) |
| Frontend | React 18.3 + strict TS + Vite 6 (`frontend/package.json:16-39`), 10 feature folders under `frontend/src/features/` |
| Database | PostgreSQL 17, `trigrid` schema, Flyway `V0_1`…`V13` (14 files, `backend/src/main/resources/db/migration/`), Hibernate `ddl-auto: validate` (`application.yml:24-29`) |
| Tests present (not re-run in this analysis step) | Backend: 58 test files (44 `*Test` + 13 `*IT` + base) ≈358 unit / ≈81 IT methods; Frontend: 31 Vitest files. Testcontainers PG 17, never H2 (`IntegrationTestBase.java:23-46`); JaCoCo report at `verify`, no coverage gate (`pom.xml:196-214`) |

### 1.1 Known baseline caveat — Phase 11 is uncommitted (decision required before implementation)

The working tree on top of `main@832c6b9` contains the entire Phase 11 change set,
modified and untracked, not yet committed or pushed:

- Code: `backend/.../audit/` (7 files), `AuditRecorderPort`, `AuditActionType`,
  `AuditResourceType`, wiring edits in `WorkflowService`, `OrganizationService`,
  `IntegrationService`, `ConnectorAccountService`, `ReliabilityService`, `OAuthCallbackService`.
- Migration: `V13__phase11_audit_logging.sql` (plus `docs/sql/phase11_audit_logging.sql` twin).
- Frontend: `ActivityPage`, `activityApi`, `AuditActionBadge`, router/layout/store edits.
- Docs: `docs/PHASE11_PLAN.md`, `docs/PHASE11_IMPLEMENTATION.md` ("implemented and
  automated-tested locally … pending deployment — Supabase SQL not executed").

**Recommendation (needs reviewer approval): commit/PR Phase 11 as its own change first.**
Phase 12 hardening must start from a committed, green baseline; folding Phase 11 into a
Phase 12 commit would make the release diff unreviewable and mixes feature work into a
hardening phase. This plan's implementation steps (§7+) assume that baseline decision.

### 1.2 Docs inventory (Phases 0–11)

- `docs/01…10_*.md` — original design specs (roadmap `08_…` uses old phase numbering 0–8;
  later implementation phases 5–11 reuse numbers with new meanings). All still valid as design input.
- `PHASE5_RELIABILITY.md` — Phase 5 durable tasks/leases/recovery described; no test-results section.
- `PHASE6…9_*.md` — implemented + tested per their docs (known Phase 6 gap: DELAY/NOTIFICATION handlers missing).
- `PHASE10_PLAN.md` (pre-implementation) + `PHASE10_TEAM_COLLABORATION.md`; `PHASE11_PLAN.md` + `PHASE11_IMPLEMENTATION.md`.
- **No Phase 12 docs exist yet** (this plan is the first). `README.md:7` is stale — still claims
  "Phase 1 … is implemented".

---

## 2. Existing infrastructure (verified — reuse, do not duplicate)

### 2.1 Runtime topology today

```
Browser ──HTTPS──> [no proxy/static host defined yet]
                     │
Frontend (Vite dev server :5173 in dev; static build = 1 JS chunk ≈712 KB, CSS ≈42 KB)
                     │ REST/JSON + Authorization: Bearer + X-Organization-Id
Backend (Spring Boot :8080, modular monolith, stateless JWT)
                     │ JDBC (Hikari pool 8) + Flyway on boot
PostgreSQL 17 ── local Docker (`docker-compose.yml:2-17`) or Supabase managed PG (prod)
```

- Queue: PostgreSQL-backed durable tasks are the real queue — `execution_tasks` with
  `FOR UPDATE SKIP LOCKED` claim (`DurableTaskService.java:60-70`), 1 s poller
  (`ExecutionTaskPoller.java:27-44`), 30 s recovery sweep (`ExecutionRecoveryService.java:67-102`).
  `InProcessJobQueue` (fixed pool, default 4 workers, unbounded `LinkedBlockingQueue`) is only
  an in-memory hand-off. **No Redis/Kafka/MongoDB in the application path** — Redis/MailHog in
  `docker-compose.yml:19-39` are dev-only dependencies not used by the app (`TRIGRID_QUEUE=inprocess`).
- Phase 5 reliability and Phase 11 audit already exist and are wired (`ReliabilityService:
  32-211`, `audit/AuditService.java:52`, `AuditRecorderPort.java:28-69`). Phase 12 reuses both;
  it must not create parallel execution-history/audit stores.
- Auth: HS256 JWT, 30 min TTL, claims `sub/role/iat/exp/jti/iss` only (`JwtService.java:23-150`);
  BCrypt(12); every request re-loads the account and rejects disabled accounts
  (`JwtAuthenticationFilter.java:64-69`); frontend keeps the access token in memory only
  (`authStore.ts` — never localStorage; refresh ⇒ re-login).

### 2.2 Configuration today

| Profile | Where | Behaviour |
|---|---|---|
| base | `application.yml:1-122` | Everything env-overridable; DB default `change-me-local` (`:8`); JWT/encryption secrets default empty ⇒ fail-fast at boot; springdoc **not** disabled; actuator `health,info` only, details `when_authorized` (`:44-51`); **no `logging:` section, no `server.shutdown`** |
| local | `application-local.yml` | show-sql off; springdoc/swagger-ui on |
| prod | `application-prod.yml:1-27` | DB/JWT/encryption/CORS/public-base-url all required (no defaults); swagger disabled; rate limits forced on |
| test | `application-test.yml` | Hard-coded test secrets (test-only scope); rate limits off; pollers delayed 1 h to avoid contention |

- Root `.env.example` exists and is placeholders-only, **with one defect**: lines 50–51 set
  `TRIGRID_LLM_API_KEY=TRIGRID_LLM_API_KEY` / `TRIGRID_LLM_MODEL=TRIGRID_LLM_MODEL` literally.
  Empty means "AI disabled"; the literal placeholder would enable AI with a bogus key. Fix in Phase 12.
- `frontend/.env.example` — single var `VITE_API_BASE_URL` (correct: no secrets in frontend bundle possible).
- `.gitignore:1-6` correctly ignores `.env`, `.env.*` (except examples), `*.pem`, `*.key`.
  Root `.env` exists locally, untracked, ignored (verified `git check-ignore`). **Must not be overwritten.**
- **No default profile is declared anywhere** — safety in prod depends on activating `prod`
  (see gap G-CONF-2).

### 2.3 Containers / CI today (verified absences)

- **No `Dockerfile` anywhere in the repo. No `.dockerignore`. No nginx/static-serving config.**
  `docker/` contains only `.gitkeep`. `docker-compose.yml` (39 lines) runs dev dependencies only
  (postgres/redis/mailhog) — no backend/frontend services.
- CI: single workflow `.github/workflows/ci.yml:1-47` — push/PR to `main`; backend
  `mvn -B verify` (Temurin 21, ITs run via Testcontainers on the Ubuntu runner); frontend
  `npm ci → typecheck → check:api → test → build` (Node 22). **No deployment, no Docker build,
  no artifacts/coverage upload, no lint, no dependency/security scanning, no `dependabot.yml`.**
  PR template exists (`.github/pull_request_template.md`).

### 2.4 Database today

- 14 Flyway migrations `V0_1,V1…V13`, ordered, additive; versions V8/V9/V10/V11 pairs are
  byte-identical to `docs/sql/phase{5,6,7,8}_*.sql` manual twins; V12/V13 twins are
  schema-identical with extra comments/verification blocks; `phase-2/4-*.sql` aggregates are
  **stale** (pre-V8…V12 — must never be run standalone against a current schema).
- Indexes are strong for owner-scoped legacy paths (V6) and audit feeds (V13: org-leading
  composites). Organization-era composite indexes are the gap (G-PERF-2).
- RLS exists only where Supabase PostgREST matters (V12 org tables, V13 audit) — backend connects
  as owner/service role and bypasses it by design; app-layer org checks are the real boundary.
- Orphan schema: `notifications` (V5) and `password_reset_tokens` (V1) have no entity/repository/service.
- `executions.organization_id` (V12) is **unmapped** in the `Execution` entity — org scoping goes
  through a `workflows` EXISTS subquery (correct, but an extra query and an unusable index).

---

## 3. Production-readiness gaps (register — drives §7 workstreams)

Severity = release risk if shipped as-is. All items evidence-backed in this analysis.

| ID | Gap | Severity | Evidence |
|---|---|---|---|
| G-BASE-1 | Phase 11 uncommitted on `main`; release baseline unclear | **Blocker (process)** | §1.1 |
| G-DB-1 | Whether V13 (and V8–V12 manual twins) already ran in Supabase is **unverified** — Flyway boot vs manual SQL could double-apply or mismatch `flyway_schema_history` | **Blocker (release)** | `PHASE11_IMPLEMENTATION.md`; V13 is idempotent (`IF NOT EXISTS` + drop/create policy) so re-run is safe *if* history is understood first — needs owner read-only verification (§8) |
| G-DEP-1 | No Dockerfiles, no production compose, no static frontend serving — deployable artifact does not exist | **Blocker** | §2.3 |
| G-CONF-1 | No graceful shutdown (`server.shutdown` unset); in-flight executions rely solely on recovery sweep | High | `application.yml:36-42` (absence) |
| G-CONF-2 | Base profile carries dev DB password default + swagger on; prod safety requires external `prod` activation, nothing enforces/forces it in a container entrypoint | High | `application.yml:8`, `application-prod.yml` |
| G-CONF-3 | `.env.example` LLM placeholder defect (literal `TRIGRID_LLM_API_KEY`) | Medium | `.env.example:50-51` |
| G-SEC-1 | No explicit security headers in the filter chain (no CSP/HSTS/frame options configured in code; relies on Spring defaults) | High | `SecurityConfig.java:49-74` (no `.headers()`) |
| G-SEC-2 | No rate limiting on auth endpoints (register/login) or general API; existing limiters in-process only (webhook 60/min/token, AI 10/min/user), webhook limiter fails open | High | `WebhookRateLimiter.java:14-71`, `AiRateLimiter.java:13-62`; no auth limiter exists |
| G-SEC-3 | No user refresh-token/revocation flow (access-token-only, 30 min TTL). Mitigated by short TTL + per-request DB account reload; `REFRESH_TOKEN_INVALID` error code is dead | Medium (document-or-decide) | `JwtService.java`, `AuthController.java:36-61`, `ErrorCode.java:15` |
| G-SEC-4 | Encryption key rotation impossible: single key, decrypt ignores stored `keyVersion` — rotating `TRIGRID_ENCRYPTION_KEY` orphans all ciphertexts | High (operational) | `CredentialEncryptionService.java:31-112` |
| G-SEC-5 | Slack OAuth has no PKCE (Google/GitHub do); `UserRole.ADMIN` emitted but never enforced (authz is service-layer `OrganizationPermission` matrix — sound, but platform-admin is dead config); no `@PreAuthorize` anywhere | Medium | `OAuthProvider.java:23`, `UserRole.java:3-6` |
| G-OBS-1 | No structured logging config: no `logging:` section, no `logback-spring.xml`; MDC `traceId` is produced (`RequestTraceFilter.java:31`) but no pattern renders it | High | §2.2 |
| G-OBS-2 | No custom health indicators/metrics; `monitoring/` is a stub (`package-info` only); actuator exposes health/info but DB-readiness beyond Spring default is unverified in prod shape | Medium | `application.yml:44-51` |
| G-PERF-1 | N+1 risks: `OrganizationService.listMine` 2N+1 (`:215-218`), member lookups per row (`:643`), workflow list per-row version loads + lazy active-version (`WorkflowService.java:696,755-771`), execution summaries per-row fallbacks (`ExecutionService.java:243-252`), connector `countByProvider` loads-and-sizes (`:120-122`), `ReliabilityService.stats` ≈9 correlated counts (`:132-148`) | High | §5 of DB audit (sub-agent, spot-verified) |
| G-PERF-2 | Missing org-leading composite indexes `(organization_id,status,created_at)` for workflows/executions/…; `(owner_id,created_at)` for integrations/connected-accounts; workflow search uses leading-wildcard `LIKE` on `lower()` (seq scan per search) | Medium | V12:65-69; `WorkflowService.java:861-866` |
| G-PERF-3 | Unpaged list endpoints (integrations, connected accounts, orgs/members/invitations, workflow versions, attempts/retries); thread pools (≈12 threads) vs Hikari pool 8 contention risk; unbounded in-memory queue; 1 s task poll ×N instances | Medium | `IntegrationController.java:40-41` etc.; `InProcessJobQueue.java:41-50`; `application.yml:9-13` |
| G-FE-1 | No code-splitting: single ≈712 KB JS chunk, all routes statically imported (`AppRouter.tsx`, `vite.config.ts:4-6` has no build config); auth token in-memory only ⇒ page refresh logs the user out (UX limitation, security-conservative) | Medium | §2.1 |
| G-TEST-1 | **No browser E2E at all** (no Playwright/Cypress anywhere); backend "integration" tests are Testcontainers API-level, frontend tests are jsdom component tests. Full user-journey coverage (auth→build→execute→webhook→audit) does not exist | High | Repo-wide search: no playwright/cypress config/deps |
| G-TEST-2 | JaCoCo produces reports but gates nothing; no frontend coverage gate; CI discards build output and runs no container build | Medium | `pom.xml:196-214`, `ci.yml` |
| G-DOC-1 | README stale (claims Phase 1, Kafka, "Phase 1 implemented"); no deployment/production/env docs; Phase 5 doc lacks test results; `docs/sql/phase-2/4-*.sql` stale and dangerous if run | Medium | `README.md:7,16,24-25` |

**Strengths to preserve (do not weaken):** deny-by-default filter chain + stateless JWT with
alg-confusion rejection (`JwtService.java:116-127`); fail-fast secrets (empty/wrong-size ⇒ boot
failure, messages never echo values); CORS validator rejecting empty/wildcard origins
(`SecurityConfig.java:86-98`); service-layer org isolation with 404-for-non-members
(`OrganizationService.java:123-172`); AES-256-GCM credential encryption with AAD; hashed
single-use OAuth state + PKCE (Google/GitHub); masked audit metadata + fail-closed audit reads;
durable PG task queue with leases/`SKIP LOCKED`/recovery (safe across restarts); sanitized
error envelope (`GlobalExceptionHandler.java:25-172`).

---

## 4. Security assessment (summary — full review is a Phase 12 deliverable)

Full document `docs/PHASE12_SECURITY_REVIEW.md` will be produced during implementation.
Analysis-stage findings (each needs a fix-or-accept decision, §7 WS-3):

- **AuthN:** JWT validation is strong (signature+issuer+claims, exp distinction, generic
  `TOKEN_INVALID`). BCrypt 12 + timing-equalized login + generic credential error. Gaps:
  no refresh/revocation (G-SEC-3), no login rate limiting / lockout (G-SEC-2).
- **AuthZ:** Single matrix `OrganizationPermission` (`OrganizationPermission.java:12-38`),
  enforced in services with org re-verification per request; non-members get 404, members
  without permission 403, both audit-recorded. Audit reads fail closed without org port.
  Legacy null-org = owner-only semantics must be preserved. Platform `ADMIN` role is unenforced
  dead config (decide: remove from claims or document as reserved).
- **API:** CORS explicit-origin only (good); validation via bean-validation + sanitized
  envelope (good); **security headers not explicitly configured (G-SEC-1)** — verify what
  Spring defaults emit, then set CSP/HSTS/frame-options/X-Content-Type-Options deliberately
  (note: API-only backend ⇒ strict `default-src 'none'`-style headers are largely safe; the
  static frontend host owns page CSP if applicable).
- **Secrets:** env-only in prod profile; encryption/JWT fail-fast; log maskers exist
  (`DefaultSensitiveDataMasker`, `SensitiveJsonMasker`) and no secret-logging statements were
  found by grep. `.env.example` defect G-CONF-3. Key rotation G-SEC-4 is the main operational
  risk — plan a keyring-capable decrypt (current key + `keyVersion`-selected previous key)
  **or** document rotation procedure (re-encrypt job) — reviewer decision, §11.
- **OAuth:** hashed single-use state, encrypted PKCE verifier, server-fixed redirect URIs,
  tokens encrypted at rest, generic callback redirects. Slack PKCE absence (G-SEC-5) —
  confirm Slack's current PKCE support; if unsupported, document compensating state controls.
- **Webhooks:** HMAC-signed, token-hashed, rate-limited, payload-capped (256 KiB) — keep.
  Limiter fails open when disabled — acceptable for dev, must be forced-on in prod (already is
  via `application-prod.yml:25-26`).

## 5. Performance assessment (summary)

Method in implementation: measure first (Testcontainers IT timings, `EXPLAIN` on the hot
specs), fix only proven hotspots, re-measure. Candidate fixes from analysis (verify before acting):

1. `listMine` / member-list N+1 → single joined/count queries (G-PERF-1).
2. Workflow list: fetch-join active version / batch versions (G-PERF-1).
3. Composite org indexes — **any new index ships as a new Flyway migration (V14+)**, never by
   editing V12/V13 (§8).
4. Page the unbounded endpoints or cap with documented bounds (G-PERF-3) — API-shape change,
   needs care with frontend clients + OpenAPI regen (`gen:api`/`check:api`).
5. Frontend: route-level `React.lazy` splitting + measure chunk sizes before/after (G-FE-1).
   No new dependencies; `@xyflow/react` stays the big chunk — editor route split is the win.
6. Rebalance Hikari pool vs executor threads with numbers, not guesses (G-PERF-3).

**Non-goals:** no query-semantics changes, no caching layer, no Redis (rule §12.4 of the brief),
no virtual-thread/thread-pool redesign beyond measured pool sizing.

## 6. Deployment architecture (proposed)

Host-agnostic container deployment on the existing PostgreSQL/Supabase architecture.
**No hosting account, credential, or cloud service is assumed** — the deliverable is a
production Compose file + images runnable on any Docker host; actual provisioning needs
explicit authorization (brief §12.14) and is out of scope for the implementation step.

```
Internet ──TLS──> Reverse proxy / host LB (owner-provided; terminates HTTPS)
                    │
                    ├─ /        → frontend container (nginx:alpine, static dist, SPA fallback, non-root)
                    └─ /api/    → backend container(s) (multi-stage Maven→JRE 21, non-root, prod profile)
                                      │  Flyway on boot (single instance migrates; see below)
                                      ▼
                              Supabase PostgreSQL (managed PG only, trigrid schema)
                              or any PostgreSQL 17 via TRIGRID_DB_URL
```

Key decisions baked into the proposal:

- **Backend images:** multi-stage (`maven:3.9-eclipse-temurin-21` build → `eclipse-temurin:21-jre-alpine`
  runtime, non-root user, `SPRING_PROFILES_ACTIVE=prod` set in-image), actuator healthcheck.
- **Frontend image:** `node:22-alpine` build → nginx-alpine serving `dist/` with SPA fallback and
  cache headers for hashed assets; `VITE_API_BASE_URL` is build-time ⇒ production build-arg
  documented, defaulting to a same-origin `/api` path behind the proxy.
- **Multi-instance reality check:** execution is restart-safe (PG durable tasks + leases +
  recovery sweep), but rate limiters are per-instance, the 1 s poller/`ScheduleTicker` run on
  every instance (correctness via `SKIP LOCKED`/leases/idempotency keys, duplicate-fire and
  poll-load consequences documented), and Flyway must not race ⇒ **v1.0 ships one backend
  instance** behind the proxy; horizontal scale-out is documented future work, not a v1 claim.
- **Graceful shutdown:** `server.shutdown=graceful` + lifecycle timeout, non-root entrypoint
  handling SIGTERM; in-flight work drains or is recovered by the existing sweep (G-CONF-1).
- **Dev compose stays dev-only:** `docker-compose.yml` (postgres/redis/mailhog) unchanged in
  spirit; new `docker-compose.prod.yml` contains only backend+frontend (+ relies on external PG).
  No Redis/Kafka/MongoDB anywhere (brief rules).
- **Env contract:** the image reads secrets exclusively from environment; `.env.example` becomes
  the canonical placeholder list (G-CONF-3 fixed); prod profile refuses boot without them (already true).

## 7. Phase 12 implementation workstreams (for approval — NOT started)

Sequenced so each workstream lands green CI before the next. Estimated order:

### WS-0 — Baseline (gates everything)
- [ ] Reviewer decides §1.1 (commit Phase 11 separately) and §8 V13 verification outcome.
- [ ] Full baseline run recorded: `mvn verify`, `npm run typecheck/test/build`, `check:api`.
      *Acceptance:* counts + timings captured in `PHASE12_IMPLEMENTATION.md` as the "before" picture.

### WS-1 — Production configuration (§2 of brief)
- Graceful shutdown; force `prod` profile in container entrypoint; structured logging config
  (JSON-friendly pattern incl. `%X{traceId}`, log levels per profile — also serves §6 obs);
  fix `.env.example` LLM placeholders; audit every `application*.yml` default for prod-safety.
  *Acceptance:* app boots with `prod` + env-only secrets, fails fast with any secret missing,
  logs carry traceId, SIGTERM drains cleanly.

### WS-2 — Docker & deployment (§3)
- `backend/Dockerfile` (multi-stage, non-root), `frontend/Dockerfile` + nginx conf,
  `.dockerignore`s, `docker-compose.prod.yml` (backend+frontend, healthchecks, restart policy,
  env_file), README/DEPLOYMENT_GUIDE commands.
  *Acceptance:* `docker compose -f docker-compose.prod.yml up` against a fresh PG 17 yields a
  working stack: frontend served, `/api/actuator/health` UP, register→login→create→execute works.

### WS-3 — Security hardening (§4) → `docs/PHASE12_SECURITY_REVIEW.md`
- Explicit security headers; auth-endpoint rate limiting (reuse in-process limiter pattern,
  prod-forced); verify/close remaining items or document acceptance (Slack PKCE, platform
  ADMIN, refresh-token decision §11); encryption-key rotation approach (§11 decision);
  secret-scan of repo + frontend bundle (`dist`) for leaked keys.
  *Acceptance:* security review doc with severity/fix/remaining-limitation per finding; tests
  added for headers + auth limiting; no behaviour regressions in existing suites.

### WS-4 — Performance (§5), measured
- Baseline timings → fix G-PERF-1 hotspots with tests → optional V14 indexes (new migration,
  idempotent, twin SQL in `docs/sql/`) → frontend route splitting with before/after chunk sizes.
  *Acceptance:* before/after numbers in implementation doc; no speculative changes.

### WS-5 — Observability (§6)
- Structured logging (with WS-1), traceId everywhere, actuator health stays minimal-exposure
  (no credentials/component versions beyond Spring defaults for authorized callers), startup/
  shutdown logs, verify Phase 5 `/failed|reliability` + Phase 11 audit remain the single
  sources (no duplicate stores).
  *Acceptance:* log sample in docs; health endpoint response documented; no sensitive detail exposed.

### WS-6 — Database & migration readiness (§7) → deployment/verification guide
- Audit V0_1…V13 ordering/compatibility (largely done in this analysis; formalize);
  V13-in-Supabase verification procedure (§8); mark `docs/sql/phase-2/4-*.sql` SUPERSEDED;
  `docs/DEPLOYMENT_GUIDE.md` DB section (Flyway-first boot path vs manual-SQL path — pick one
  canonical path: **Flyway on backend boot**, manual twins only where a DBA must pre-run).
  *Acceptance:* guide exists; no migration edited; any new index = V14+.

### WS-7 — End-to-end testing (§8)
- Run existing suites in full (must stay green, nothing skipped/weakened).
- Manual E2E checklist per brief §8 (auth, engine incl. conditional/parallel/loop/webhook/retry,
  Sheets/Slack/GitHub connect+disconnect, AI valid/invalid/provider-down, org invites/roles/
  isolation, audit feed/filter/redaction) executed against the Docker prod stack; real-provider
  steps that need owner credentials are marked **manual, owner-assisted** — never faked.
- Browser E2E: Playwright is **not** in the repo (G-TEST-1). Proposal: add a minimal Playwright
  smoke suite (login, create workflow, execute, audit view) gated to the prod-stack compose,
  run manually/CI-optional — *reviewer decision §11* (new devDependency; brief §12.3 says no
  unnecessary dependencies — a smoke suite that catches deploy breakage is justified, but it is
  a choice).
  *Acceptance:* test matrix in implementation doc distinguishing automated / manual / not-run.

### WS-8 — CI/CD (§9)
- Extend `.github/workflows/ci.yml`: keep backend `verify` + frontend chain; add Docker image
  builds (backend+frontend, no push), migration validation via the Testcontainers ITs (already
  inherent — keep), dependency review (`dependabot.yml` optional), job timeouts/concurrency.
  **No auto-deploy** (brief §9/§12.14). Branch protection = repo setting (documented, owner-applied).
  *Acceptance:* PR checks cover compile+tests+typecheck+API-contract+prod builds+images.

### WS-9 — Documentation & release (§10–11)
- Rewrite `README.md` (accurate status, stack, arch diagram, local+prod setup, env table, testing);
  `PHASE12_IMPLEMENTATION.md`, `PHASE12_SECURITY_REVIEW.md`, `DEPLOYMENT_GUIDE.md`,
  `ENVIRONMENT_SETUP.md`, `PRODUCTION_CHECKLIST.md`; release notes for **v1.0.0** (no GitHub
  release/tag without authorization); version bump `0.1.0-SNAPSHOT → 1.0.0` in `pom.xml`/
  `package.json` as the final step.
  *Acceptance:* a developer who never saw Trigrid can run it from README alone (verified by WS-2 stack test).

## 8. Database deployment & V13 verification (critical pre-release check)

**Question that must be answered by the Supabase owner (read-only) before prod boot:**
has `docs/sql/phase11_audit_logging.sql` (or Flyway V13) already been executed in the hosted
Supabase project, and does `trigrid.flyway_schema_history` exist/contain which versions?

Safe facts established here: V13 is idempotent (table/index `IF NOT EXISTS`, policy
drop-then-create, RLS enable) so Flyway running it after a manual twin is harmless *to objects*;
the risk is history-table inconsistency (manual runs never write history, so Flyway believes
V13 unapplied — which is fine given idempotency — but the same logic must be confirmed for
V8–V12 twins before first prod boot). This analysis **did not and will not execute Supabase SQL**
(brief §12.8). The implementation step will ship a read-only verification checklist
(`SELECT` version/table/policy inventory statements for the owner to run) inside
`DEPLOYMENT_GUIDE.md`. **No deployment assumes either answer until the owner confirms.**

## 9. Observability plan (summary)

Reuse: `RequestTraceFilter` (traceId MDC), Phase 5 reliability endpoints, Phase 11 audit,
actuator health (details only when authorized). Add: structured log pattern with traceId +
service/profile fields (WS-1), graceful-shutdown logs, documented health-response contract.
No new metrics stack (no Prometheus/Grafana mandate in brief; Spring defaults stay the boundary —
decision recorded in §11 if the reviewer wants more).

## 10. Testing strategy (summary)

| Layer | Exists today | Phase 12 action |
|---|---|---|
| Backend unit (44 files) + ArchUnit | Yes | Run full; add tests only for new behaviour (headers, auth limiting, perf fixes) |
| Backend IT (13 files, Testcontainers PG, real Flyway) | Yes — covers auth, workflows, executions, Phase 5/6/7/8/11, OpenAPI contract | Run full via `mvn verify`; new V14 (if any) covered by existing IT boot |
| Frontend (31 files, Vitest+RTL) + typecheck + `check:api` | Yes | Run full; add tests for pagination/splitting changes if any |
| Browser E2E | **None** | §WS-7 decision: minimal Playwright smoke vs documented manual matrix |
| Manual/provider E2E (real Google/Slack/GitHub/AI keys) | n/a | Owner-assisted checklist; results labelled manual, never claimed automated |

Rules honoured throughout: no test deleted/skipped/weakened; counts reported from actual runs.

## 11. Decisions needed from reviewer (before implementation)

1. **D-1 (blocker):** Commit Phase 11 as its own PR/commit first? (recommended: yes)
2. **D-2 (blocker):** Supabase V13/V8–V12 execution status — owner to confirm per §8.
3. **D-3:** Encryption-key rotation: implement keyring decrypt now, or document re-encryption
   runbook and defer? (recommended: keyring-capable decrypt — small, contained in
   `CredentialEncryptionService` — flagging because it touches the security core)
4. **D-4:** Refresh tokens: implement in Phase 12, or accept access-only (30 min) +
   DB-reload revocation for v1.0 and document as known limitation?
   (recommended: accept + document for v1.0 — no storage/UX redesign in a hardening phase)
5. **D-5:** Browser E2E: add minimal Playwright smoke suite (new devDependency), or ship v1.0
   with the manual matrix only? (either is defensible; Playwright is recommended if CI time allows)
6. **D-6:** Hosting target for `docker-compose.prod.yml` validation (any Docker host locally is
   enough for WS-2 acceptance; actual cloud provisioning is separately authorized — brief §12.14).
7. **D-7:** Multi-instance: confirm v1.0 = single backend instance (§6 rationale).

## 12. Release strategy (v1.0.0)

1. WS-0…WS-9 green → version bump to `1.0.0` (`backend/pom.xml:16`, `frontend/package.json:4`).
2. `CHANGELOG`/release-notes draft in `PHASE12_IMPLEMENTATION.md` (features, hardening,
   known limitations §3 register carry-over, deployment pointer).
3. Tag `v1.0.0` + GitHub release **only on explicit authorization** (brief §11).
4. Production deploy **only on explicit authorization** with owner-supplied host/credentials;
   "deployment-ready" (WS-2 stack test passed) is reported distinctly from "deployed" (brief §13).

## 13. Explicit non-goals & rule compliance

- No Redis/Kafka/MongoDB; no new services beyond frontend-static + backend containers.
- No Supabase SQL execution by the agent; no `.env` overwrite; no migration rewrites/deletes;
  no data deletion; no test skipping/weakening; no auth weakening; no commit/push/deploy
  without authorization (this plan file itself stays uncommitted until the reviewer says otherwise).
- No new features: DELAY/NOTIFICATION handlers, connector triggers, refresh-token UX, and
  multi-instance scale-out remain documented limitations, not Phase 12 work.

---

**Next step: reviewer approval of §11 decisions → WS-0 baseline run. Implementation does not
start until this plan is reviewed (per brief: "Wait for plan review before implementation").**
