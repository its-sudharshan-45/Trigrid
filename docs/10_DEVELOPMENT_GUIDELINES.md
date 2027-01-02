> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Development Guidelines

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 10 · Development Guidelines |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |

---

## Table of Contents

1. [Purpose](#1-purpose)
2. [Repository and Folder Structure](#2-repository-and-folder-structure)
3. [Naming Conventions](#3-naming-conventions)
4. [Coding Standards: Backend (Java)](#4-coding-standards-backend-java)
5. [Coding Standards: Frontend (React)](#5-coding-standards-frontend-react)
6. [Exception Handling Conventions](#6-exception-handling-conventions)
7. [Logging Conventions](#7-logging-conventions)
8. [Git Branching and Commit Strategy](#8-git-branching-and-commit-strategy)
9. [Pull Request Process](#9-pull-request-process)
10. [Environment Variable Management](#10-environment-variable-management)
11. [Database Change Rules](#11-database-change-rules)
12. [AI-Assisted Development Rules](#12-ai-assisted-development-rules)
13. [Documentation Rules](#13-documentation-rules)
14. [Definition of Done and Review Checklist](#14-definition-of-done-and-review-checklist)

---

## 1. Purpose

These rules keep Trigrid consistent, secure, and understandable, especially for a solo developer who must be able to **explain every part of the system** in interviews. When a rule here conflicts with convenience, follow the rule or change the rule in a pull request.

---

## 2. Repository and Folder Structure

### 2.1 Monorepo Layout

```
trigrid/
├── backend/                     # Spring Boot application (Maven)
├── frontend/                    # React + TypeScript application (Vite)
├── docs/                        # The ten project documents (01 to 10)
├── docker/                      # Dockerfiles and supporting configs
├── .github/
│   ├── workflows/               # CI/CD (ci.yml, deploy.yml)
│   ├── pull_request_template.md
│   └── dependabot.yml
├── docker-compose.yml           # Local stack: Postgres, Redis, Kafka, MailHog
├── .env.example                 # Fake values only
├── .gitignore
├── CONTRIBUTING.md              # Short pointer to this document
└── README.md
```

### 2.2 Backend Structure (package by feature)

```
backend/src/main/java/com/trigrid
├── TrigridApplication.java
├── auth/                  # controller, service, dto, jwt
├── user/
├── workflow/              # controller, service, repository, entity, dto, validator
├── trigger/               # webhook controller, trigger service, schedule ticker
├── execution/             # entities, repositories, execution service, state machine
├── engine/                # engine, retry, expression, condition, graph, recovery
├── action/                # ActionHandler, registry, handlers/, exceptions
├── integration/           # integrations, credentials, encryption
├── ai/                    # LLM client, prompt builder, draft parser
├── notification/
├── monitoring/            # dashboard stats, log queries
├── security/              # filters, rate limiting, SSRF guard, masking
├── common/                # api envelope, exceptions, util, constants
└── config/                # Spring configuration and properties classes

backend/src/main/resources
├── application.yml
├── application-local.yml
├── application-prod.yml
└── db/migration/          # Flyway: V1__..., V2__...

backend/src/test/java/com/trigrid   # mirrors main packages
backend/src/test/resources/workflows # JSON fixtures
```

**Inside a feature package**

```
workflow/
├── WorkflowController.java
├── WorkflowService.java
├── WorkflowRepository.java
├── Workflow.java                 # entity
├── WorkflowVersion.java
├── WorkflowStatus.java           # enum
├── WorkflowValidator.java
└── dto/
    ├── CreateWorkflowRequest.java
    ├── UpdateWorkflowRequest.java
    ├── WorkflowResponse.java
    └── WorkflowSummaryResponse.java
```

**Module rules**
- A module exposes **services** to other modules, never its repositories or entities.
- No circular dependencies between modules (enforced with ArchUnit).
- Controllers depend on services only; they never touch repositories.
- DTOs are used at the API boundary; entities never leave the service layer.

### 2.3 Frontend Structure (feature-based)

```
frontend/src
├── app/                   # router, providers, layout
├── features/
│   ├── auth/              # pages, components, hooks, api.ts
│   ├── dashboard/
│   ├── workflows/
│   ├── editor/            # canvas, nodes/, panels/, store, serializer
│   ├── executions/
│   ├── integrations/
│   └── ai/
├── components/            # shared UI primitives (Button, Modal, Table, Badge)
├── lib/                   # axios instance, formatters, constants
├── stores/                # shared Zustand stores (.ts)
├── types/                 # shared types; api/ is generated from OpenAPI
└── styles/
```

---

## 3. Naming Conventions

### 3.1 Backend (Java)

| Item | Convention | Example |
|---|---|---|
| Package | lowercase, singular feature names | `com.trigrid.workflow` |
| Class / record / enum | `PascalCase` | `ExecutionEngine`, `RetryPolicy` |
| Interface | No `I` prefix | `ActionHandler` |
| Implementation | Descriptive, not `Impl` when avoidable | `HttpRequestHandler`, `KafkaJobQueue` |
| Method | `camelCase`, verb first | `createExecution`, `isRetryable` |
| Constant | `UPPER_SNAKE_CASE` | `MAX_PAYLOAD_BYTES` |
| Boolean | Reads as a question | `enabled`, `isTerminal()`, `hasSecret` |
| Test class | `<Class>Test` (unit), `<Class>IT` (integration) | `ConditionEvaluatorTest` |
| Test method | `method_outcome_whenCondition` | `evaluate_returnsFalse_whenValuesDiffer` |

**Suffix conventions**

| Suffix | Meaning |
|---|---|
| `Controller` | REST layer |
| `Service` | Business logic |
| `Repository` | Spring Data interface |
| `Request` / `Response` | API DTOs (`CreateWorkflowRequest`, `ExecutionResponse`) |
| `Handler` | Action handler implementation |
| `Exception` | Custom exception |
| `Properties` | Typed configuration (`TrigridProperties`) |
| `Config` | Spring `@Configuration` class |

Entities have **no suffix** (`Workflow`, not `WorkflowEntity`).

### 3.2 REST API

| Item | Convention | Example |
|---|---|---|
| Paths | lowercase, plural nouns, kebab-case | `/api/workflows`, `/api/webhook-token` |
| Actions | Sub-resource verb only when not CRUD | `/api/workflows/{id}/activate` |
| JSON fields | `camelCase` | `workflowVersion` |
| Enum values | `UPPER_SNAKE_CASE` | `RETRYING` |
| Query params | `camelCase` | `workflowId`, `page`, `size` |

### 3.3 Database

| Item | Convention | Example |
|---|---|---|
| Tables | `snake_case`, plural | `workflow_versions` |
| Columns | `snake_case` | `created_at` |
| Primary key | `id` | |
| Foreign key | `<entity>_id` | `workflow_id` |
| Indexes | `idx_<table>_<columns>` | `idx_executions_workflow_created` |
| Unique constraints | `uq_<table>_<columns>` | `uq_executions_workflow_idem` |
| Check constraints | `ck_<table>_<rule>` | `ck_executions_status` |
| Migrations | `V<n>__<snake_description>.sql` | `V3__executions.sql` |

### 3.4 Frontend

| Item | Convention | Example |
|---|---|---|
| Component files | `PascalCase.tsx` | `WorkflowCard.tsx` |
| Hooks | `useXxx` | `useExecutionPolling` |
| Stores | `xxxStore.ts` | `editorStore.ts` |
| Utility files | `camelCase.ts` | `formatDuration.ts` |
| CSS | Tailwind utilities; extract components instead of long class lists repeated |  |
| Constants | `UPPER_SNAKE_CASE` | `NODE_TYPES` |
| Test files | `Xxx.test.tsx` (components) or `xxx.test.ts` (logic), next to the source | |
| Types and interfaces | `PascalCase`, no `I` prefix | `WorkflowDefinition`, `ExecutionStatus` |
| Enum-like values | String-literal union types instead of TypeScript `enum` | `type ExecutionStatus = 'PENDING' \| 'RUNNING' \| ...` |
| Generated code | `src/types/api/` is generated; never edit by hand | |

### 3.5 Other

| Item | Convention | Example |
|---|---|---|
| Environment variables | `TRIGRID_` prefix, `UPPER_SNAKE_CASE` | `TRIGRID_JWT_SECRET` |
| Kafka topics | `trigrid.<domain>.<event>` | `trigrid.executions.requested` |
| Redis keys | `<purpose>:<scope>:<id>` | `lock:execution:{id}` |
| Docker images | `trigrid-backend`, `trigrid-frontend` | |
| Workflow node IDs | `<kind>_<n>` | `trigger_1`, `email_2` |

---

## 4. Coding Standards: Backend (Java)

### 4.1 General

| Rule | Detail |
|---|---|
| Version | Java 21; use records for DTOs and value objects, `sealed` types and `switch` expressions where they clarify |
| Style | Google Java Format or an equivalent formatter, enforced in CI (Spotless) |
| Imports | No wildcard imports |
| Method size | Prefer under ~30 lines; extract when a method does more than one thing |
| Class size | Prefer under ~300 lines; a larger class usually has two responsibilities |
| Immutability | `final` fields, immutable DTOs; avoid setters on domain objects where state changes have rules (use methods like `markRunning()`) |
| `null` | Do not return `null` collections; use `Optional` for "may be absent" return values; never pass `Optional` as a parameter |
| Magic values | Extract constants or configuration properties |
| Comments | Explain **why**, not what. Public interfaces get Javadoc |
| Dead code | Delete it; Git remembers |
| TODOs | Must reference an issue: `// TODO(#42): ...` |

### 4.2 Spring Rules

| Rule | Detail |
|---|---|
| Injection | **Constructor injection** only; no field `@Autowired` |
| Transactions | `@Transactional` on **service** methods; read methods use `readOnly = true`; **never** keep a transaction open across SMTP/HTTP/LLM calls |
| Controllers | Thin: validate, call one service method, map to a response |
| Entities | Never exposed in API responses; map to DTOs |
| Validation | `@Valid` on request bodies; custom validators for complex rules |
| Config | Typed `@ConfigurationProperties` classes instead of scattered `@Value` |
| Profiles | `local`, `test`, `prod`; production-safe defaults |
| JPA | `FetchType.LAZY` by default; avoid N+1 (use `@EntityGraph` or join fetch); `ddl-auto=validate`; `@Enumerated(EnumType.STRING)`; `@Version` on `executions` |
| Queries | Parameterized only; ownership included in every user-scoped query |
| Time | Inject `Clock`; use `Instant` (UTC); never call `Instant.now()` directly in engine logic |
| Randomness | Inject a `Random`/`SecureRandom` bean |
| Async | Named thread pools; bounded queues; handle rejection |

### 4.3 Engine-Specific Rules

1. **Never `Thread.sleep`** for retries or delays. Persist `resume_at`.
2. All execution status changes go through **one** method that calls the state machine.
3. Actions throw `RetryableActionException` or `NonRetryableActionException`, never raw exceptions.
4. User-controlled strings (URLs, headers, templates) are treated as hostile.
5. No reflection or scripting driven by workflow data.
6. Secrets are decrypted only inside the handler call and never logged.

### 4.4 Example: Controller and Service Shape

```java
@RestController
@RequestMapping("/api/workflows")
@RequiredArgsConstructor
public class WorkflowController {

    private final WorkflowService workflowService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkflowResponse> create(
            @Valid @RequestBody CreateWorkflowRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(workflowService.create(user.id(), request));
    }
}
```

---

## 5. Coding Standards: Frontend (React)

| Rule | Detail |
|---|---|
| Components | Functional components and hooks only |
| Size | A component does one thing; extract when a file passes ~200 lines |
| State | Local state first; Zustand for editor and auth only; do not duplicate server data in stores |
| Data fetching | Through feature-level `api.ts` and hooks, typed with the generated API types; no `axios` calls inside JSX |
| Side effects | Clean up intervals and subscriptions (polling) on unmount |
| Forms | Controlled inputs; show backend `details[]` next to the right fields |
| Styling | Tailwind utilities; shared primitives in `components/`; consistent spacing and color tokens |
| Accessibility | Semantic HTML, labels for inputs, keyboard-reachable controls, sufficient contrast |
| Security | No `dangerouslySetInnerHTML`; no tokens in `localStorage`; no secrets in the bundle ([07_SECURITY.md](07_SECURITY.md#15-frontend-security)) |
| Errors | Error boundary at app level; friendly messages; show `traceId` for support |
| Tooling | ESLint (`typescript-eslint`) and Prettier enforced in CI; `tsc --noEmit` must pass |
| TypeScript | `"strict": true` plus `noUncheckedIndexedAccess`; no `any` (use `unknown` and narrow); no non-null `!` without a comment; no `as` casts on API data (validate with zod instead) |
| API types | Generated from the backend OpenAPI spec into `src/types/api`; never hand-write request or response types the spec already defines |
| Node types | Model workflow nodes as a discriminated union on `type` ([06 §2.5](06_WORKFLOW_ENGINE.md#25-typescript-types-frontend)) and end `switch` statements with an exhaustive `never` check |
| Performance | Memoize React Flow node components (`React.memo`); keep `nodeTypes` stable (defined outside render) |

---

## 6. Exception Handling Conventions

### 6.1 Exception Hierarchy

```
RuntimeException
└── TrigridException                      (carries an ErrorCode and HTTP status)
    ├── ResourceNotFoundException          → 404
    ├── ConflictException                  → 409
    ├── ValidationException                → 400 / 422
    ├── AuthenticationFailedException      → 401
    ├── AccessDeniedException              → 403
    ├── RateLimitExceededException         → 429
    └── InvalidStateTransitionException    → 409

Action exceptions (engine, never shown directly to HTTP clients)
├── RetryableActionException               (timeouts, 5xx, 429, network)
└── NonRetryableActionException            (config, 4xx, blocked destination)
```

### 6.2 Rules

| Rule | Detail |
|---|---|
| One handler | A single `@RestControllerAdvice` maps exceptions to the standard error envelope ([05 §1.3](05_API_DOCUMENTATION.md#13-error-envelope)) |
| Error codes | An `ErrorCode` enum holds code, default message, and HTTP status; codes match [05 §12](05_API_DOCUMENTATION.md#12-error-format-and-error-codes) |
| No leaks | Responses never include stack traces, SQL, class names, or secrets; log the details with a `traceId` and return the `traceId` |
| Fail fast | Validate inputs at the boundary; throw early with a clear message |
| Specific catches | Catch the narrowest exception; never `catch (Exception)` except at well-defined boundaries (handler wrapper, worker loop) |
| No swallowing | Never an empty `catch`; log or rethrow with the cause attached |
| Preserve cause | `throw new XException("...", cause)` |
| Not-yours = not-found | Return `ResourceNotFoundException` for resources owned by another user |
| Engine errors | Handlers translate library exceptions into the two action exception types; the engine alone decides retry or fail |
| Unexpected errors | Mapped to `500 INTERNAL_ERROR` and logged at `ERROR` with context |

### 6.3 Example

```java
try {
    return httpClient.send(request);
} catch (SocketTimeoutException | ConnectException e) {
    throw new RetryableActionException("HTTP_TIMEOUT", "Request timed out", e);
} catch (SsrfBlockedException e) {
    throw new NonRetryableActionException("DESTINATION_BLOCKED", e.getMessage(), e);
}
```

---

## 7. Logging Conventions

| Rule | Detail |
|---|---|
| Framework | SLF4J with Logback; JSON output in `prod` |
| MDC fields | `traceId`, `userId`, `workflowId`, `executionId`, `nodeId` |
| Levels | `ERROR` unexpected failures needing attention; `WARN` recoverable problems (a retry, a blocked SSRF attempt); `INFO` business events (execution started/finished, workflow activated); `DEBUG` developer detail (off in prod) |
| Format | Parameterized messages: `log.info("Execution {} finished: {}", id, status)` |
| Never log | Passwords, tokens, API keys, full webhook payloads, full prompts, personal data beyond IDs |
| Masking | Use the shared `SensitiveDataMasker` for any map or headers logged |
| Execution logs | Written to `execution_logs` through `ExecutionLogger`, which masks automatically |
| Noise | No logging inside tight loops; one line per meaningful event |

---

## 8. Git Branching and Commit Strategy

### 8.1 Branches

| Branch | Purpose |
|---|---|
| `main` | Always working; protected; deployable |
| `feat/<short-name>` | New feature (`feat/webhook-trigger`) |
| `fix/<short-name>` | Bug fix (`fix/retry-delay-cap`) |
| `refactor/<name>` | Internal restructuring |
| `docs/<name>` | Documentation only |
| `test/<name>` | Tests only |
| `chore/<name>` | Tooling, dependencies, CI |

**Rules**
- No direct pushes to `main`. Merge through a pull request (even when working alone, since this builds the habit and a clear history).
- Branches are short-lived (ideally under 3 days) and rebased on `main` before merge.
- Delete branches after merge.
- Tag milestones: `v0.1-auth`, `v0.3-engine`, `v1.0.0`.

### 8.2 Commit Messages: Conventional Commits

```
<type>(<scope>): <summary in imperative mood, max 72 chars>

<optional body: what and why, wrapped at 72 chars>

<optional footer: Closes #12>
```

| Type | Use for |
|---|---|
| `feat` | New functionality |
| `fix` | Bug fix |
| `refactor` | Code change that neither fixes a bug nor adds a feature |
| `test` | Adding or fixing tests |
| `docs` | Documentation |
| `chore` | Build, CI, dependencies, tooling |
| `perf` | Performance improvement |
| `security` | Security hardening |

**Scopes:** `auth`, `workflow`, `editor`, `trigger`, `engine`, `action`, `retry`, `integration`, `ai`, `monitoring`, `db`, `ci`, `docker`.

**Examples**

```
feat(engine): add exponential backoff with jitter to retry manager
fix(trigger): reject webhook payloads above 256 KB with 413
security(action): block redirects to private IP ranges in HTTP handler
test(engine): cover all 36 execution state transitions
docs: update workflow definition example in engine doc
chore(ci): cache Maven dependencies in GitHub Actions
```

### 8.3 Commit Hygiene

- One logical change per commit; the build and tests pass at each commit.
- Commit early and daily, but squash noisy "wip" commits before merging.
- Never commit secrets, `.env`, build output, IDE files, or large binaries.
- Do not rewrite history on `main`.
- If a secret is ever committed: **rotate it immediately**, then clean history.

### 8.4 Merge Strategy

**Squash merge** into `main` with a conventional-commit title, giving a clean, linear history where each entry is a complete change.

---

## 9. Pull Request Process

### 9.1 PR Template (`.github/pull_request_template.md`)

```markdown
## What and why
<!-- Brief description and the reason for the change -->

## Related requirement / issue
<!-- e.g. FR-RTY-02, Closes #12 -->

## How it was tested
- [ ] Unit tests
- [ ] Integration tests
- [ ] Manual check (describe)

## Checklist
- [ ] Ownership checks included for user-scoped data
- [ ] Inputs validated; errors use the standard envelope
- [ ] No secrets or sensitive data in code, logs, or responses
- [ ] Docs updated if behavior or design changed
- [ ] I can explain every part of this change without notes
```

### 9.2 Rules

- Keep PRs small (ideally under ~400 changed lines).
- CI must be green before merging.
- Review your own PR diff first and remove debug code.
- Link the requirement ID (`FR-*`) where relevant.

---

## 10. Environment Variable Management

### 10.1 Rules

1. **Never commit secrets.** `.env` is in `.gitignore`; commit only `.env.example` with fake values.
2. All configuration comes from environment variables mapped in `application.yml` (`${TRIGRID_X:default}`); defaults must be safe and for **local only**.
3. The application **fails fast at startup** if a required secret is missing or too short.
4. Separate values for `local`, `test`, and `prod`; never reuse production secrets locally.
5. Never log configuration values.
6. Frontend variables are **public by definition** (`VITE_` prefix). Never place secrets there, and never add `VITE_SUPABASE_*` variables: the browser must not talk to Supabase.
7. Rotate secrets on suspicion of exposure and when collaborators change.

### 10.2 Backend Variables

| Variable | Required | Example (fake) | Purpose |
|---|:---:|---|---|
| `SPRING_PROFILES_ACTIVE` | ✅ | `local` | Active profile |
| `TRIGRID_DB_URL` | ✅ | `jdbc:postgresql://localhost:5432/trigrid` | Runtime JDBC URL: local container, or the Supabase **session pooler** (`...?sslmode=require&currentSchema=trigrid`) |
| `TRIGRID_DB_USER` | ✅ | `trigrid` | Database user |
| `TRIGRID_DB_PASSWORD` | ✅ | `change-me-local` | Database password |
| `TRIGRID_DB_POOL_SIZE` | | `8` | Hikari maximum pool size (keep small on Supabase Free) |
| `TRIGRID_FLYWAY_URL` / `_USER` / `_PASSWORD` | | direct or session-pooler URL | Used only for migrations; defaults to the runtime values |
| `TRIGRID_JWT_SECRET` | ✅ | 32+ random bytes, Base64 | JWT signing key |
| `TRIGRID_JWT_ACCESS_TTL_MINUTES` | | `30` | Access token lifetime |
| `TRIGRID_ENCRYPTION_KEY` | ✅ | 32 random bytes, Base64 | AES-256-GCM master key |
| `TRIGRID_ENCRYPTION_KEY_VERSION` | | `1` | Current key version |
| `TRIGRID_REDIS_HOST` | | `localhost` | Redis host |
| `TRIGRID_REDIS_PORT` | | `6379` | Redis port |
| `TRIGRID_QUEUE` | | `inprocess` or `kafka` | Job queue adapter |
| `TRIGRID_KAFKA_BOOTSTRAP` | if Kafka | `localhost:9092` | Kafka brokers |
| `TRIGRID_SMTP_HOST` / `PORT` / `USER` / `PASSWORD` | for platform mail | `localhost` / `1025` | Password-reset emails |
| `TRIGRID_LLM_API_KEY` | for AI | `sk-...` | LLM provider key |
| `TRIGRID_LLM_MODEL` | for AI | model name | LLM model |
| `TRIGRID_CORS_ORIGINS` | ✅ | `http://localhost:5173` | Allowed frontend origins |
| `TRIGRID_PUBLIC_BASE_URL` | ✅ | `http://localhost:8080` | Used to build webhook URLs |
| `TRIGRID_RATE_LIMITS_ENABLED` | | `true` | Toggle rate limiting (always true in prod) |

### 10.3 Frontend Variables

| Variable | Example | Purpose |
|---|---|---|
| `VITE_API_BASE_URL` | `http://localhost:8080/api` | Backend API base |

### 10.4 `.env.example`

```dotenv
SPRING_PROFILES_ACTIVE=local
TRIGRID_DB_URL=jdbc:postgresql://localhost:5432/trigrid
# Supabase (session pooler): copy the host from Dashboard > Connect
# TRIGRID_DB_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require&currentSchema=trigrid
# TRIGRID_DB_USER=postgres.<project-ref>
TRIGRID_DB_USER=trigrid
TRIGRID_DB_PASSWORD=change-me-local
TRIGRID_JWT_SECRET=REPLACE_WITH_BASE64_32_BYTES
TRIGRID_ENCRYPTION_KEY=REPLACE_WITH_BASE64_32_BYTES
TRIGRID_QUEUE=inprocess
TRIGRID_CORS_ORIGINS=http://localhost:5173
TRIGRID_PUBLIC_BASE_URL=http://localhost:8080
# TRIGRID_LLM_API_KEY=
```

Generate keys locally with: `openssl rand -base64 32`

---

## 11. Database Change Rules

| Rule | Detail |
|---|---|
| Flyway only | Every schema change is a new migration; **never** edit an applied migration |
| Hibernate | `ddl-auto=validate`; never `update` or `create` outside throwaway experiments |
| Review | Check indexes and constraints with every new query path (`EXPLAIN`) |
| Safe changes | Add nullable column → backfill → add constraint; avoid long locks |
| Testing | Migrations run in Testcontainers on every CI run |
| Seed data | Only through migrations or explicit dev scripts; none in production |
| Immutability | `workflow_versions` rows are never updated |
| Naming | Follow [Section 3.3](#33-database) |
| Supabase | Run migrations through a direct (or session-pooler) connection, never the transaction pooler; keep all tables in schema `trigrid` ([04 §10](04_DATABASE_DESIGN.md#10-hosting-on-supabase)) |

---

## 12. AI-Assisted Development Rules

AI assistants (such as Claude or Copilot) are valuable for speed and learning, but Trigrid exists to prove **your** engineering ability. These rules keep the project honest and your understanding real.

### 12.1 Core Principle

> **Use AI to go faster, never to skip understanding.** If you cannot explain a piece of code, it does not get merged.

### 12.2 The Rules

| # | Rule |
|---|---|
| A1 | **Explain-back rule.** Before committing AI-generated code, explain aloud (or in a comment to yourself) what each class, method, and query does and why. If you can't, ask the AI to teach it, then rewrite it in your own words. |
| A2 | **Learn first on core concepts.** For Spring Security, JPA relationships, transactions, the state machine, retries, and idempotency, read or watch the concept first, then write the first version yourself and use AI to review or improve it. |
| A3 | **Small, specific prompts.** Ask for one class or one function at a time, with the relevant design doc excerpt pasted in. Avoid "build the whole backend." |
| A4 | **Treat AI output as untrusted.** Review for correctness, security, and fit with these docs. Models confidently produce wrong or insecure code. |
| A5 | **Tests are yours.** Write test cases from the requirements ([09](09_TESTING_STRATEGY.md)) yourself; AI may help implement them. Never let AI "fix" a failing test by weakening it without understanding why it failed. |
| A6 | **No secrets in prompts.** Never paste API keys, real credentials, `.env` contents, production data, or personal data into an AI tool. |
| A7 | **Verify dependencies and APIs.** Check that suggested libraries, versions, and methods exist and are maintained; check official docs. Pin versions at least a couple of weeks old. |
| A8 | **Follow the docs, not the model's habits.** If AI proposes a different structure, naming, or design than these docs, either follow the docs or update the docs deliberately. |
| A9 | **Security review pass.** For anything touching auth, SQL, HTTP calls, encryption, or file or user input, run the checklist in [07 §18](07_SECURITY.md#18-security-checklist) manually. |
| A10 | **Keep a decision log.** When AI suggests an approach you adopt (or reject) for a meaningful reason, add a short note to `docs/` or the PR. This becomes your interview material. |
| A11 | **Be honest in public claims.** README and resume list only features that are implemented and tested. Mention AI assistance honestly if asked. |
| A12 | **License awareness.** Don't paste large copyrighted or license-incompatible code into the repository. |

### 12.3 Good vs Bad Usage

| Good | Bad |
|---|---|
| "Explain how `FOR UPDATE SKIP LOCKED` prevents double-firing, then review my scheduler query." | "Write the whole scheduler and Kafka layer." |
| "Here is my `RetryManager` and test; what edge cases am I missing?" | Copy-pasting 500 lines you haven't read |
| "Generate Jackson DTOs from this JSON schema; I'll review them." | Accepting a library suggestion without checking it exists |
| "Why does this test fail intermittently?" | Deleting the failing assertion |

### 12.4 Suggested Prompt Template

```
Context: Trigrid, Spring Boot 3, Java 21, modular monolith.
Relevant design excerpt: <paste from docs>
Task: <one class or function>
Constraints: constructor injection, no Thread.sleep, ownership-aware queries,
             throw RetryableActionException / NonRetryableActionException.
Output: code plus a short explanation of design choices and edge cases.
```

### 12.5 Review Questions for AI-Generated Code

1. Does it match the architecture and naming in these docs?
2. Is there any user input reaching SQL, URLs, templates, or logs unsafely?
3. Does it check ownership?
4. What happens on failure, timeout, duplicate call, or crash?
5. Are transactions scoped correctly (not across external calls)?
6. Are there hidden dependencies or deprecated APIs?
7. Can I explain it, and can I test it?

### 12.6 AI Inside the Product

Separate from development: the **AI workflow generator** feature follows its own strict rules (drafts only, backend validation, user approval, no secrets sent) in [07 §12](07_SECURITY.md#12-ai-feature-security) and [05 §10](05_API_DOCUMENTATION.md#10-ai-endpoint).

---

## 13. Documentation Rules

| Rule | Detail |
|---|---|
| Single source of truth | The ten docs in `docs/` describe intended behavior; update them in the same PR that changes behavior |
| README | Overview, features, architecture diagram, quick start (`docker compose up`), screenshots or GIF, environment variables, links to docs, honest status of what is implemented |
| API docs | OpenAPI via springdoc, kept consistent with [05](05_API_DOCUMENTATION.md) |
| Architecture decisions | Add rows to the decision table in [03 §14](03_SYSTEM_ARCHITECTURE.md#14-key-design-decisions) |
| Code comments | Explain why; keep Javadoc on public interfaces |
| Diagrams | Mermaid in Markdown so they live beside the code |
| Changelog | Maintain `CHANGELOG.md` per milestone tag |

---

## 14. Definition of Done and Review Checklist

A task is **done** only when every item is true.

**Functionality**
- [ ] Works end to end (API and UI where applicable) against the acceptance criteria
- [ ] Edge cases and failure paths handled (invalid input, duplicates, timeouts)

**Quality**
- [ ] Unit and integration tests added; all tests pass; coverage thresholds hold
- [ ] Code formatted; linters pass; no dead code or debug output
- [ ] Follows naming and structure conventions in this document

**Security**
- [ ] Ownership checks on user-scoped data
- [ ] Inputs validated; outputs never leak internals or secrets
- [ ] No secrets in code, logs, prompts, or Git history

**Operations**
- [ ] Migrations added (never edited); `docker compose up` still works
- [ ] Logs are meaningful, masked, and carry correlation IDs
- [ ] Configuration comes from environment variables with safe defaults

**Knowledge**
- [ ] Docs updated if behavior or design changed
- [ ] I can explain the change, including trade-offs, without looking at the code

---

**Previous:** [← 09 · Testing Strategy](09_TESTING_STRATEGY.md)  |  **End of the Trigrid documentation set**
