> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — System Architecture

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 03 · System Architecture |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |

---

## Table of Contents

1. [Architectural Principles](#1-architectural-principles)
2. [System Context](#2-system-context)
3. [Architecture Style: Modular Monolith](#3-architecture-style-modular-monolith)
4. [Frontend Architecture](#4-frontend-architecture)
5. [Backend Architecture](#5-backend-architecture)
6. [Workflow Execution Lifecycle](#6-workflow-execution-lifecycle)
7. [Trigger Processing](#7-trigger-processing)
8. [Action Processing](#8-action-processing)
9. [Asynchronous Processing and Messaging](#9-asynchronous-processing-and-messaging)
10. [Redis Usage](#10-redis-usage)
11. [External Service Integrations](#11-external-service-integrations)
12. [Deployment Architecture](#12-deployment-architecture)
13. [Cross-Cutting Concerns](#13-cross-cutting-concerns)
14. [Key Design Decisions](#14-key-design-decisions)
15. [Scalability Path](#15-scalability-path)

---

## 1. Architectural Principles

| # | Principle | What it means for Trigrid |
|---|---|---|
| P1 | **The engine is the product** | The editor is an interface; correctness of execution comes first. |
| P2 | **Persist before acknowledging** | A trigger is stored in PostgreSQL before the caller gets `202`. |
| P3 | **At-least-once delivery, idempotent effects** | Messages may repeat. Executions are created once per event ID; external side effects are exactly-once only where the target supports idempotency, and minimized (with documented limits) elsewhere. |
| P4 | **Predefined operations only** | No user code runs. Every action is a vetted, typed handler. |
| P5 | **Start simple, keep seams** | Modular monolith now; ports and adapters make Kafka or extraction easy later. |
| P6 | **Fail visibly** | Every failure is captured, classified, and shown to the user. |
| P7 | **Stateless application tier** | State lives in PostgreSQL and Redis, so instances are interchangeable. |

---

## 2. System Context

```mermaid
flowchart TB
    User([User<br/>Browser])
    Ext([External systems<br/>send webhooks])
    Admin([Admin])

    subgraph Trigrid
        FE[React Frontend]
        BE[Spring Boot Backend]
        PG[(PostgreSQL)]
        RD[(Redis)]
        KF[[Kafka]]
    end

    SMTP[SMTP Provider]
    API[External HTTP APIs]
    LLM[LLM API]

    User --> FE --> BE
    Admin --> FE
    Ext -->|POST /api/webhooks/token| BE
    BE --> PG
    BE --> RD
    BE <--> KF
    BE --> SMTP
    BE --> API
    BE --> LLM
```

---

## 3. Architecture Style: Modular Monolith

Trigrid is one deployable Spring Boot application divided into **strictly separated modules**. Modules talk to each other through public service interfaces and domain events, never through each other's repositories.

**Why not microservices?**

- A solo project does not benefit from distributed-system overhead.
- Debugging, transactions, and local development are far simpler in one process.
- Clean module boundaries keep extraction possible later (see [Section 15](#15-scalability-path)).

```mermaid
flowchart TB
    FE[React SPA]
    FE -->|REST / JSON over HTTPS| API

    subgraph BE[Spring Boot Application]
        direction TB
        API[API layer<br/>Controllers, DTOs, validation]
        SEC[Security<br/>JWT filter, rate limiting]
        subgraph MODS[Domain modules]
            AUTH[auth]
            USR[user]
            WFM[workflow]
            TRG[trigger]
            EXE[execution]
            ENG[engine]
            ACT[action]
            INT[integration]
            AIM[ai]
            NOT[notification]
            MON[monitoring]
        end
        API --> SEC --> MODS
    end

    MODS --> PG[(PostgreSQL)]
    MODS --> RD[(Redis)]
    MODS <--> KF[[Kafka]]
```

---

## 4. Frontend Architecture

### 4.1 Technology

React · **TypeScript (strict)** · Tailwind CSS · React Flow (`@xyflow/react`) · Axios · Zustand · React Router

**TypeScript policy:** `strict` mode, no `any`, workflow nodes modeled as a discriminated union on `type`, and API request/response types **generated from the backend OpenAPI spec** (for example with `openapi-typescript`) so the two sides cannot drift. Types disappear at build time, so untrusted data (API responses, loaded definitions, AI drafts) is also validated at runtime with a schema library such as zod.

### 4.2 Structure

```
frontend/src
├── app/              # Router, providers, layout shell
├── features/
│   ├── auth/         # Login, register, token handling
│   ├── dashboard/
│   ├── workflows/    # List, create, settings
│   ├── editor/       # React Flow canvas, palette, config panels
│   ├── executions/   # History, detail, logs
│   ├── integrations/
│   └── ai/           # Prompt box and draft review
├── components/       # Shared UI primitives
├── lib/              # Axios instance, utils, constants
├── stores/           # Zustand stores
└── types/            # Shared TypeScript types (api/ is generated from OpenAPI)
```

### 4.3 State Management

| Concern | Tool |
|---|---|
| Editor graph (nodes, edges, selection, dirty flag) | Zustand `editorStore` |
| Auth session (user, in-memory access token) | Zustand `authStore` |
| Server data (lists, details) | Axios calls through feature hooks, with polling for running executions |
| Form state | Local component state or a form library |

### 4.4 Editor Data Flow

```mermaid
flowchart LR
    P[Node palette] -->|drag| C[React Flow canvas]
    C <--> S[(editorStore)]
    S --> CP[Config panel]
    S -->|serialize| J[Workflow JSON]
    J -->|PUT /api/workflows/id| B[Backend validator]
    B -->|validation errors| S
```

The editor serializes its graph to the **workflow definition JSON** described in [06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md). The backend is the single source of truth for validation; the frontend validates only for fast feedback.

### 4.5 Monitoring Updates

- **MVP:** poll `GET /api/executions/{id}` every 2 seconds while the status is non-terminal.
- **Advanced:** subscribe to a WebSocket (STOMP) topic per execution.

---

## 5. Backend Architecture

### 5.1 Layers

```
Controller  →  Service  →  Repository  →  Database
 (HTTP)       (business     (Spring Data
               rules,         JPA)
               transactions)
```

| Layer | Responsibility | Must not |
|---|---|---|
| **Controller** | Map HTTP to service calls, validate DTOs, shape responses | Contain business logic or touch repositories |
| **Service** | Business rules, transactions, orchestration | Return JPA entities to controllers |
| **Repository** | Data access | Contain business rules |
| **Domain/Entity** | State and invariants | Depend on web or framework-specific DTOs |

### 5.2 Module Responsibilities

| Module | Responsibility |
|---|---|
| `auth` | Registration, login, JWT issue/verify, password reset, lockout |
| `user` | Profile and account settings |
| `workflow` | Workflow CRUD, versions, activation, **definition validation** |
| `trigger` | Webhook intake, schedule registration and firing, manual run, app events |
| `execution` | Execution and step persistence, state machine, queries |
| `engine` | Graph traversal, expression resolution, condition evaluation, retry policy |
| `action` | `ActionHandler` implementations (email, HTTP, database, log, delay, notification) |
| `integration` | Integrations, encrypted credentials, connection tests |
| `ai` | LLM client, prompt building, draft parsing and validation |
| `notification` | In-app notifications |
| `monitoring` | Dashboard statistics, log queries |
| `common` | Error model, response envelope, utilities, shared security helpers |
| `config` | Spring configuration, properties, beans |

### 5.3 Dependency Rules

```mermaid
flowchart LR
    trigger --> execution
    trigger --> workflow
    engine --> execution
    engine --> action
    action --> integration
    ai --> workflow
    monitoring --> execution
    workflow --> common
    execution --> common
    engine --> common
```

- Arrows mean "may depend on."
- `workflow` must never depend on `engine`; validation uses a small shared `NodeSpec` registry in `common`.
- Cycles between modules are forbidden. Consider enforcing this with **ArchUnit** tests.

---

## 6. Workflow Execution Lifecycle

### 6.1 End-to-End Sequence (Webhook Trigger)

```mermaid
sequenceDiagram
    autonumber
    participant X as External System
    participant WH as Webhook Controller
    participant TS as Trigger Service
    participant DB as PostgreSQL
    participant RD as Redis
    participant Q as Job Queue (Kafka)
    participant W as Execution Worker
    participant EN as Engine
    participant AH as Action Handler
    participant Ext as SMTP / HTTP API

    X->>WH: POST /api/webhooks/{token}
    WH->>TS: handle(token, headers, body)
    TS->>DB: find active trigger by token hash
    TS->>RD: SETNX idempotency key
    TS->>DB: INSERT execution (PENDING)
    TS->>Q: publish ExecutionRequested(executionId)
    TS-->>X: 202 Accepted {executionId}

    Q->>W: deliver message
    W->>RD: acquire lock execution:{id}
    W->>DB: status PENDING to RUNNING
    W->>EN: run(execution)
    loop each ready node
        EN->>AH: execute(node, context)
        AH->>Ext: perform side effect
        Ext-->>AH: result or error
        AH-->>EN: output or exception
        EN->>DB: save step result and logs
    end
    EN->>DB: status to SUCCESS or FAILED
    W->>RD: release lock
```

### 6.2 State Machine Summary

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> RUNNING
    PENDING --> CANCELLED
    RUNNING --> SUCCESS
    RUNNING --> RETRYING
    RUNNING --> FAILED
    RUNNING --> CANCELLED
    RETRYING --> RUNNING
    RETRYING --> FAILED
    RETRYING --> CANCELLED
    SUCCESS --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

Full transition rules are in [06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md).

---

## 7. Trigger Processing

| Trigger | Entry point | Mechanism | Key safeguards |
|---|---|---|---|
| **Webhook** | `POST /api/webhooks/{token}` | Lookup by token hash, create execution | Payload size cap, optional HMAC, rate limit, idempotency key |
| **Manual** | `POST /api/workflows/{id}/run` | Authenticated request, create execution | Ownership check, full validation; allowed in any non-deleted status ([06 §6.3](06_WORKFLOW_ENGINE.md#63-trigger-eligibility-rules)) |
| **Scheduled** | Scheduler tick | Poll `workflow_triggers.next_fire_at`, claim rows with `FOR UPDATE SKIP LOCKED`, create execution, compute next fire time | Safe across multiple instances, no double fire |
| **App event** | In-process domain event (e.g. `UserRegisteredEvent`) | `@EventListener` finds subscribed active workflows, creates executions | Event ID used as idempotency key |

```mermaid
flowchart LR
    W[Webhook] --> TS
    M[Manual run] --> TS
    S[Scheduler tick] --> TS
    E[App event] --> TS
    TS[TriggerService<br/>validate, dedupe,<br/>create execution] --> DB[(executions<br/>PENDING)]
    TS --> Q[[Job queue]]
```

All four trigger types converge on **one** method that creates the execution, which keeps validation, idempotency, and auditing consistent.

**Eligibility:** webhook, schedule, and app-event triggers fire only for **ACTIVE** workflows and run the active version. Manual runs are allowed in any non-deleted status and run the latest saved version.

---

## 8. Action Processing

Actions use the **Strategy pattern** with a registry keyed by node type.

```java
public interface ActionHandler {
    String type();                                   // e.g. "ACTION_SEND_EMAIL"
    void validate(JsonNode config);                  // structural validation
    ActionResult execute(ActionContext ctx);         // perform the operation
}
```

```mermaid
flowchart LR
    EN[Engine] --> REG[ActionHandlerRegistry]
    REG --> E1[SendEmailHandler]
    REG --> E2[HttpRequestHandler]
    REG --> E3[DatabaseActionHandler]
    REG --> E4[NotificationHandler]
    REG --> E5[DelayHandler]
    REG --> E6[LogHandler]
```

**Adding a new action** requires one new `@Component` implementing `ActionHandler`, a config schema, and a frontend config panel. The engine itself does not change (NFR-MNT-02).

Handlers throw one of two exception types so the engine can decide on retries:

- `RetryableActionException` (timeouts, 5xx, rate limits)
- `NonRetryableActionException` (bad config, 4xx, blocked destination)

---

## 9. Asynchronous Processing and Messaging

### 9.1 Port and Adapter

The engine depends on an interface, not on Kafka directly.

```java
public interface ExecutionJobQueue {
    void enqueue(ExecutionJob job);
    void enqueueDelayed(ExecutionJob job, Instant notBefore);
}
```

| Adapter | When | Notes |
|---|---|---|
| `InProcessJobQueue` | MVP | Spring `@Async` / `ThreadPoolTaskExecutor`; durable recovery via sweeper |
| `KafkaJobQueue` | Advanced | Producer plus `@KafkaListener` consumers |

This lets you ship a working MVP quickly and introduce Kafka later with **no engine changes**.

### 9.2 Kafka Topics (Advanced)

| Topic | Key | Purpose |
|---|---|---|
| `trigrid.executions.requested` | `executionId` | New executions to run |
| `trigrid.executions.retry` | `executionId` | Retry attempts that become ready at a given time |
| `trigrid.executions.dlq` | `executionId` | Messages that failed repeatedly or could not be parsed |

Keying by `executionId` keeps all messages for one execution on one partition, preserving order.

### 9.3 Delivery Guarantees

- Producers publish **after** the database commit (use the transactional outbox pattern if you want to remove the small commit-then-publish gap).
- Consumers are **idempotent**: before running, they check the execution's status and take a lock.
- A **recovery sweeper** runs periodically and re-enqueues executions that are `PENDING`, `RETRYING`, or `RUNNING` with an expired lease.

---

## 10. Redis Usage

| Use case | Key pattern | TTL | Notes |
|---|---|---|---|
| Idempotency fast-path | `idem:{workflowId}:{eventId}` | 24 h | `SET NX`; database unique constraint is the final guard |
| Execution lock | `lock:execution:{id}` | lease (e.g. 60 s, renewed) | Prevents two workers from running one execution |
| Rate limiting | `rl:{scope}:{id}:{window}` | window length | Auth, webhook, API, and AI limits |
| Workflow definition cache | `wf:def:{versionId}` | 10 min | Versions are immutable, so safe to cache |
| Webhook token lookup cache | `wh:{tokenHash}` | 5 min | Evict on rotate or deactivate |

> **Rule:** Redis is an accelerator and coordinator, not the source of truth. If Redis is unavailable, the system must degrade (slower, stricter database checks) rather than lose data.

---

## 11. External Service Integrations

| Service | Used by | Protocol | Safeguards |
|---|---|---|---|
| **SMTP provider** | Send Email action | SMTP over TLS | Per-user credentials, header-injection stripping, send limits |
| **External HTTP APIs** | HTTP Request action | HTTP/HTTPS | SSRF guard, timeouts, size cap, no redirects to blocked hosts |
| **LLM API** | AI generator | HTTPS | Server-side key only, rate limit, output validated as untrusted data |

All outbound calls go through dedicated client classes with:
- Connect and read timeouts
- Response size limits
- Structured logging with secrets masked
- A uniform error mapping to retryable vs non-retryable

---

## 12. Deployment Architecture

### 12.1 Local Development (Docker Compose)

```mermaid
flowchart LR
    subgraph Compose[docker compose]
        PG[(postgres<br/>local dev and tests)]
        RD[(redis:7)]
        KF[[kafka]]
        MH[MailHog<br/>test SMTP]
    end
    BE[Spring Boot<br/>run from IDE or container] --> PG
    BE --> RD
    BE --> KF
    BE --> MH
    FE[Vite dev server] --> BE
```

MailHog (or a similar fake SMTP server) lets you test email actions without sending real mail.

### 12.2 Low-Cost Production

```mermaid
flowchart LR
    U([Users]) --> V[Vercel<br/>React build]
    V -->|HTTPS| R[Render<br/>Spring Boot container]
    R -->|session pooler, TLS| N[(Supabase PostgreSQL)]
    R --> RD[(Redis, optional)]
    R --> KF[[Kafka, optional]]
    R --> SMTP[SMTP provider]
```

> Check free-tier limits before deploying. Cold starts are expected on free plans. The deployed demo can run the in-process queue; the full Kafka setup is always demonstrable locally through Docker Compose. Supabase Free pauses a project after a week of inactivity, so open the demo shortly before presenting it. Connection details are in [04 §10](04_DATABASE_DESIGN.md#10-hosting-on-supabase).

### 12.3 CI/CD (GitHub Actions)

```
push / PR  →  build  →  unit tests  →  integration tests (Testcontainers)
          →  coverage report  →  build Docker image  →  (main) deploy
```

---

## 13. Cross-Cutting Concerns

| Concern | Approach |
|---|---|
| **Error handling** | A global `@RestControllerAdvice` maps exceptions to the standard error envelope ([05_API_DOCUMENTATION.md](05_API_DOCUMENTATION.md)). |
| **Logging** | JSON logs with MDC fields `traceId`, `userId`, `workflowId`, `executionId`. Secrets are masked. |
| **Configuration** | `application.yml` plus environment variables; profiles `local`, `test`, `prod`. |
| **Validation** | Bean Validation on DTOs; a dedicated `WorkflowValidator` for definitions. |
| **Transactions** | Service-layer `@Transactional`; one transaction per state change; never hold a transaction open across an external call. |
| **Time** | Store `timestamptz` in UTC; convert at the edges. |
| **Observability** | Actuator health, metrics (execution counts, durations, retries) via Micrometer. |
| **API documentation** | OpenAPI via springdoc, aligned with the contract in doc 05. |

> **Important:** Never keep a database transaction open while calling SMTP or an external API. Update the step to `RUNNING` and commit, make the call, then open a new transaction to record the result.

---

## 14. Key Design Decisions

| # | Decision | Alternatives considered | Rationale |
|---|---|---|---|
| ADR-01 | Modular monolith | Microservices | Lower complexity; boundaries preserved for later extraction |
| ADR-02 | Workflow definition stored as **JSONB** in versioned rows | Normalized node/edge tables | Definition is edited and executed as a unit; versions are immutable snapshots |
| ADR-03 | Job queue **port** with in-process then Kafka adapters | Kafka from day one | Faster MVP, same engine code later |
| ADR-04 | DB unique constraint is the final idempotency guard; Redis is the fast path | Redis only | Correctness must not depend on a cache |
| ADR-05 | Scheduler claims rows with `FOR UPDATE SKIP LOCKED` | Quartz, Redis lock only | Simple, durable, safe across instances |
| ADR-06 | Safe `{{path}}` expression resolver | SpEL, JavaScript, Groovy | No code execution (NFR-SEC-07) |
| ADR-07 | Tree-shaped graphs in MVP | Arbitrary DAG with joins | Simpler semantics; joins are a later enhancement |
| ADR-08 | JWT access token in memory, refresh token in HttpOnly cookie | Token in `localStorage` | Reduces XSS token theft risk |
| ADR-09 | Flyway for schema migrations | Hibernate `ddl-auto` | Reproducible, reviewable database changes |
| ADR-10 | AI produces drafts; backend validates; human approves | Auto-activate AI output | Safety and trust |
| ADR-11 | Supabase used **only as managed PostgreSQL**; tables in a dedicated `trigrid` schema; ownership enforced in Spring Boot | Supabase Auth + Row Level Security + client SDK | One authorization model, keeps the engine and security logic in Java, avoids exposing the database to the browser |
| ADR-12 | Runtime connects through the Supabase **session pooler**; Flyway uses a direct or session connection | Transaction pooler | Session mode is IPv4-compatible and supports prepared statements and advisory locks; the transaction pooler does not |
| ADR-13 | TypeScript `strict` with API types generated from OpenAPI | Hand-written types, plain JavaScript | Catches contract drift at compile time and makes the node-type union exhaustive |

---

## 15. Scalability Path

| Stage | Change | Trigger to do it |
|---|---|---|
| 1 | Single instance, in-process queue | MVP |
| 2 | Kafka adapter, multiple app instances | Advanced version; need for horizontal scale |
| 3 | Split **workers** into a separate deployable (same codebase, different profile) | Execution load affects API latency |
| 4 | Read replica for monitoring queries; table partitioning for `execution_logs` | Large log volume |
| 5 | Extract `engine` + `action` as an execution service | Independent scaling or team boundaries |

Because modules already communicate through interfaces and events, each stage is an incremental move, not a rewrite.

---

**Previous:** [← 02 · Requirements](02_REQUIREMENTS.md)  |  **Next:** [04 · Database Design →](04_DATABASE_DESIGN.md)
