> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Requirements Specification

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 02 · Requirements |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |

---

## Table of Contents

1. [How to Read This Document](#1-how-to-read-this-document)
2. [User Roles and Permissions](#2-user-roles-and-permissions)
3. [Functional Requirements](#3-functional-requirements)
4. [Non-Functional Requirements](#4-non-functional-requirements)
5. [Feature Priorities: MVP vs Advanced](#5-feature-priorities-mvp-vs-advanced)
6. [Acceptance Criteria](#6-acceptance-criteria)
7. [Constraints and Assumptions](#7-constraints-and-assumptions)
8. [Resolved Design Decisions](#8-resolved-design-decisions)

---

## 1. How to Read This Document

### 1.1 Requirement IDs

Every requirement has a stable ID so it can be referenced in code, tests, and commits.

```
FR-<MODULE>-<NN>     Functional requirement      e.g. FR-WF-03
NFR-<AREA>-<NN>      Non-functional requirement  e.g. NFR-SEC-02
```

### 1.2 Priority Levels

| Tag | Meaning |
|---|---|
| **MVP** | Must exist for the first working version |
| **ADV** | Advanced version, built after the MVP works |
| **FUT** | Future enhancement, explicitly not planned now |

### 1.3 Modules

| Code | Module |
|---|---|
| AUTH | Authentication and accounts |
| DASH | Dashboard |
| WF | Workflow management |
| ED | Visual editor |
| TRG | Triggers |
| ACT | Actions |
| CND | Conditions |
| EXE | Execution engine |
| MON | Monitoring |
| RTY | Retry and reliability |
| INT | Integrations and credentials |
| AI | AI workflow generator |

---

## 2. User Roles and Permissions

| Role | Description |
|---|---|
| **Guest** | Unauthenticated visitor |
| **User** | Registered account owner; manages only their own resources |
| **Admin** | Operates the instance; can manage users but **cannot read other users' credentials** |

### 2.1 Permission Matrix

| Capability | Guest | User | Admin |
|---|:---:|:---:|:---:|
| View landing page | ✅ | ✅ | ✅ |
| Register / log in | ✅ | ✅ | ✅ |
| Send a webhook to a valid token URL | ✅ | ✅ | ✅ |
| Create, edit, delete **own** workflows | ❌ | ✅ | ✅ |
| Activate / deactivate **own** workflows | ❌ | ✅ | ✅ |
| Run **own** workflow manually | ❌ | ✅ | ✅ |
| View **own** executions and logs | ❌ | ✅ | ✅ |
| Retry / cancel **own** executions | ❌ | ✅ | ✅ |
| Manage **own** integrations and credentials | ❌ | ✅ | ✅ |
| Use AI workflow generator | ❌ | ✅ | ✅ |
| View **another user's** workflows | ❌ | ❌ | ❌ |
| List / disable user accounts | ❌ | ❌ | ✅ (ADV) |
| View platform-wide statistics | ❌ | ❌ | ✅ (ADV) |

> **Ownership rule:** every workflow, execution, integration, and credential belongs to exactly one user. Accessing another user's resource returns `404 Not Found`, not `403`, so resource existence is not leaked.

---

## 3. Functional Requirements

### 3.1 Authentication and Accounts (AUTH)

| ID | Requirement | Priority |
|---|---|---|
| FR-AUTH-01 | A visitor can register with email, password, and full name. | MVP |
| FR-AUTH-02 | Email addresses must be unique (case-insensitive). | MVP |
| FR-AUTH-03 | Passwords are stored only as BCrypt hashes. | MVP |
| FR-AUTH-04 | A registered user can log in and receive a JWT access token. | MVP |
| FR-AUTH-05 | Protected endpoints reject missing, expired, or invalid tokens with `401`. | MVP |
| FR-AUTH-06 | A user can view and update their profile (name). | MVP |
| FR-AUTH-07 | A user can change their password by providing the current password. | MVP |
| FR-AUTH-08 | A user can request a password reset link and set a new password using it. | ADV |
| FR-AUTH-09 | Accounts are temporarily locked after repeated failed logins. | ADV |
| FR-AUTH-10 | Refresh tokens issue new access tokens without re-login. | ADV |

### 3.2 Dashboard (DASH)

| ID | Requirement | Priority |
|---|---|---|
| FR-DASH-01 | Show total, active, and inactive workflow counts. | MVP |
| FR-DASH-02 | Show successful and failed execution counts for a selectable period (24h / 7d / 30d). | MVP |
| FR-DASH-03 | Show the most recent executions with status and workflow name. | MVP |
| FR-DASH-04 | Show a success-rate figure and a simple executions-over-time chart. | ADV |

### 3.3 Workflow Management (WF)

| ID | Requirement | Priority |
|---|---|---|
| FR-WF-01 | A user can create a workflow with a name, description, and definition. | MVP |
| FR-WF-02 | A user can list their workflows with pagination, search, and status filter. | MVP |
| FR-WF-03 | A user can open, edit, and save a workflow. | MVP |
| FR-WF-04 | A user can delete a workflow (soft delete; history is preserved). | MVP |
| FR-WF-05 | A user can activate and deactivate a workflow. Only active workflows react to **automatic** triggers (webhook, schedule, app event); manual runs follow FR-TRG-08. | MVP |
| FR-WF-06 | Activation is blocked until the workflow definition passes validation. | MVP |
| FR-WF-07 | Every save creates a new immutable version (stored in `workflow_versions`; no version UI needed in the MVP). | MVP |
| FR-WF-08 | A user can view version history and restore an earlier version as a new version. | ADV |
| FR-WF-09 | A running execution always uses the version it started with. | MVP |

### 3.4 Visual Workflow Editor (ED)

| ID | Requirement | Priority |
|---|---|---|
| FR-ED-01 | Provide a drag-and-drop canvas built on React Flow. | MVP |
| FR-ED-02 | Provide a node palette with triggers, conditions, and actions. | MVP |
| FR-ED-03 | Users can add, move, connect, disconnect, and delete nodes. | MVP |
| FR-ED-04 | Selecting a node opens a configuration panel specific to its type. | MVP |
| FR-ED-05 | The editor shows validation errors per node before saving or activating. | MVP |
| FR-ED-06 | Condition nodes expose two outputs: `true` and `false`. | MVP |
| FR-ED-07 | Warn the user about unsaved changes before leaving. | MVP |
| FR-ED-08 | Support undo/redo. | ADV |
| FR-ED-09 | Let users insert variables (e.g. `{{trigger.body.email}}`) from a picker. | ADV |
| FR-ED-10 | Show a generated AI workflow on the canvas for review. | ADV |

### 3.5 Triggers (TRG)

| ID | Requirement | Priority |
|---|---|---|
| FR-TRG-01 | **Webhook:** each webhook workflow gets a unique, unguessable URL; an HTTP request starts an execution. | MVP |
| FR-TRG-02 | **Manual:** a user can start a workflow with a Run button, optionally supplying a JSON payload (rules in FR-TRG-08). | MVP |
| FR-TRG-03 | **Scheduled:** a workflow can run on a cron expression or fixed interval, in a chosen time zone. | MVP |
| FR-TRG-04 | **Application event:** workflows can start on supported internal events (e.g. `USER_REGISTERED`). | ADV |
| FR-TRG-05 | Webhook tokens can be rotated; the old token stops working immediately. | ADV |
| FR-TRG-06 | Webhooks can optionally require an HMAC signature. | ADV |
| FR-TRG-07 | A workflow has exactly one trigger. | MVP |
| FR-TRG-08 | **Manual run rule:** a manual run is allowed for any non-deleted workflow (DRAFT, ACTIVE, or INACTIVE) whose definition passes full validation. It runs the latest saved version (or a version the user selects), is recorded with trigger type `MANUAL`, performs real actions, and never activates the workflow or enables its triggers. | MVP |
| FR-TRG-09 | **Automatic triggers** (webhook, schedule, app event) start executions only while the workflow is ACTIVE, always using the active version. | MVP |

### 3.6 Actions (ACT)

| ID | Requirement | Priority |
|---|---|---|
| FR-ACT-01 | **Send Email:** send an email with templated recipient, subject, and body via a configured SMTP integration. | MVP |
| FR-ACT-02 | **HTTP Request:** call an external HTTPS/HTTP endpoint with method, headers, query, and body. | MVP |
| FR-ACT-03 | **Database Action:** read, upsert, or delete JSON records in the user's own `records` store, grouped by `collection`. It can touch no other table and never sees other users' records. | MVP |
| FR-ACT-04 | **Notification:** create an in-app notification for the workflow owner. | ADV |
| FR-ACT-05 | **Delay:** pause the workflow for a configured duration without blocking a thread. | ADV |
| FR-ACT-06 | **Log:** write a custom message into the execution log. | MVP |
| FR-ACT-07 | Each action has its own validated configuration schema. | MVP |
| FR-ACT-08 | Action fields can reference earlier data using `{{ }}` expressions. | MVP |
| FR-ACT-09 | Workflows cannot run arbitrary code; only predefined actions are executable. | MVP |

### 3.7 Conditions (CND)

| ID | Requirement | Priority |
|---|---|---|
| FR-CND-01 | Support operators: equals, not equals, greater than, less than, contains, is empty. | MVP |
| FR-CND-02 | Add `is not empty` as the inverse of `is empty`. | MVP |
| FR-CND-03 | A condition routes execution down its `true` or `false` branch; the other branch is skipped. | MVP |
| FR-CND-04 | Operands can be literals or `{{ }}` references. | MVP |
| FR-CND-05 | Combine multiple rules with AND / OR. | ADV |
| FR-CND-06 | Comparisons handle type differences predictably (numbers, strings, booleans, null). | MVP |

### 3.8 Execution Engine (EXE)

| ID | Requirement | Priority |
|---|---|---|
| FR-EXE-01 | A trigger event creates an execution record with a unique ID and status `PENDING`. | MVP |
| FR-EXE-02 | The engine processes nodes in graph order, passing each node's output to later nodes. | MVP |
| FR-EXE-03 | Execution is asynchronous; triggering endpoints return immediately (`202 Accepted`). | MVP |
| FR-EXE-04 | Execution status follows a defined state machine and rejects illegal transitions. | MVP |
| FR-EXE-05 | Each node's input, output, status, and timing are stored as an execution step. | MVP |
| FR-EXE-06 | Executions have a maximum run time; exceeding it fails the execution. | MVP |
| FR-EXE-07 | Executions interrupted by an application crash are detected and recovered or failed. | ADV |
| FR-EXE-08 | A user can cancel a `PENDING`, `RUNNING`, or `RETRYING` execution. | ADV |
| FR-EXE-09 | Jobs are distributed through Kafka to worker consumers. | ADV |

### 3.9 Monitoring (MON)

| ID | Requirement | Priority |
|---|---|---|
| FR-MON-01 | List executions with filters: workflow, status, date range; paginated. | MVP |
| FR-MON-02 | Execution detail shows ID, workflow, trigger type, start, end, duration, status. | MVP |
| FR-MON-03 | Execution detail shows each step with status, duration, input, and output. | MVP |
| FR-MON-04 | Failed executions show the failed step and error message. | MVP |
| FR-MON-05 | Detailed logs are viewable per execution, filterable by level. | MVP |
| FR-MON-06 | Sensitive values are masked in logs and step data. | MVP |
| FR-MON-07 | The UI refreshes running executions by polling. | MVP |
| FR-MON-08 | The UI receives live updates via WebSockets. | ADV |

### 3.10 Retry and Reliability (RTY)

| ID | Requirement | Priority |
|---|---|---|
| FR-RTY-01 | A failed action is classified as *retryable* or *non-retryable*. | ADV |
| FR-RTY-02 | Retryable failures are retried with exponential backoff (default 5s, 10s, 20s). | ADV |
| FR-RTY-03 | A maximum retry count prevents infinite loops (default 3). | ADV |
| FR-RTY-04 | Retry policy is configurable per workflow. | ADV |
| FR-RTY-05 | Trigger events that carry an event ID (e.g. `X-Trigrid-Event-Id`) are deduplicated: the same event ID never creates a second execution. Requests without an event ID are **not** deduplicated by default. | ADV |
| FR-RTY-06 | Retries never re-run steps that already succeeded. A step that fails after its side effect happened may repeat it where the target offers no idempotency (for example SMTP); this limitation is documented, not hidden. | ADV |
| FR-RTY-07 | A user can manually retry a failed execution; completed steps are reused. | ADV |
| FR-RTY-08 | Basic failure handling: capture the error, mark the step and execution `FAILED`. | MVP |

### 3.11 Integrations and Credentials (INT)

| ID | Requirement | Priority |
|---|---|---|
| FR-INT-01 | A user can create, list, update, and delete integrations (SMTP, HTTP API). | MVP |
| FR-INT-02 | Secrets (passwords, API keys) are stored encrypted and never returned by the API. | MVP |
| FR-INT-03 | A user can test an integration before saving it into a workflow. | ADV |
| FR-INT-04 | Deleting an integration used by an active workflow is blocked or warns the user. | ADV |

### 3.12 AI Workflow Generator (AI)

| ID | Requirement | Priority |
|---|---|---|
| FR-AI-01 | A user can describe an automation in natural language. | ADV |
| FR-AI-02 | The system returns a structured workflow *draft* (trigger, nodes, edges). | ADV |
| FR-AI-03 | The draft is validated by the same backend validator used for manual workflows. | ADV |
| FR-AI-04 | Invalid drafts are rejected or repaired with a clear explanation. | ADV |
| FR-AI-05 | The draft is shown in the editor; **nothing activates without user approval**. | ADV |
| FR-AI-06 | The AI can only produce configuration; it never executes actions itself. | ADV |
| FR-AI-07 | AI requests are rate-limited per user. | ADV |

---

## 4. Non-Functional Requirements

### 4.1 Performance

| ID | Requirement | Target |
|---|---|---|
| NFR-PERF-01 | Webhook acknowledgement time (p95) | < 300 ms |
| NFR-PERF-02 | Standard API response time (p95, excluding AI) | < 500 ms |
| NFR-PERF-03 | Trigger-to-first-step latency under normal load | < 2 s |
| NFR-PERF-04 | Execution list query with 100k rows (paginated) | < 500 ms |
| NFR-PERF-05 | Editor remains responsive with workflows of up to 50 nodes | 60 fps interactions |

### 4.2 Reliability

| ID | Requirement |
|---|---|
| NFR-REL-01 | An accepted trigger event is never silently lost; it is persisted before acknowledgement. |
| NFR-REL-02 | No duplicate **executions** for the same event ID. Duplicate external side effects are prevented where the target supports idempotency (HTTP `Idempotency-Key`, upserts) and minimized, with documented limits, elsewhere (e.g. SMTP). See [06 §11.4](06_WORKFLOW_ENGINE.md#114-guarantee-levels). |
| NFR-REL-03 | The system recovers in-flight executions after a restart. |
| NFR-REL-04 | Every external call has an explicit timeout. |
| NFR-REL-05 | A failing workflow must not affect the execution of other workflows. |

### 4.3 Security

| ID | Requirement |
|---|---|
| NFR-SEC-01 | All traffic uses HTTPS in production. |
| NFR-SEC-02 | Secrets are encrypted at rest (AES-256-GCM) and masked in logs. |
| NFR-SEC-03 | Every resource access performs an ownership check. |
| NFR-SEC-04 | Outbound HTTP requests block private, loopback, and link-local destinations (SSRF protection). |
| NFR-SEC-05 | All input is validated server-side. |
| NFR-SEC-06 | Public and expensive endpoints are rate-limited. |
| NFR-SEC-07 | No user-supplied code is ever executed. |

> Full detail: [07_SECURITY.md](07_SECURITY.md)

### 4.4 Scalability

| ID | Requirement |
|---|---|
| NFR-SCL-01 | The backend is stateless; multiple instances can run behind a load balancer. |
| NFR-SCL-02 | Workers scale horizontally by adding Kafka consumers. |
| NFR-SCL-03 | Schedulers coordinate so each scheduled run fires exactly once across instances. |

### 4.5 Usability

| ID | Requirement |
|---|---|
| NFR-UX-01 | Responsive layout for desktop and tablet; read-only monitoring works on mobile. |
| NFR-UX-02 | Clear inline validation messages; no raw stack traces in the UI. |
| NFR-UX-03 | A first-time user can build and run a simple workflow in under 5 minutes. |
| NFR-UX-04 | Consistent design system (spacing, colors, typography). |

### 4.6 Maintainability

| ID | Requirement |
|---|---|
| NFR-MNT-01 | Modular monolith with enforced package boundaries. |
| NFR-MNT-02 | New action types are added by implementing one interface, with no engine changes. |
| NFR-MNT-03 | Database changes are versioned with Flyway migrations. |
| NFR-MNT-04 | Engine core line coverage ≥ 85%; overall ≥ 70%. |
| NFR-MNT-05 | Frontend code is TypeScript in `strict` mode with no implicit `any`; API types are generated from the backend OpenAPI specification. |

### 4.7 Observability

| ID | Requirement |
|---|---|
| NFR-OBS-01 | Structured logs carry `executionId`, `workflowId`, and `traceId`. |
| NFR-OBS-02 | Expose health and metrics via Spring Boot Actuator. |
| NFR-OBS-03 | Audit-relevant events (login, activation, credential changes) are logged. |

### 4.8 Portability

| ID | Requirement |
|---|---|
| NFR-PRT-01 | The whole stack runs locally with `docker compose up`. |
| NFR-PRT-02 | Configuration comes from environment variables; no secrets in the repository. |
| NFR-PRT-03 | The backend runs against hosted Supabase PostgreSQL (session pooler) and a local PostgreSQL container with configuration changes only. |

---

## 5. Feature Priorities: MVP vs Advanced

| Feature | MVP | ADV | FUT |
|---|:---:|:---:|:---:|
| Register / login / JWT | ✅ | | |
| Password reset, lockout, refresh tokens | | ✅ | |
| Workflow CRUD, activate/deactivate | ✅ | | |
| Version created on every save | ✅ | | |
| Version history UI and restore | | ✅ | |
| Visual editor (core) | ✅ | | |
| Undo/redo, variable picker | | ✅ | |
| Webhook trigger | ✅ | | |
| Manual trigger | ✅ | | |
| Scheduled trigger (basic) | ✅ | | |
| Application event trigger | | ✅ | |
| Send Email, HTTP, Database, Log actions | ✅ | | |
| Notification, Delay actions | | ✅ | |
| Condition builder (single rule) | ✅ | | |
| Condition AND/OR groups | | ✅ | |
| Core execution engine + history + logs | ✅ | | |
| Basic failure handling | ✅ | | |
| Retry, backoff, idempotency, manual retry | | ✅ | |
| Redis (locks, cache, rate limit) | | ✅ | |
| Kafka job distribution | | ✅ | |
| WebSocket live updates | | ✅ | |
| AI workflow generation | | ✅ | |
| Docker Compose + CI/CD | | ✅ | |
| Multi-tenant organizations | | | ✅ |
| Workflow templates, marketplace | | | ✅ |
| Team collaboration, analytics, billing | | | ✅ |

---

## 6. Acceptance Criteria

Format: **Given** a starting state, **When** an action happens, **Then** an observable result occurs.

### AC-01 · Registration (FR-AUTH-01..03)
- **Given** no account exists for `a@x.com`, **when** the visitor registers with a valid password, **then** an account is created and the password is stored as a BCrypt hash.
- **Given** `a@x.com` exists, **when** someone registers with `A@X.com`, **then** the API returns `409 Conflict`.

### AC-02 · Protected access (FR-AUTH-05)
- **Given** no token, **when** `GET /api/workflows` is called, **then** the response is `401`.

### AC-03 · Ownership (NFR-SEC-03)
- **Given** workflow W belongs to User A, **when** User B requests `GET /api/workflows/{W}`, **then** the response is `404`.

### AC-04 · Activation validation (FR-WF-06)
- **Given** a workflow with a disconnected action node, **when** the user activates it, **then** the API returns `422` listing the validation errors and the workflow stays inactive.

### AC-05 · Webhook execution (FR-TRG-01, FR-EXE-01..03)
- **Given** an active webhook workflow, **when** a valid request hits its URL, **then** the response is `202 Accepted` with an `executionId` in under 300 ms, and the execution reaches `SUCCESS` shortly after.

### AC-06 · Inactive workflow (FR-WF-05)
- **Given** an inactive workflow, **when** its webhook URL is called, **then** no execution is created and the response is `409 Conflict`.

### AC-07 · Condition branching (FR-CND-03)
- **Given** a condition `email is not empty`, **when** the payload has an email, **then** the `true` branch runs and the `false` branch steps are marked `SKIPPED`.

### AC-08 · Retry (FR-RTY-02, FR-RTY-03)
- **Given** an HTTP action that fails with `503`, **when** it runs, **then** it is retried after about 5s, 10s, and 20s; if all fail, the step and execution become `FAILED`.
- **Given** an action fails with `400`, **then** it is **not** retried.

### AC-09 · Idempotency (FR-RTY-05)
- **Given** two webhook requests with the same `X-Trigrid-Event-Id`, **when** both arrive, **then** only one execution exists and the second response references the first.
- **Given** two requests with identical bodies but **no** event ID, **when** both arrive, **then** two executions are created (legitimate repeated events are never merged).

### AC-10 · SSRF protection (NFR-SEC-04)
- **Given** an HTTP action targeting `http://169.254.169.254/`, **when** it runs, **then** it fails with a non-retryable `DESTINATION_BLOCKED` error and no request is sent.

### AC-11 · Secrets (FR-INT-02)
- **Given** a saved SMTP integration, **when** the user fetches it, **then** the password is absent from the response and stored encrypted in the database.

### AC-12 · AI draft (FR-AI-02..05)
- **Given** the prompt "When a customer registers, send a welcome email", **when** the user submits it, **then** a validated draft appears in the editor and the workflow remains inactive until the user approves.

### AC-13 · Manual run (FR-TRG-08, FR-TRG-09)
- **Given** a DRAFT workflow with a valid definition, **when** the user presses Run, **then** an execution is created for the latest saved version and the workflow stays DRAFT.
- **Given** a workflow whose definition is invalid, **when** the user presses Run, **then** the API returns `422 WORKFLOW_INVALID` and no execution is created.
- **Given** an INACTIVE workflow, **when** its webhook URL is called, **then** the response is `409` and no execution is created (manual runs do not change this).

---

## 7. Constraints and Assumptions

### Constraints
- Solo developer, estimated 8–12 weeks.
- Low or zero hosting cost; free-tier limits apply.
- Fixed stack: **Java 21 + Spring Boot** (backend), **React + TypeScript** (frontend), **PostgreSQL on Supabase** (database).
- Every executable operation must be predefined and permission-controlled.

### Assumptions
- Users have a modern browser (latest Chrome, Edge, Firefox, or Safari).
- An SMTP provider and an LLM API key are available for the relevant features.
- Kafka and Redis run in Docker locally; hosted equivalents are optional for the demo.
- Initial traffic is small; design choices favor correctness and clarity over extreme throughput.

---

## 8. Resolved Design Decisions

A cross-document review found seven points where the documents disagreed or left a rule open. Each is settled below and the affected documents were updated.

| ID | Issue | Decision | Applied in |
|---|---|---|---|
| D-01 | Workflow versioning was ADV in requirements but built in roadmap Phase 2 | **Split.** Creating an immutable version on every save is **MVP** (definitions live in `workflow_versions` and each execution pins a version). Version history UI and restore stay **ADV**. | 01, 02 (FR-WF-07, 09), 08 (P2-08) |
| D-02 | Database Action was MVP but no table was defined | Added a **`records`** table: an owner-scoped JSON store grouped by `collection`. Node config uses `collection` (not `table`). The action can touch nothing else. | 02, 04, 05, 06, 07, 08, 09 |
| D-03 | Email action needs integrations, but integrations were scheduled after the engine | **Integrations and credentials move into Phase 4**, before the email handler. Phase 6 keeps test-connection and in-use protection. | 08 |
| D-04 | Manual run policy ("active-or-draft") was undefined | **Any non-deleted status**, full validation required, runs the latest saved version, never activates the workflow. Automatic triggers require ACTIVE and use the active version. | 02 (FR-TRG-08, 09), 03, 05, 06, 09 |
| D-05 | Body-hash dedupe could merge two legitimate identical webhooks | **Deduplicate only when the sender provides an event ID.** No body-hash fallback by default; an opt-in time window is available (ADV). | 02, 04, 05, 06, 09 |
| D-06 | Exactly-once wording over-promised for SMTP | Documented **guarantee levels**: exactly-once execution creation per event ID; at-least-once step execution; effects exactly-once only where the target supports idempotency. Claims reworded. | 01, 02, 03, 06 (§11.4) |
| D-07 | Password reset listed as MVP in overview but ADV in requirements | **ADV.** The MVP has register, login, profile, and change password. The `password_reset_tokens` table is still created early to avoid a later migration. | 01, 08 |
| D-08 | Stack decision: database hosting | **PostgreSQL on Supabase, used as managed PostgreSQL only.** Authorization stays in Spring Boot; no Supabase Auth, Storage, Realtime, Data API, or client SDK. Tables live in a dedicated `trigrid` schema. Runtime uses the session pooler; Flyway uses a direct or session connection. | 01, 03, 04, 07, 08, 09, 10 |
| D-09 | Stack decision: frontend language | **React with TypeScript in strict mode.** API types are generated from OpenAPI; workflow nodes are a discriminated union; untrusted data is validated with zod. | 01, 03, 05, 06, 07, 08, 09, 10 |

---

**Previous:** [← 01 · Project Overview](01_PROJECT_OVERVIEW.md)  |  **Next:** [03 · System Architecture →](03_SYSTEM_ARCHITECTURE.md)
