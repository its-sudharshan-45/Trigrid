> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Implementation Roadmap

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 08 · Implementation Roadmap |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |
| **Estimated duration** | 8 to 12 weeks (this plan uses 12) |

---

## Table of Contents

1. [Roadmap Overview](#1-roadmap-overview)
2. [Guiding Rules](#2-guiding-rules)
3. [Module Dependencies](#3-module-dependencies)
4. [Phase 0: Project Setup](#4-phase-0-project-setup)
5. [Phase 1: Foundation and Authentication](#5-phase-1-foundation-and-authentication)
6. [Phase 2: Workflow Management](#6-phase-2-workflow-management)
7. [Phase 3: Visual Workflow Builder](#7-phase-3-visual-workflow-builder)
8. [Phase 4: Core Execution Engine](#8-phase-4-core-execution-engine)
9. [Phase 5: Reliability and Advanced Backend](#9-phase-5-reliability-and-advanced-backend)
10. [Phase 6: Monitoring and Integrations](#10-phase-6-monitoring-and-integrations)
11. [Phase 7: AI Integration](#11-phase-7-ai-integration)
12. [Phase 8: Testing and Deployment](#12-phase-8-testing-and-deployment)
13. [Milestones](#13-milestones)
14. [MVP Completion Criteria](#14-mvp-completion-criteria)
15. [Risks and Mitigations](#15-risks-and-mitigations)
16. [Compressed 8-Week Variant](#16-compressed-8-week-variant)
17. [Weekly Working Rhythm](#17-weekly-working-rhythm)

---

## 1. Roadmap Overview

```mermaid
gantt
    title Trigrid 12-Week Plan
    dateFormat  YYYY-MM-DD
    axisFormat  W%W
    section Foundation
    Phase 0 Setup                 :p0, 2027-01-04, 3d
    Phase 1 Auth and Foundation   :p1, after p0, 11d
    section Core Product
    Phase 2 Workflow Management   :p2, after p1, 7d
    Phase 3 Visual Builder        :p3, after p2, 14d
    Phase 4 Execution Engine      :p4, after p3, 14d
    section Advanced
    Phase 5 Reliability and Infra :p5, after p4, 14d
    Phase 6 Monitoring and Integ. :p6, after p5, 7d
    Phase 7 AI Integration        :p7, after p6, 7d
    section Delivery
    Phase 8 Testing and Deploy    :p8, after p7, 7d
```

| Phase | Focus | Weeks | Tier |
|---|---|:---:|:---:|
| 0 | Repository, tooling, Docker Compose | 0.5 | Setup |
| 1 | Auth, JWT, dashboard shell | 1.5 | MVP |
| 2 | Workflow CRUD and versions | 1 | MVP |
| 3 | Visual builder (React Flow) | 2 | MVP |
| 4 | Core execution engine | 2 | MVP |
| 5 | Retry, idempotency, Redis, Kafka, scheduler | 2 | ADV |
| 6 | Monitoring UI and integration hardening | 1 | MVP/ADV |
| 7 | AI workflow generator | 1 | ADV |
| 8 | Tests, CI/CD, deployment, docs | 1 | Delivery |

> **Calendar note:** dates in the Gantt chart are illustrative. Shift them to your actual start date and placement-season deadlines.

---

## 2. Guiding Rules

| # | Rule |
|---|---|
| R1 | **Vertical slices.** Finish a feature end to end (API, UI, tests) before starting the next. |
| R2 | **A working MVP comes first.** Do not touch Kafka or AI until a webhook can run a workflow through the engine. |
| R3 | **Understand every line.** Use AI as an assistant, not a replacement. Be able to explain each controller, service, and query ([10_DEVELOPMENT_GUIDELINES.md](10_DEVELOPMENT_GUIDELINES.md)). |
| R4 | **Tests alongside code.** Every phase ends with tests for what was built. |
| R5 | **Commit daily, demo weekly.** Keep a working `main` and record a short clip each Friday. |
| R6 | **Cut scope, not quality.** If behind schedule, drop an ADV feature rather than ship untested code. |
| R7 | **Documentation as you go.** Update these docs when a design decision changes. |

---

## 3. Module Dependencies

```mermaid
flowchart TD
    P0[Phase 0<br/>Setup] --> P1[Phase 1<br/>Auth]
    P1 --> P2[Phase 2<br/>Workflow CRUD]
    P2 --> P3[Phase 3<br/>Visual builder]
    P2 --> P4[Phase 4<br/>Execution engine]
    P3 --> P4
    P4 --> P5[Phase 5<br/>Reliability, Redis, Kafka]
    P4 --> P6[Phase 6<br/>Monitoring, integrations]
    P5 --> P6
    P2 --> P7[Phase 7<br/>AI generator]
    P3 --> P7
    P4 --> P7
    P5 --> P8[Phase 8<br/>Testing and deploy]
    P6 --> P8
    P7 --> P8
```

| Dependency | Why |
|---|---|
| Auth before everything | Ownership checks apply to all resources |
| Workflow CRUD before builder and engine | Both consume the definition format |
| Definition validator before the engine | The engine assumes validated graphs |
| Engine before retry and Kafka | Reliability layers wrap a working engine |
| Integrations before email and HTTP actions run for real | Actions need credentials and integration records |
| Validator and builder before AI | AI output goes through the validator and shows in the editor |

---

## 4. Phase 0: Project Setup

**Goal:** a clean repository where `docker compose up` starts the dependencies and both apps run.

| ID | Task | Done when |
|---|---|---|
| P0-01 | Create monorepo: `backend/`, `frontend/`, `docs/`, `docker/` | Structure matches the guidelines |
| P0-02 | Copy these ten docs into `docs/` | Docs committed |
| P0-03 | Spring Boot project (Java 21, Maven) with Web, Security, JPA, Validation, Actuator, Flyway, PostgreSQL | App starts and `/actuator/health` is `UP` |
| P0-04 | Vite + React + **TypeScript (strict)** + Tailwind frontend | Hello page renders; `tsc --noEmit` passes |
| P0-05 | `docker-compose.yml` with PostgreSQL, Redis, MailHog (Kafka added in Phase 5) | Containers healthy |
| P0-06 | Environment configuration (`.env.example`, profiles `local`/`test`/`prod`) | No secrets in Git |
| P0-07 | Git setup: `.gitignore`, branch protection, PR template, commit convention | First PR merged |
| P0-08 | Minimal GitHub Actions: backend build and tests; frontend type-check, lint, and tests | Green check on `main` |
| P0-09 | Create a **Supabase** project; copy the **session pooler** connection details; connect from Spring Boot over TLS (`SELECT 1`); configure the Flyway connection ([04 §10](04_DATABASE_DESIGN.md#10-hosting-on-supabase)) | App connects; Flyway creates schema `trigrid` |

**Exit criteria:** fresh clone to running stack in under 10 minutes using the README.

---

## 5. Phase 1: Foundation and Authentication

**Goal:** users can register, log in, and see an authenticated dashboard shell.

### Backend

| ID | Task | Requirement |
|---|---|---|
| P1-01 | Flyway `V1`: `users`, `password_reset_tokens` | Reset table created now to avoid a later migration; reset endpoints are ADV (FR-AUTH-08) |
| P1-02 | `User` entity, repository, `BCryptPasswordEncoder(12)` | FR-AUTH-03 |
| P1-03 | Register endpoint with validation and duplicate check | FR-AUTH-01, 02 |
| P1-04 | JWT service (issue and verify), `JwtAuthenticationFilter` | FR-AUTH-04, 05 |
| P1-05 | `SecurityFilterChain`: public vs protected routes, CORS | |
| P1-06 | Login endpoint, generic errors, `GET /api/auth/me` | |
| P1-07 | Global exception handler and response envelope | |
| P1-08 | Profile update and change password | FR-AUTH-06, 07 |
| P1-09 | Unit and integration tests for auth | |

### Frontend

| ID | Task |
|---|---|
| P1-10 | App shell: router, layout, navigation, protected routes |
| P1-11 | Register and login pages with validation and error display |
| P1-12 | Axios instance with token injection and `401` handling |
| P1-13 | Auth store (in-memory token) and logout |
| P1-14 | Dashboard shell with placeholder cards |
| P1-15 | Profile and settings page |
| P1-16 | Generate TypeScript API types from the OpenAPI spec (`openapi-typescript`) and add an npm script; CI checks they are current | `src/types/api` builds |

**Exit criteria:** a new user registers, logs in, sees the dashboard, and cannot call protected APIs without a token.

---

## 6. Phase 2: Workflow Management

**Goal:** workflows can be created, listed, edited, versioned, and activated (without execution yet).

| ID | Task | Requirement |
|---|---|---|
| P2-01 | Flyway `V2`: `workflows`, `workflow_versions`, `workflow_triggers` | |
| P2-02 | Entities and repositories with ownership-aware queries | NFR-SEC-03 |
| P2-03 | Definition DTOs (nodes, edges, settings) and JSON mapping | |
| P2-04 | `WorkflowValidator`: node types, trigger count, edges, cycles, reachability | FR-WF-06 |
| P2-05 | Create, get, list (pagination, search, filter), delete (soft) | FR-WF-01..04 |
| P2-06 | Update creates a new immutable version with `baseVersion` conflict check | FR-WF-07 |
| P2-07 | Activate and deactivate; webhook token generation (hashed storage) | FR-WF-05, FR-TRG-01 |
| P2-08 | *(ADV, build after M3)* Version list, get, restore endpoints | FR-WF-08 |
| P2-09 | Frontend: workflow list page, create dialog, status badges, search | |
| P2-10 | Tests: validator unit tests, ownership tests, version tests | |

**Exit criteria:** from Postman or the UI you can create a workflow, edit it (new version), activate it, and see validation errors for a broken graph.

---

## 7. Phase 3: Visual Workflow Builder

**Goal:** a usable drag-and-drop editor that saves and loads real definitions.

| ID | Task | Requirement |
|---|---|---|
| P3-01 | Integrate `@xyflow/react`; canvas with pan, zoom, mini-map, controls | FR-ED-01 |
| P3-02 | Node palette: triggers, condition, actions (drag to add) | FR-ED-02 |
| P3-03 | Custom node components with icons, labels, and handles | |
| P3-04 | Condition node with `true` and `false` source handles | FR-ED-06 |
| P3-05 | `editorStore` (Zustand): nodes, edges, selection, dirty flag | |
| P3-06 | Config panel framework; forms for each node type | FR-ED-04 |
| P3-07 | Serialize and deserialize to and from the definition JSON using the typed `WorkflowDefinition` union and a zod schema ([06 §2.5](06_WORKFLOW_ENGINE.md#25-typescript-types-frontend)) | |
| P3-08 | Save (PUT) and load; show backend validation errors on nodes | FR-ED-05 |
| P3-09 | Activate and deactivate controls; unsaved-changes guard | FR-ED-07 |
| P3-10 | Connection rules in the UI (one trigger, one incoming edge per node) | |
| P3-11 | Webhook URL display and copy (shown once on creation) | |
| P3-12 | Component tests for the store and serializers | |

**Exit criteria:** build the onboarding workflow visually, save it, reload the page, and get the same graph back.

---

## 8. Phase 4: Core Execution Engine

**Goal:** a webhook or manual run executes a workflow correctly end to end. This is the **heart of the MVP**.

| ID | Task | Requirement |
|---|---|---|
| P4-01 | Flyway `V3`: `executions`, `execution_steps`, `execution_logs`, `records` | |
| P4-02 | `ExecutionStateMachine` with unit tests for every legal and illegal transition | FR-EXE-04 |
| P4-03 | `TriggerService.fire(...)`: create execution (`PENDING`), return `202` | FR-EXE-01, 03 |
| P4-04 | Webhook controller with token lookup, payload cap, content-type check | FR-TRG-01 |
| P4-05 | Manual run endpoint: any non-deleted status, full validation, latest saved version | FR-TRG-02, 08, 09 |
| P4-06 | `InProcessJobQueue` (`@Async` thread pool) behind the `ExecutionJobQueue` interface | |
| P4-07 | `ExpressionResolver` (path-only) with thorough tests | FR-ACT-08 |
| P4-08 | `ConditionEvaluator` with all operators and type rules | FR-CND-01..06 |
| P4-09 | `ExecutionEngine`: traversal, context, branching, `SKIPPED` marking | FR-EXE-02 |
| P4-10 | `ActionHandler` interface and registry; `LogHandler` first | |
| P4-11 | Flyway `V4`: `credentials`, `integrations` *(moved here from Phase 6: email needs them)* | FR-INT-01 |
| P4-12 | `CredentialEncryptionService` (AES-256-GCM, AAD, key version) | NFR-SEC-02 |
| P4-13 | Integration CRUD with write-only secrets (SMTP and HTTP API) and a minimal integrations page | FR-INT-01, 02 |
| P4-14 | `HttpRequestHandler` with timeouts and the **SSRF guard** | FR-ACT-02, NFR-SEC-04 |
| P4-15 | `SendEmailHandler` using an SMTP integration (MailHog locally); depends on P4-13 | FR-ACT-01 |
| P4-16 | `DatabaseActionHandler` on the owner-scoped `records` store (validated `collection`, parameterized SQL) | FR-ACT-03 |
| P4-17 | Basic failure handling: capture error, mark step and execution `FAILED` | FR-RTY-08 |
| P4-18 | Step and log persistence with secret masking | FR-MON-06 |
| P4-19 | Execution timeout deadline | FR-EXE-06 |
| P4-20 | Basic scheduled trigger (poll `next_fire_at` with `SKIP LOCKED`) | FR-TRG-03 |
| P4-21 | Engine unit tests and an end-to-end test (webhook to `SUCCESS`) | |

**Exit criteria:** `curl` a webhook → execution runs → email lands in MailHog → record saved → execution `SUCCESS`, with every step stored.

> **Checkpoint:** this is **Milestone M3 (MVP engine)**. Tag the repo (`v0.3-engine`) and record a demo before continuing.

---

## 9. Phase 5: Reliability and Advanced Backend

**Goal:** make the engine trustworthy under failure and ready to scale.

| ID | Task | Requirement |
|---|---|---|
| P5-01 | Exception classification: `RetryableActionException` vs `NonRetryableActionException` in all handlers | FR-RTY-01 |
| P5-02 | `RetryPolicy` and `RetryManager` with exponential backoff and jitter | FR-RTY-02..04 |
| P5-03 | `RETRYING` state, `resume_at` persistence, delayed re-enqueue (no `sleep`) | |
| P5-04 | Idempotency: Redis `SETNX` plus DB unique constraint | FR-RTY-05 |
| P5-05 | Action-level operation keys (`Idempotency-Key`, stored outputs) | FR-RTY-06 |
| P5-06 | `ACTION_DELAY` as a non-blocking `WAITING` step | FR-ACT-05 |
| P5-07 | Redis: execution locks, rate limiting filter, definition cache | |
| P5-08 | Leases and `RecoverySweeper` for crash recovery | FR-EXE-07 |
| P5-09 | Manual retry (new execution reusing successful steps) and cancel | FR-RTY-07, FR-EXE-08 |
| P5-10 | Add Kafka to Docker Compose; `KafkaJobQueue` adapter with topics and DLQ | FR-EXE-09 |
| P5-11 | Configuration switch: `trigrid.queue=inprocess|kafka` | |
| P5-12 | Application event trigger (`USER_REGISTERED`) | FR-TRG-04 |
| P5-13 | Webhook HMAC signature verification and token rotation | FR-TRG-05, 06 |
| P5-14 | Tests: backoff timing, non-retryable cases, duplicate events, crash recovery | |

**Exit criteria:** an HTTP action against a flaky endpoint retries at about 5 s, 10 s, 20 s and then succeeds or fails correctly; a duplicate event creates no duplicate execution.

---

## 10. Phase 6: Monitoring and Integrations

**Goal:** make execution visible to users and harden integrations. (Basic integrations, credentials, and encryption were built in Phase 4 because the email action needs them.)

| ID | Task | Requirement |
|---|---|---|
| P6-01 | Test-connection endpoint for integrations | FR-INT-03 |
| P6-02 | Block deleting an integration used by an active workflow | FR-INT-04 |
| P6-03 | Dashboard statistics endpoint and real dashboard UI | FR-DASH-01..04 |
| P6-04 | Execution list page: filters, pagination, status chips | FR-MON-01 |
| P6-05 | Execution detail page: step timeline, input/output viewer, error panel | FR-MON-02..04 |
| P6-06 | Log viewer with level filter | FR-MON-05 |
| P6-07 | Polling for running executions | FR-MON-07 |
| P6-08 | Retry and cancel buttons wired to the API | |
| P6-09 | Notification action and in-app notification list (unique per execution and node) | FR-ACT-04 |
| P6-10 | WebSocket live updates (stretch) | FR-MON-08 |

**Exit criteria:** a non-technical person can create an SMTP integration, run the workflow, watch it execute, and understand a failure from the UI alone.

---

## 11. Phase 7: AI Integration

**Goal:** natural language to a validated workflow draft, with human approval.

| ID | Task | Requirement |
|---|---|---|
| P7-01 | LLM client class with timeout, retry on `5xx`, and key from environment | |
| P7-02 | System prompt with the node schema and strict JSON output instruction | |
| P7-03 | Parse AI output safely; validate with `WorkflowValidator` | FR-AI-03 |
| P7-04 | One automatic repair attempt for invalid drafts; otherwise return `AI_DRAFT_INVALID` | FR-AI-04 |
| P7-05 | `/api/ai/generate` endpoint with rate limit and prompt length cap | FR-AI-07 |
| P7-06 | Strip any invented `integrationId`; return warnings for missing config | |
| P7-07 | Frontend: prompt box, loading state, draft rendered in the editor | FR-AI-02, FR-ED-10 |
| P7-08 | Approval flow: save draft, then user activates manually | FR-AI-05 |
| P7-09 | Tests with a mocked LLM: valid, invalid, malicious, and empty responses | |

**Exit criteria:** the prompt "When a customer registers, send a welcome email and save their details" produces a valid draft the user can edit and activate. The AI never activates anything.

---

## 12. Phase 8: Testing and Deployment

**Goal:** a polished, deployed, documented, interview-ready project.

| ID | Task |
|---|---|
| P8-01 | Fill coverage gaps: engine ≥ 85%, overall ≥ 70% (JaCoCo report) |
| P8-02 | Testcontainers integration suite (PostgreSQL, Redis, Kafka) |
| P8-03 | Security test pass against the checklist in [07 §18](07_SECURITY.md#18-security-checklist) |
| P8-04 | Dockerfiles (multi-stage, non-root) for backend and frontend |
| P8-05 | Final `docker-compose.yml` that runs the entire stack |
| P8-06 | GitHub Actions: build, test, coverage, Docker image, deploy |
| P8-07 | Deploy: frontend (Vercel), backend (Render or similar), database on **Supabase** (session pooler, TLS) |
| P8-08 | Production configuration review (secrets, CORS, HTTPS, Actuator exposure) |
| P8-09 | README with architecture diagram, setup, screenshots, and GIF demo |
| P8-10 | OpenAPI/Swagger documentation generated and checked |
| P8-11 | Demo script rehearsal (Section 13, M6) and a recorded 3-minute video |
| P8-12 | Resume bullets (only for features that are implemented and tested) |
| P8-13 | Backup routine: scheduled `pg_dump` to private storage (Supabase Free has no automatic backups); test one restore |
| P8-14 | Demo readiness: confirm the Supabase project is not paused before every demo or interview |

---

## 13. Milestones

| ID | Milestone | Phase | Target | Proof |
|---|---|:---:|:---:|---|
| **M1** | Authenticated app skeleton | 0, 1 | End of week 2 | Register, login, protected dashboard |
| **M2** | Workflows designed visually | 2, 3 | End of week 5 | Build, save, and reload a workflow in the editor |
| **M3** | **MVP engine running** | 4 | End of week 7 | Webhook → email + record → `SUCCESS`; tag `v0.3-engine` |
| **M4** | Reliable engine | 5 | End of week 9 | Retries, idempotency, Redis, Kafka demonstrated |
| **M5** | Full product experience | 6, 7 | End of week 11 | Monitoring UI, integrations, AI draft |
| **M6** | **Release** | 8 | End of week 12 | Deployed app, CI green, README, demo video |

### Demo Script for M6 (Automated Customer Onboarding)

1. Log in to Trigrid.
2. Create a workflow; drag a webhook trigger onto the canvas.
3. Add a condition that validates the customer's email.
4. Add a Send Email action and a Database action; connect all nodes.
5. Save and activate.
6. Send a sample request from Postman.
7. Show the execution running and finishing, with step results and logs.
8. Make the email server fail; show automatic retries.
9. Resend the same event ID; show that no duplicate runs.
10. Generate another workflow using the AI assistant.

---

## 14. MVP Completion Criteria

The MVP is complete only when **all** boxes are checked.

**Product**
- [ ] User can register, log in, and manage a profile
- [ ] User can create, edit, delete, activate, and deactivate workflows
- [ ] Visual builder saves and loads workflows correctly
- [ ] Webhook, manual, and basic scheduled triggers all start executions
- [ ] Send Email and HTTP Request actions work against real or test services
- [ ] Condition node branches correctly (`true` / `false`, with `SKIPPED` steps)
- [ ] Execution history, step details, and logs are visible in the UI
- [ ] Basic failure handling marks failed steps and executions with clear messages

**Engineering**
- [ ] All MVP requirements in [02_REQUIREMENTS.md](02_REQUIREMENTS.md) are met
- [ ] Execution state machine rejects illegal transitions (tested)
- [ ] SSRF guard blocks private and metadata addresses (tested)
- [ ] Secrets are never plaintext or in logs
- [ ] Ownership checks verified for every resource endpoint
- [ ] Engine core ≥ 85% line coverage; overall ≥ 70%
- [ ] `docker compose up` starts everything; README is accurate
- [ ] CI is green on `main`

> After MVP completion, the Advanced phases add robustness and scale, not basic functionality.

---

## 15. Risks and Mitigations

| # | Risk | Likelihood | Impact | Mitigation |
|---|---|:---:|:---:|---|
| 1 | **Scope creep** (Kafka, AI, and WebSockets all at once) | High | High | Follow R2; ADV work starts only after M3 |
| 2 | Learning Spring Boot slows the engine phase | High | Medium | Build vertical slices; write small spikes for new concepts; keep the engine pure Java with few framework dependencies so it's easy to test |
| 3 | React Flow complexity | Medium | Medium | Start with 3 node types; follow the official examples; keep graph logic in a store with unit tests |
| 4 | Kafka and Redis setup friction | Medium | Medium | Introduce late behind interfaces; the in-process queue keeps the MVP safe |
| 5 | Free-tier hosting limits or cold starts | Medium | Low | Keep local Docker Compose as the primary demo; deploy early (week 8) to find issues |
| 6 | Time pressure from placements and coursework | High | High | Fixed weekly hours; the compressed variant in §16; ship M3 first |
| 7 | Over-reliance on AI-generated code | Medium | High | Explain-back rule and review checklist ([10](10_DEVELOPMENT_GUIDELINES.md)); write tests by hand |
| 8 | Security shortcuts (SSRF, secrets) | Medium | High | Treat the security checklist as a release gate |
| 9 | Flaky async tests | Medium | Medium | Use Awaitility; avoid `Thread.sleep`; inject a controllable clock |
| 10 | LLM output unreliable | Medium | Low | Validation plus repair; draft-only; fall back to manual build |
| 11 | Supabase Free project **pauses** after a week of inactivity or hits the 500 MB limit | Medium | Medium | Check before demos; 7-day retention; payload caps; consider a paid plan for placement season |
| 12 | Connection or pooler misconfiguration (wrong mode, prepared statements, pool too large) | Medium | Medium | Use the session pooler; small Hikari pool; Flyway on a direct or session connection; verify in P0-09 |
| 13 | TypeScript strictness slows early frontend work | Medium | Low | Generate API types; model nodes as a discriminated union once; keep `any` out from day one |

---

## 16. Compressed 8-Week Variant

Use this if time is short. It protects the MVP and a thin slice of the advanced features.

| Weeks | Work |
|:---:|---|
| 1 | Phase 0 and Phase 1 (auth and shell) |
| 2 | Phase 2 (workflow CRUD, validation; versions simplified) |
| 3–4 | Phase 3 (visual builder) |
| 5–6 | Phase 4 (execution engine, including integrations and credentials) → **M3** |
| 7 | Retry with backoff, idempotency (database constraint only), execution monitoring UI |
| 8 | Docker, CI, deploy, README, demo video |

**Deferred:** Kafka (keep the interface and document it), WebSockets, AI generator, versioning restore, app-event triggers.

> It is better to present a smaller, well-tested Trigrid than a larger one that half works. Be honest on the resume about what is implemented.

---

## 17. Weekly Working Rhythm

| Day | Focus |
|---|---|
| Mon | Plan the week's slice; write acceptance tests or a checklist |
| Tue–Thu | Build: API, then UI, then tests, in small commits |
| Fri | Integrate, fix, update docs, record a short demo clip |
| Weekend (light) | Review the week: explain each new class aloud; note questions for next week |

**Definition of done for any task**
1. Behavior works end to end (API and UI where relevant).
2. Tests added and passing.
3. Validation, ownership, and error cases handled.
4. No secrets or debug leftovers; logs are meaningful and masked.
5. Docs updated if the design changed.
6. You can explain how it works without looking at the code.

---

**Previous:** [← 07 · Security](07_SECURITY.md)  |  **Next:** [09 · Testing Strategy →](09_TESTING_STRATEGY.md)
