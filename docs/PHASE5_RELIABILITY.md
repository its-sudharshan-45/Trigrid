# Phase 5 — Execution Reliability & Resilience

## Audit summary (Phase 4 baseline, main @ 04a47a8)

- Engine: `ExecutionEngineImpl` sequential BFS, short txs around handler I/O, SUCCESS steps replayed on resume.
- Idempotency at creation: partial unique index `(workflow_id, idempotency_key)` + duplicate catch in `ExecutionLifecycleService.create`.
- Action idempotency: stable `operationKey = executionId:nodeId`, HTTP propagates `Idempotency-Key`; email/DB/log do not guarantee exactly-once (documented, not promised).
- Gaps: retry policy validated but dropped; no recovery sweeper callers; lease always null; `RETRYING` unreachable/deadlocking; in-memory queue loses jobs on crash; timeout only between nodes; no cancel endpoint; no attempt history; no reliability stats/UI.

## Reliability architecture

- **Retry**: per-node policy (node `data.retry` → workflow `settings.retryPolicy` → global `trigrid.execution.reliability.*` defaults: 3 retries, 2s initial, ×2, 60s max, jitter 0.2). `FailureClassifier`: `RetryableActionException`/timeouts/transient HTTP+SMTP = RETRYABLE; validation/non-retryable = NON_RETRYABLE. Step retries reuse the step row (`attempt`, `maxAttempts`, `resumeAt`=next retry); every attempt also appends `step_attempts` + `execution_attempts` history.
- **Backoff**: `ExponentialBackoffRetryManager.delayFor`: initial × multiplier^(retry-1), capped, ±jitter random. No `Thread.sleep` in engine; retry persisted as execution `RETRYING` + step `RETRYING(resumeAt)` + durable `execution_tasks(RETRY)` row.
- **Idempotency**: executions unique index remains authoritative; `idempotency_records(scope=workflowId,key)` mirrors it with expiry (default 30d retention config) for inspection/enforcement. Action `operation_key` persisted on step (`exec:node`), unique partial index; HTTP reuses it. Uncertain outcomes (RUNNING step at lease expiry) flagged `outcome_uncertain`, not auto-replayed for side-effecting types other than safe replay rules below.
- **Durable scheduling**: `execution_tasks` persisted at creation (EXECUTE, due now) and at retry (RETRY, due at backoff). `ExecutionTaskPoller` claims with `FOR UPDATE SKIP LOCKED`, short tx, then dispatches to in-process queue outside tx. Multi-instance safe at claiming level; duplicate pending task per (execution,type) prevented by partial unique index.
- **Recovery**: `ExecutionRecoveryService.sweep()` (scheduled): PENDING stale → re-schedule task; RETRYING due → task; RUNNING with expired lease → steps in RUNNING marked `outcome_uncertain`; if the running step is safe-to-replay (CONDITION/LOG/DATABASE types are treated safe; HTTP with provider idempotency key also safe) execution returns to RETRYING/PENDING path, else execution FAILED with `UNCERTAIN_OUTCOME` requiring manual retry. Recovery tries/count persisted.
- **Leases**: claimed execution gets `locked_by` (per-JVM worker id) + `lease_expires_at` (default `leaseSeconds=120`), renewed before each node. Claim uses pessimistic lock + status/lease check, so concurrent consumers cannot both run one execution.
- **Timeout/cancel**: execution deadline between nodes + per-action timeout (`Future.get(actionTimeout)` in a bounded executor; interrupt on timeout, classified TIMEOUT/RETRYABLE). Cancel endpoint sets `cancel_requested_at`; engine checks between nodes (and lifecycle `markCancelled` terminal). In-flight external requests cannot be guaranteed cancelled — documented.
- **Dead letter**: exhausted/non-retryable → FAILED terminal with `failure_kind`, preserved error, final attempt in history. `GET /api/executions/failed`, `POST /{id}/retry` creates a *new* execution (`triggerType=RETRY`, `retryOfExecutionId=original`, fresh idempotency key `retry:{orig}:{millis}`), original untouched.

## Database

Migration `V8__phase5_reliability.sql` is idempotent (`IF NOT EXISTS` everywhere) so it is safe both via Flyway and manual execution in Supabase SQL Editor. See `docs/sql/phase5_reliability.sql` (identical copy for manual run).

## APIs

| Method | Endpoint |
|---|---|
| GET | `/api/executions/{id}/attempts` |
| GET | `/api/executions/{id}/retries` |
| GET | `/api/executions/failed` |
| GET | `/api/executions/reliability` |
| POST | `/api/executions/{id}/retry` |
| POST | `/api/executions/{id}/cancel` |

All owner-scoped via existing `findOwnedById` convention (404 for foreign executions).
