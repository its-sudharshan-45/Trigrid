> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Database Design

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 04 · Database Design |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |
| **Database** | PostgreSQL, hosted on Supabase (local container for development and tests) |
| **Migrations** | Flyway |

---

## Table of Contents

1. [Design Principles](#1-design-principles)
2. [Entity Relationship Diagram](#2-entity-relationship-diagram)
3. [Table Definitions](#3-table-definitions)
4. [Relationships Summary](#4-relationships-summary)
5. [Indexing Strategy](#5-indexing-strategy)
6. [Constraints, Transactions, and Concurrency](#6-constraints-transactions-and-concurrency)
7. [Data Retention and Growth](#7-data-retention-and-growth)
8. [Migration Strategy](#8-migration-strategy)
9. [Example Queries](#9-example-queries)
10. [Hosting on Supabase](#10-hosting-on-supabase)

---

## 1. Design Principles

| # | Principle |
|---|---|
| D1 | **UUID primary keys** for externally visible entities (no guessable IDs); `BIGSERIAL` for high-volume append-only logs. |
| D2 | **`timestamptz` in UTC** for every timestamp. |
| D3 | **Workflow versions are immutable.** Edits create new rows; executions point to the exact version they ran. |
| D4 | **JSONB** for flexible, validated documents (workflow definitions, step input/output, trigger config). Relational columns for anything filtered or joined. |
| D5 | **Enums as `VARCHAR` with `CHECK` constraints**, mapped with `@Enumerated(EnumType.STRING)`. This is easier to migrate than native enum types. |
| D6 | **Soft delete** for workflows (`deleted_at`) so execution history stays intact. |
| D7 | **Secrets are never stored in plaintext.** Credentials use authenticated encryption; webhook tokens are stored hashed. |
| D8 | **Database constraints are the last line of defense** (uniqueness for idempotency, foreign keys, checks), regardless of application checks. |
| D9 | **Schema is managed by Flyway**, never by `ddl-auto=update`. Hibernate runs in `validate` mode. |
| D10 | **Supabase is used only as managed PostgreSQL.** Authorization stays in the Spring Boot application; no Supabase Auth, Storage, Realtime, Data API, or client SDK. See [§10](#10-hosting-on-supabase). |

---

## 2. Entity Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ WORKFLOWS : owns
    USERS ||--o{ INTEGRATIONS : configures
    USERS ||--o{ CREDENTIALS : stores
    USERS ||--o{ PASSWORD_RESET_TOKENS : requests
    USERS ||--o{ NOTIFICATIONS : receives
    USERS ||--o{ RECORDS : owns

    WORKFLOWS ||--|{ WORKFLOW_VERSIONS : "has versions"
    WORKFLOWS ||--o{ WORKFLOW_TRIGGERS : "has triggers"
    WORKFLOWS ||--o{ EXECUTIONS : runs

    WORKFLOW_VERSIONS ||--o{ EXECUTIONS : "executed as"

    EXECUTIONS ||--o{ EXECUTION_STEPS : contains
    EXECUTIONS ||--o{ EXECUTION_LOGS : logs
    EXECUTIONS ||--o| EXECUTIONS : "retry of"
    EXECUTION_STEPS ||--o{ EXECUTION_LOGS : emits

    CREDENTIALS ||--o{ INTEGRATIONS : "used by"
    EXECUTIONS ||--o{ NOTIFICATIONS : "may create"
```

**Tables at a glance**

| # | Table | Purpose | Source |
|---|---|---|---|
| 1 | `users` | Accounts | Core |
| 2 | `workflows` | Workflow metadata and ownership | Core |
| 3 | `workflow_versions` | Immutable definitions per version | Core |
| 4 | `workflow_triggers` | Trigger configuration, webhook tokens, schedules | Core |
| 5 | `executions` | One row per workflow run | Core |
| 6 | `execution_steps` | One row per node per run | Core |
| 7 | `execution_logs` | Detailed log lines | Core |
| 8 | `credentials` | Encrypted secrets | Core |
| 9 | `integrations` | Connected external services | Core |
| 10 | `password_reset_tokens` | Single-use reset tokens | Supporting |
| 11 | `notifications` | In-app notifications (Notification action) | Supporting |
| 12 | `records` | Owner-scoped JSON records used by the Database action | Supporting |

---

## 3. Table Definitions

> **Notation:** `PK` primary key, `FK` foreign key, `UQ` unique, `NN` not null, `DEF` default.

### 3.1 `users`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK, DEF `gen_random_uuid()` | User ID |
| `email` | `VARCHAR(255)` | NN, UQ (on `lower(email)`) | Login identifier |
| `password_hash` | `VARCHAR(100)` | NN | BCrypt hash |
| `full_name` | `VARCHAR(120)` | NN | Display name |
| `role` | `VARCHAR(20)` | NN, DEF `'USER'`, CHECK in (`USER`,`ADMIN`) | Authorization role |
| `enabled` | `BOOLEAN` | NN, DEF `true` | Disabled accounts cannot log in |
| `failed_login_attempts` | `INTEGER` | NN, DEF `0` | For lockout |
| `locked_until` | `TIMESTAMPTZ` | | Lockout expiry |
| `last_login_at` | `TIMESTAMPTZ` | | |
| `created_at` | `TIMESTAMPTZ` | NN, DEF `now()` | |
| `updated_at` | `TIMESTAMPTZ` | NN, DEF `now()` | |

### 3.2 `workflows`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `owner_id` | `UUID` | NN, FK → `users(id)` | Owner |
| `name` | `VARCHAR(150)` | NN | |
| `description` | `TEXT` | | |
| `status` | `VARCHAR(20)` | NN, DEF `'DRAFT'`, CHECK in (`DRAFT`,`ACTIVE`,`INACTIVE`) | Lifecycle state |
| `latest_version` | `INTEGER` | NN, DEF `1` | Highest version number |
| `active_version_id` | `UUID` | FK → `workflow_versions(id)` | Version triggers will execute |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |
| `deleted_at` | `TIMESTAMPTZ` | | Soft delete marker |

**Unique rule:** `UNIQUE (owner_id, lower(name)) WHERE deleted_at IS NULL`

> `active_version_id` creates a circular reference with `workflow_versions`. Create both tables first, then add this foreign key with `ALTER TABLE` in the same migration.

### 3.3 `workflow_versions`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `workflow_id` | `UUID` | NN, FK → `workflows(id)` ON DELETE CASCADE | |
| `version_number` | `INTEGER` | NN | 1, 2, 3, ... |
| `definition` | `JSONB` | NN | Full workflow graph and settings ([06](06_WORKFLOW_ENGINE.md)) |
| `schema_version` | `INTEGER` | NN, DEF `1` | Version of the definition format |
| `change_note` | `VARCHAR(255)` | | Optional description of the change |
| `created_by` | `UUID` | NN, FK → `users(id)` | |
| `created_at` | `TIMESTAMPTZ` | NN | |

**Unique:** `(workflow_id, version_number)`
**Immutability:** no `UPDATE` statements are issued against this table by the application.
**MVP requirement:** every save inserts a new row here, because definitions live only in this table and each execution pins a `workflow_version_id`. Only the version *history UI* and *restore* are Advanced.

### 3.4 `workflow_triggers`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `workflow_id` | `UUID` | NN, FK → `workflows(id)` ON DELETE CASCADE | |
| `node_id` | `VARCHAR(64)` | NN | Trigger node's ID in the definition |
| `type` | `VARCHAR(30)` | NN, CHECK in (`WEBHOOK`,`MANUAL`,`SCHEDULE`,`APP_EVENT`) | |
| `config` | `JSONB` | NN, DEF `'{}'` | Type-specific settings |
| `webhook_token_hash` | `CHAR(64)` | UQ | SHA-256 hex of the webhook token |
| `webhook_secret_enc` | `TEXT` | | Encrypted HMAC secret (optional) |
| `cron_expression` | `VARCHAR(100)` | | For `SCHEDULE` |
| `timezone` | `VARCHAR(50)` | DEF `'UTC'` | IANA zone ID |
| `event_name` | `VARCHAR(80)` | | For `APP_EVENT` |
| `next_fire_at` | `TIMESTAMPTZ` | | Next scheduled run |
| `last_fired_at` | `TIMESTAMPTZ` | | |
| `enabled` | `BOOLEAN` | NN, DEF `false` | True only while the workflow is active |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |

**Check:** `type <> 'WEBHOOK' OR webhook_token_hash IS NOT NULL`

### 3.5 `executions`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | Execution ID |
| `workflow_id` | `UUID` | NN, FK → `workflows(id)` | |
| `workflow_version_id` | `UUID` | NN, FK → `workflow_versions(id)` | Exact version executed |
| `trigger_type` | `VARCHAR(30)` | NN | `WEBHOOK`, `MANUAL`, `SCHEDULE`, `APP_EVENT`, `RETRY` |
| `status` | `VARCHAR(20)` | NN, CHECK in (`PENDING`,`RUNNING`,`SUCCESS`,`FAILED`,`RETRYING`,`CANCELLED`) | |
| `idempotency_key` | `VARCHAR(255)` | | Sender-supplied event ID. `NULL` when the sender provides none (null keys are never deduplicated) |
| `trigger_payload` | `JSONB` | | Data that started the run (size-capped) |
| `retry_of_execution_id` | `UUID` | FK → `executions(id)` | Set for manual retries |
| `failed_node_id` | `VARCHAR(64)` | | Node that caused failure |
| `error_code` | `VARCHAR(60)` | | Machine-readable error |
| `error_message` | `TEXT` | | Human-readable error (masked) |
| `locked_by` | `VARCHAR(100)` | | Worker instance ID holding the lease |
| `lease_expires_at` | `TIMESTAMPTZ` | | Lease expiry for crash recovery |
| `started_at` | `TIMESTAMPTZ` | | When status first became `RUNNING` |
| `finished_at` | `TIMESTAMPTZ` | | When a terminal status was reached |
| `duration_ms` | `BIGINT` | | `finished_at - started_at` |
| `row_version` | `BIGINT` | NN, DEF `0` | Optimistic locking (`@Version`) |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |

**Idempotency guard:** `UNIQUE (workflow_id, idempotency_key) WHERE idempotency_key IS NOT NULL`

### 3.6 `execution_steps`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `execution_id` | `UUID` | NN, FK → `executions(id)` ON DELETE CASCADE | |
| `node_id` | `VARCHAR(64)` | NN | Node ID within the definition |
| `node_type` | `VARCHAR(40)` | NN | e.g. `ACTION_SEND_EMAIL` |
| `node_name` | `VARCHAR(150)` | | Label at execution time |
| `sequence_no` | `INTEGER` | NN | Order in which the step was reached |
| `status` | `VARCHAR(20)` | NN, CHECK in (`PENDING`,`RUNNING`,`WAITING`,`RETRYING`,`SUCCESS`,`FAILED`,`SKIPPED`) | |
| `attempt` | `INTEGER` | NN, DEF `0` | Attempts made so far |
| `max_attempts` | `INTEGER` | NN, DEF `1` | Allowed attempts |
| `input` | `JSONB` | | Resolved input (secrets masked) |
| `output` | `JSONB` | | Result passed to later nodes |
| `error_code` | `VARCHAR(60)` | | |
| `error_message` | `TEXT` | | |
| `resume_at` | `TIMESTAMPTZ` | | When a `WAITING` (delay) or `RETRYING` step becomes ready |
| `started_at` / `finished_at` | `TIMESTAMPTZ` | | |
| `duration_ms` | `BIGINT` | | |

**Unique:** `(execution_id, node_id)`

### 3.7 `execution_logs`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `BIGSERIAL` | PK | Append-only, ordered |
| `execution_id` | `UUID` | NN, FK → `executions(id)` ON DELETE CASCADE | |
| `step_id` | `UUID` | FK → `execution_steps(id)` ON DELETE CASCADE | Null for execution-level logs |
| `level` | `VARCHAR(10)` | NN, CHECK in (`DEBUG`,`INFO`,`WARN`,`ERROR`) | |
| `message` | `TEXT` | NN | Masked message |
| `metadata` | `JSONB` | | Extra structured data |
| `created_at` | `TIMESTAMPTZ` | NN, DEF `now()` | |

### 3.8 `credentials`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `owner_id` | `UUID` | NN, FK → `users(id)` ON DELETE CASCADE | |
| `name` | `VARCHAR(120)` | NN | User-visible label |
| `type` | `VARCHAR(30)` | NN, CHECK in (`SMTP_PASSWORD`,`API_KEY`,`BEARER_TOKEN`,`BASIC_AUTH`) | |
| `secret_encrypted` | `TEXT` | NN | Base64 of IV + ciphertext + auth tag (AES-256-GCM) |
| `key_version` | `SMALLINT` | NN, DEF `1` | Which master key encrypted it (supports rotation) |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |

**Unique:** `(owner_id, lower(name))`

### 3.9 `integrations`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `owner_id` | `UUID` | NN, FK → `users(id)` ON DELETE CASCADE | |
| `name` | `VARCHAR(120)` | NN | |
| `type` | `VARCHAR(30)` | NN, CHECK in (`SMTP`,`HTTP_API`) | |
| `config` | `JSONB` | NN | Non-secret settings (host, port, base URL, from address) |
| `credential_id` | `UUID` | FK → `credentials(id)` ON DELETE RESTRICT | Secret used by this integration |
| `status` | `VARCHAR(20)` | NN, DEF `'ACTIVE'` | `ACTIVE`, `ERROR`, `DISABLED` |
| `last_tested_at` | `TIMESTAMPTZ` | | |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |

**Unique:** `(owner_id, lower(name))`

### 3.10 `password_reset_tokens`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `user_id` | `UUID` | NN, FK → `users(id)` ON DELETE CASCADE | |
| `token_hash` | `CHAR(64)` | NN, UQ | SHA-256 of the emailed token |
| `expires_at` | `TIMESTAMPTZ` | NN | Short-lived (e.g. 30 minutes) |
| `used_at` | `TIMESTAMPTZ` | | Marks single use |
| `created_at` | `TIMESTAMPTZ` | NN | |

### 3.11 `notifications`

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `user_id` | `UUID` | NN, FK → `users(id)` ON DELETE CASCADE | Recipient |
| `execution_id` | `UUID` | FK → `executions(id)` ON DELETE SET NULL | Source |
| `node_id` | `VARCHAR(64)` | | Source node; with `execution_id` it ensures one notification per step |
| `title` | `VARCHAR(150)` | NN | |
| `message` | `TEXT` | NN | |
| `read` | `BOOLEAN` | NN, DEF `false` | |
| `created_at` | `TIMESTAMPTZ` | NN | |

### 3.12 `records`

Backing store for the **Database action** (`ACTION_DATABASE`). It is a generic, owner-scoped JSON store, so users can persist workflow data without Trigrid exposing any of its own tables.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `UUID` | PK | |
| `owner_id` | `UUID` | NN, FK → `users(id)` ON DELETE CASCADE | Owner; **every** query includes it |
| `collection` | `VARCHAR(80)` | NN, CHECK `collection ~ '^[a-z0-9_-]{1,80}$'` | Logical grouping chosen in the node config (e.g. `customers`) |
| `record_key` | `VARCHAR(255)` | NN | Caller-chosen key used for upsert and lookup |
| `data` | `JSONB` | NN, DEF `'{}'` | Record body (max 64 KB, enforced in the application) |
| `created_at` / `updated_at` | `TIMESTAMPTZ` | NN | |

**Unique:** `(owner_id, collection, record_key)`, which makes `UPSERT` naturally idempotent.
**Limits (MVP):** 10,000 records per user, 64 KB per record.
**Safety:** the action can only read or write this table; collection names are validated; all SQL is parameterized ([07 §10](07_SECURITY.md#10-safe-execution-no-arbitrary-code)).

---

## 4. Relationships Summary

| Relationship | Cardinality | Delete behavior |
|---|---|---|
| User → Workflows | 1 : N | Block user deletion while workflows exist (soft-delete users in ADV) |
| Workflow → Versions | 1 : N (at least 1) | Cascade |
| Workflow → Triggers | 1 : 1 in practice, modeled 1 : N | Cascade |
| Workflow → Executions | 1 : N | **Restrict**: history is preserved (workflows are soft-deleted) |
| Version → Executions | 1 : N | Restrict |
| Execution → Steps | 1 : N | Cascade |
| Execution → Logs | 1 : N | Cascade |
| Execution → Execution (retry) | 1 : 0..1 | Set null |
| User → Integrations / Credentials | 1 : N | Cascade |
| User → Records | 1 : N | Cascade |
| Credential → Integrations | 1 : N | **Restrict**: cannot delete a credential still in use |

---

## 5. Indexing Strategy

Primary keys and unique constraints create indexes automatically. Add the following based on the actual queries:

| Table | Index | Supports |
|---|---|---|
| `users` | `UNIQUE (lower(email))` | Login, duplicate check |
| `workflows` | `(owner_id, status) WHERE deleted_at IS NULL` | Listing and dashboard counts |
| `workflows` | `UNIQUE (owner_id, lower(name)) WHERE deleted_at IS NULL` | Name uniqueness |
| `workflow_versions` | `UNIQUE (workflow_id, version_number)` | Version lookup |
| `workflow_triggers` | `UNIQUE (webhook_token_hash)` | Webhook intake (hot path) |
| `workflow_triggers` | `(next_fire_at) WHERE enabled AND type = 'SCHEDULE'` | Scheduler polling |
| `workflow_triggers` | `(event_name) WHERE enabled AND type = 'APP_EVENT'` | Event subscribers |
| `executions` | `(workflow_id, created_at DESC)` | Per-workflow history |
| `executions` | `(workflow_id, status, created_at DESC)` | Filtered history |
| `executions` | `UNIQUE (workflow_id, idempotency_key) WHERE idempotency_key IS NOT NULL` | **Idempotency guard** |
| `executions` | `(status, lease_expires_at) WHERE status IN ('PENDING','RUNNING','RETRYING')` | Recovery sweeper |
| `execution_steps` | `UNIQUE (execution_id, node_id)` | Step lookup |
| `execution_steps` | `(resume_at) WHERE status IN ('WAITING','RETRYING')` | Delayed and retry pickup |
| `execution_logs` | `(execution_id, id)` | Ordered log retrieval |
| `execution_logs` | `(execution_id, level)` | Filter by level |
| `integrations` | `(owner_id)` | Integration listing |
| `notifications` | `(user_id, read, created_at DESC)` | Unread list |
| `notifications` | `UNIQUE (execution_id, node_id) WHERE execution_id IS NOT NULL` | One notification per step (idempotency) |
| `records` | `UNIQUE (owner_id, collection, record_key)`; `(owner_id, collection, updated_at DESC)` | Upsert and listing |
| `password_reset_tokens` | `(user_id)` | Cleanup and lookup |

**Indexing rules**
- Prefer **partial indexes** for hot subsets (active schedules, non-terminal executions).
- Verify with `EXPLAIN (ANALYZE, BUFFERS)` before adding more.
- Do not index JSONB columns until a real query needs it (then consider a targeted GIN index).

---

## 6. Constraints, Transactions, and Concurrency

### 6.1 Transactions

| Operation | Transaction scope |
|---|---|
| Create workflow | One transaction: `workflows` + first `workflow_versions` + `workflow_triggers` |
| Save workflow | One transaction: new version row, update `latest_version`, sync trigger config |
| Activate | One transaction: validate, set `active_version_id`, `status = ACTIVE`, enable trigger, compute `next_fire_at` |
| Create execution | One transaction: insert `executions` (the unique key rejects duplicates) |
| Step state change | Short transaction per transition; **never** held open across an external call |

### 6.2 Concurrency Controls

| Risk | Control |
|---|---|
| Two workers pick the same execution | Redis lock **and** optimistic locking (`row_version`) |
| Two instances fire the same schedule | `SELECT ... FOR UPDATE SKIP LOCKED` on due triggers |
| Duplicate webhook delivery | Unique `(workflow_id, idempotency_key)` |
| Concurrent saves to one workflow | Optimistic check on `latest_version` (client sends the version it edited) |

### 6.3 Isolation

Use PostgreSQL's default `READ COMMITTED`. Use explicit row locking only where listed above.

---

## 7. Data Retention and Growth

`execution_logs` and `execution_steps` grow fastest.

| Policy | Default |
|---|---|
| Keep execution detail (steps and logs) | 30 days |
| Keep execution summary rows | 180 days |
| Delete expired password reset tokens | Daily job |
| Cap `trigger_payload` and step `input`/`output` size | 64 KB each (truncate and flag) |
| Cap log message length | 4 KB |

A scheduled **retention job** deletes old rows in batches. On the Supabase Free plan (500 MB per project) keep execution detail for **7 days** instead of 30 and watch the database size. If volume grows, partition `execution_logs` by month using PostgreSQL declarative partitioning.

---

## 8. Migration Strategy

- Location: `backend/src/main/resources/db/migration`
- Naming: `V<number>__<description>.sql`, for example `V1__create_users.sql`
- Never edit a migration that has been applied; add a new one.
- Run Hibernate with `spring.jpa.hibernate.ddl-auto=validate`.
- Use Testcontainers so tests run the real migrations against real PostgreSQL.

**Suggested migration order**

| Migration | Contents |
|---|---|
| `V0_1__schema_and_privileges.sql` | Create schema `trigrid`; revoke Supabase API roles (`anon`, `authenticated`) when they exist |
| `V1__users_and_auth.sql` | `users`, `password_reset_tokens` |
| `V2__workflows.sql` | `workflows`, `workflow_versions`, circular FK, `workflow_triggers` |
| `V3__executions_and_records.sql` | `executions`, `execution_steps`, `execution_logs`, `records` |
| `V4__integrations.sql` | `credentials`, `integrations` |
| `V5__notifications.sql` | `notifications` |
| `V6__indexes.sql` | Partial and composite indexes |

---

## 9. Example Queries

**Webhook lookup (hot path)**
```sql
SELECT t.*
FROM workflow_triggers t
JOIN workflows w ON w.id = t.workflow_id
WHERE t.webhook_token_hash = :hash
  AND t.enabled = true
  AND w.status = 'ACTIVE'
  AND w.deleted_at IS NULL;
```

**Claim due scheduled triggers (safe across instances)**
```sql
SELECT *
FROM workflow_triggers
WHERE enabled = true
  AND type = 'SCHEDULE'
  AND next_fire_at <= now()
ORDER BY next_fire_at
LIMIT 50
FOR UPDATE SKIP LOCKED;
```

**Idempotent execution creation**
```sql
INSERT INTO executions (id, workflow_id, workflow_version_id, trigger_type,
                        status, idempotency_key, trigger_payload)
VALUES (:id, :wf, :ver, 'WEBHOOK', 'PENDING', :key, :payload)
ON CONFLICT (workflow_id, idempotency_key) WHERE idempotency_key IS NOT NULL
DO NOTHING
RETURNING id;      -- no row returned means a duplicate
```

**Dashboard counts**
```sql
SELECT status, COUNT(*)
FROM executions e
JOIN workflows w ON w.id = e.workflow_id
WHERE w.owner_id = :userId
  AND e.created_at >= now() - interval '7 days'
GROUP BY status;
```

**Recovery sweeper (stuck executions)**
```sql
SELECT id
FROM executions
WHERE status IN ('PENDING','RUNNING','RETRYING')
  AND (lease_expires_at IS NULL OR lease_expires_at < now())
  AND updated_at < now() - interval '2 minutes'
LIMIT 100
FOR UPDATE SKIP LOCKED;
```

---

## 10. Hosting on Supabase

> Plan limits and connection hosts below were checked against Supabase's documentation and pricing pages in December 2026. They can change, so re-check the Dashboard (**Connect** button) and the pricing page before relying on them.

### 10.1 Role of Supabase

Supabase provides **managed PostgreSQL only**.

| Supabase feature | Used by Trigrid? | Why |
|---|:---:|---|
| PostgreSQL database | ✅ | Primary datastore |
| Auth | ❌ | Trigrid has its own JWT and BCrypt authentication (see [07](07_SECURITY.md)) |
| Row Level Security as the authorization model | ❌ | Ownership is enforced in the Java service layer so one model covers the API, engine, and workers |
| Data API (auto-generated REST/GraphQL) | ❌ | The browser must never reach the database; keep it from exposing Trigrid tables |
| Storage, Realtime, Edge Functions, client SDK | ❌ | Not needed |

The frontend never receives a Supabase URL or key.

### 10.2 Connection Strategy

| Purpose | Connection | Host and port | Notes |
|---|---|---|---|
| **Application runtime (default)** | Shared pooler, **session mode** | `aws-<n>-<region>.pooler.supabase.com:5432`, user `postgres.<project-ref>` | IPv4-compatible on every plan; supports prepared statements |
| Application runtime (if the host has IPv6, or the IPv4 add-on is enabled) | Direct connection | `db.<project-ref>.supabase.co:5432`, user `postgres` | No pooler in the path; **IPv6 only** unless the add-on is enabled |
| **Flyway migrations** | Direct connection, else session pooler | as above | Migrations are single sessions and use advisory locks |
| Avoid | Transaction pooler | `...pooler.supabase.com:6543` | No prepared statements (JDBC needs `prepareThreshold=0`), session state and session-level advisory locks are lost. It is designed for serverless functions |

- Copy the exact host from the Dashboard (**Connect**). The pooler host cannot be built from the region alone.
- Always require TLS: `sslmode=require` in the JDBC URL.
- A custom role through the shared pooler connects as `<role>.<project-ref>`.

### 10.3 Spring Boot Configuration

```yaml
spring:
  datasource:
    # jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require&currentSchema=trigrid
    url: ${TRIGRID_DB_URL}
    username: ${TRIGRID_DB_USER}          # postgres.<project-ref> on the session pooler
    password: ${TRIGRID_DB_PASSWORD}
    hikari:
      maximum-pool-size: ${TRIGRID_DB_POOL_SIZE:8}
      minimum-idle: 2
      connection-timeout: 10000
      max-lifetime: 1500000               # recycle before network or pooler idle limits
  flyway:
    url: ${TRIGRID_FLYWAY_URL:${TRIGRID_DB_URL}}
    user: ${TRIGRID_FLYWAY_USER:${TRIGRID_DB_USER}}
    password: ${TRIGRID_FLYWAY_PASSWORD:${TRIGRID_DB_PASSWORD}}
    schemas: trigrid
    default-schema: trigrid
    create-schemas: true
  jpa:
    hibernate:
      ddl-auto: validate
    properties:
      hibernate.default_schema: trigrid
```

**Pool sizing:** the free tier has small shared compute and a limited number of connections. Keep `maximum-pool-size` small (about 8) and make sure *instances × pool size* stays below the connection limit shown in your project settings. The engine's worker thread pool must be no larger than the database pool, otherwise workers will wait for connections.

### 10.4 Dedicated Schema and Data API Exposure

Supabase exposes the `public` schema through an auto-generated API by default. Trigrid keeps everything out of it:

1. **All tables live in schema `trigrid`**, created by Flyway.
2. **Do not add `trigrid` to the schemas exposed by the Data API** (project API settings).
3. **Revoke privileges** from the API roles. Locally those roles do not exist, so the migration checks first:

```sql
-- V0_1__schema_and_privileges.sql
CREATE SCHEMA IF NOT EXISTS trigrid;

DO $$
DECLARE r text;
BEGIN
  FOREACH r IN ARRAY ARRAY['anon', 'authenticated'] LOOP
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
      EXECUTE format('REVOKE ALL ON SCHEMA trigrid FROM %I', r);
      EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA trigrid REVOKE ALL ON TABLES FROM %I', r);
    END IF;
  END LOOP;
END $$;
```

> **Row Level Security caution:** Trigrid does not use RLS for authorization. If you enable RLS as extra defense, the application's role must own the tables or have `BYPASSRLS`; otherwise every query returns no rows.

**Optional least-privilege role (recommended before a public demo):** create `trigrid_app` with `SELECT, INSERT, UPDATE, DELETE` on the schema's tables and sequences only. Flyway keeps using the owner role. Through the shared pooler it connects as `trigrid_app.<project-ref>`.

### 10.5 Free Plan Limits and What They Mean

| Limit (Free plan, Dec 2026) | Impact on Trigrid | What to do |
|---|---|---|
| **500 MB database** per project (becomes read-only if exceeded) | `execution_logs` and `execution_steps` grow fastest | Retention job with 7-day detail ([§7](#7-data-retention-and-growth)); cap payload sizes; monitor size |
| **Project pauses after 1 week of inactivity** | Demo or interview could hit a paused database | Open the Dashboard and confirm the project is active before every demo; a paid plan removes pausing |
| **No automatic backups** | Data loss risk | Scheduled `pg_dump` (or `supabase db dump`) to private storage; test a restore once. Flyway already makes the schema reproducible |
| Shared CPU, about 500 MB RAM | Heavy queries are slow | Keep indexes tight ([§5](#5-indexing-strategy)); paginate everything |
| Limited connections | Pool exhaustion under load tests | Small Hikari pool; session pooler |
| 2 active projects | Limits parallel environments | One project for the deployed demo; use local PostgreSQL for development and tests |

### 10.6 Local and Test Parity

- Local development and Testcontainers use a plain PostgreSQL container. Use the **same major version** as your Supabase project (shown in project settings), for example `postgres:17`.
- Everything Trigrid needs exists in standard PostgreSQL: `gen_random_uuid()`, `JSONB`, partial indexes, and `FOR UPDATE SKIP LOCKED`. No Supabase-specific extension is required.
- Session pooler and direct connections both support the advisory locks Flyway uses; the transaction pooler does not.

### 10.7 Setup Checklist

- [ ] Create a Supabase project and save the database password in your password manager
- [ ] Copy the **session pooler** connection details from **Connect**
- [ ] Set `TRIGRID_DB_*` (and `TRIGRID_FLYWAY_*` if using a direct URL) as environment variables
- [ ] Confirm the app connects over TLS and Flyway creates schema `trigrid`
- [ ] Confirm `trigrid` is not exposed in the Data API settings
- [ ] Set up a scheduled backup and test a restore
- [ ] Note the pause date rule and check the project before demos

---

**Previous:** [← 03 · System Architecture](03_SYSTEM_ARCHITECTURE.md)  |  **Next:** [05 · API Documentation →](05_API_DOCUMENTATION.md)
