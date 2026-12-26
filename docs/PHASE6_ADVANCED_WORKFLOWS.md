# Phase 6 — Advanced Workflow Capabilities

Implements conditional merge, parallel execution, loops, workflow variables/data
transformation, and sub-workflow execution on top of the Phase 1–5 engine (see
[06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md) and [PHASE5_RELIABILITY.md](PHASE5_RELIABILITY.md)).
No Redis/Kafka/MongoDB, no AI features, definition `schemaVersion` stays `1`
(all changes are additive), and all pre-Phase-6 workflow definitions remain valid.

## Implemented features

| # | Feature | Node types / surface |
|---|---|---|
| A | Conditional branching with merge | Existing `CONDITION` (`true`/`false`), plus `CONTROL_JOIN` as the only node allowed multiple incoming edges |
| B | Parallel execution | `CONTROL_PARALLEL` (fan-out, `failurePolicy: COLLECT \| FAIL_FAST`) → branch subgraphs → `CONTROL_JOIN` |
| C | Loop / iteration | `CONTROL_LOOP` with `body` / `done` handles, `{{loop.item}}`, `{{loop.index}}`, `maxIterations` |
| D | Variables & transforms | `settings.variables`, `{{variables.*}}`, `ACTION_SET_VARIABLE`, `ACTION_TRANSFORM` (assignments + UPPERCASE/LOWERCASE/TRIM) |
| E | Sub-workflows | `ACTION_SUB_WORKFLOW` spawning a real `SUB_WORKFLOW` child execution, outputs returned to parent |
| F | Dependency management | Predecessor-aware DAG scheduler replaces tree BFS (see below) |

## Architecture changes

### DAG scheduler (`ExecutionEngineImpl` rewrite)

The Phase 1–5 engine walked a tree with a BFS queue. It now schedules by
predecessor state inside a *subgraph scope*:

- A node is **ready** when every in-scope predecessor is terminal via an *active*
  edge (condition branch match) or dead (SKIPPED, or reached only via an inactive
  condition edge).
- A node whose in-scope predecessors are **all dead** is marked `SKIPPED`
  (per invocation, so loop iterations skip independently). Dead-propagation is
  by unanimity — this is what makes condition branches merge correctly at a join
  instead of the old blind `skipSubtree`.
- Declaration order breaks ties deterministically; pre-existing SUCCESS steps are
  replayed (effects re-applied to the context, handlers not re-run), FAILED steps
  fail the subgraph — identical to the Phase 1–5 replay contract.
- Step state is re-read from the database each scheduling round because
  `completeStep` commits on a separate entity instance; caching the `startStep`
  snapshot made condition branch outputs invisible (bug found by IT).

Subgraphs: the top-level scope excludes loop bodies (executed by the loop
processor); parallel branch scopes stop at the join boundary; loop body scopes
stop at the loop node. `computeScope` follows `done` edges only out of a loop.

### Parallel execution

- Branches run on a **separate bounded executor** (`trigrid-parallel-*`), never
  the action executor — branch threads block on action futures, so sharing the
  pool could deadlock.
- Each branch gets a forked `ExecutionContext` (deep copy); node outputs and
  variables merge back into the parent context at the parallel node, in branch
  order. Steps carry `branch_key` (`<parallelNode>:branch-<i>`).
- `COLLECT` (default): all branches run to completion; the first failure (branch
  order) then fails the parallel step and the execution (retryable failures keep
  Phase 5 semantics: step-level `RETRYING` + backoff, whole-execution `RETRYING`,
  SUCCESS branches replayed — not re-run — on resume).
- `FAIL_FAST`: first observed failure cancels remaining branch futures.
- Lease renewal happens only on the main thread (concurrent renewal raced the
  `@Version` optimistic lock — found by IT). Cancellation checked before branch
  submission and during collection; deadline checked between nodes as before.

### Loops

`CONTROL_LOOP` is a container, keeping the graph acyclic: `body` edge → body
subgraph, `done` edge → continuation. Per iteration the engine forks the context,
sets `loop.item`/`loop.index`, executes the body scope, merges outputs/variables
back, and accumulates `{index, outputs}` results. Step rows are per iteration via
`invocation_key` (`<loopNode>[i]/`, nested loops append). Operation keys gain the
invocation suffix so the global operation-key unique index holds and HTTP
idempotency stays per iteration.

Limits (`AdvancedWorkflowProperties`, `trigrid.execution.advanced.*`):
`maxLoopIterations` default 100 (config may only lower it; hard cap 1000),
exceeding the effective limit fails non-retryable with `LOOP_LIMIT_EXCEEDED`
before any iteration runs. A non-array source fails with `INVALID_LOOP_SOURCE`.
Cancel/deadline are checked between iterations; the lease is renewed per iteration.

### Variables and transformation

- `variables` is a new context root (resolver + expression validator allow-lists).
- `settings.variables` (new optional map on `WorkflowSettings`) is resolved
  against the trigger/node context at execution start; `ACTION_SET_VARIABLE`
  outputs replay in start-time order on resume, so variables survive retries.
- `ACTION_TRANSFORM` supports template `assignments` plus whitelist operations
  (`UPPERCASE`, `LOWERCASE`, `TRIM`) over resolved sources. Path-only
  expressions are unchanged — no code evaluation anywhere.

### Sub-workflows

`ACTION_SUB_WORKFLOW` is engine-special (like `CONDITION`) to avoid an
`action → engine` dependency cycle:

1. Resolves `input` mapping and `workflowId`; the child workflow must be owned by
   the same owner (validator via `WorkflowOwnershipPort`, runtime re-check via
   owner-scoped runtime lookup → `SUB_WORKFLOW_NOT_FOUND`) and `ACTIVE`
   (→ `SUB_WORKFLOW_NOT_ACTIVE`).
2. Depth = parent depth + 1, capped by `maxSubWorkflowDepth` (default 3) →
   `SUB_WORKFLOW_DEPTH_EXCEEDED`. This runtime cap is the recursion guard
   (validator-time cycle detection over stored definitions is not possible with
   the current `WorkflowValidator.validate(definition, ownerId, full)` signature,
   which has no workflow id).
3. Creates a real child execution (`trigger_type = SUB_WORKFLOW`,
   `parent_execution_id`, `parent_node_id`, `depth`) with deterministic
   idempotency key `sub:{parentExecutionId}:{nodeId}:{invocation}` — parent
   retries reuse the same child row and never re-run a SUCCESS child.
4. Runs the child inline (its own lease claim prevents double-running the
   durable task the poller may also dispatch). Outcomes:
   SUCCESS → step output `{childExecutionId, status, outputs:{<nodeId>: <output>}}`;
   FAILED → parent step fails non-retryable with the child's error code;
   CANCELLED → `SUB_WORKFLOW_CANCELLED`;
   still RETRYING → parent step fails *retryable* (`SUB_WORKFLOW_PENDING`) and
   Phase 5 backoff paces the re-check — no polling/sleeping in the engine.

Recovery: `ACTION_SUB_WORKFLOW` is deliberately **not** in `SAFE_REPLAY_TYPES`
(child side effects unknown mid-crash → `UNCERTAIN_OUTCOME` dead-letter + manual
retry, same contract as email). Pure types (`ACTION_SET_VARIABLE`,
`ACTION_TRANSFORM`, `CONTROL_*`) were added as safe-to-replay.

## Database changes

Flyway `V9__phase6_advanced_workflows.sql` (additive, idempotent) with an
identical manual copy at `docs/sql/phase6_advanced_workflows.sql`:

- `executions`: `parent_execution_id` (FK, partial index), `parent_node_id`, `depth`
- `execution_steps`: `invocation_key` (NOT NULL DEFAULT ''),
  `branch_key` (partial index); the old `UNIQUE(execution_id, node_id)` is
  replaced by `UNIQUE(execution_id, node_id, invocation_key)`

No other schema change was needed: variables/branch state live in existing JSONB
step input/output, and `trigger_type` has no CHECK constraint.

> **Manual setup (required before starting the new backend against Supabase):**
> Hibernate runs with `ddl-auto=validate`, so startup fails until the columns
> exist. Open the Supabase SQL Editor, paste the full contents of
> `docs/sql/phase6_advanced_workflows.sql`, and run it **before** deploying the
> Phase 6 backend. Local Docker/Testcontainers apply V9 via Flyway automatically.
> I did not execute any SQL.

Exact SQL (identical to both files):

```sql
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS parent_execution_id UUID REFERENCES trigrid.executions(id) ON DELETE SET NULL;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS parent_node_id VARCHAR(64);
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS depth INTEGER NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_executions_parent
  ON trigrid.executions (parent_execution_id) WHERE parent_execution_id IS NOT NULL;

ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS invocation_key VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS branch_key VARCHAR(120);

DO $$ BEGIN
  ALTER TABLE trigrid.execution_steps DROP CONSTRAINT uq_execution_steps_exec_node;
EXCEPTION WHEN undefined_object THEN NULL; END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_execution_steps_exec_node_inv
  ON trigrid.execution_steps (execution_id, node_id, invocation_key);

CREATE INDEX IF NOT EXISTS idx_execution_steps_branch
  ON trigrid.execution_steps (execution_id, branch_key) WHERE branch_key IS NOT NULL;
```

## API changes (additive only)

No new endpoints. JSON responses gain fields; existing consumers ignore them:

- `ExecutionStepResponse`: `invocationKey`, `branchKey`
- `ExecutionSummaryResponse` / `ExecutionDetailResponse`: `parentExecutionId`,
  `parentNodeId`, `depth`; `triggerType` may now be `SUB_WORKFLOW`
- Workflow definitions accept the new node types, `body`/`done` source handles,
  `settings.variables`, and the configs described above. Full validation errors
  may include `SUB_WORKFLOW_NOT_OWNED`. `MULTIPLE_INCOMING_EDGES` is still
  reported for every node except `CONTROL_JOIN`.

## Frontend changes

- New node types in the discriminated union, palette (`Advanced` section),
  canvas cards (Loop node has `body`/`done` branch handles; Parallel/Join use
  the standard card), icons, config forms (parallel failure policy, loop
  source/limit, variable assignment rows, transform assignments+operations,
  sub-workflow picker backed by `GET /api/workflows?status=ACTIVE` plus a manual
  UUID field), zod runtime schema, and serializer round-trip.
- `connectionRules`: multiple incoming edges only into `CONTROL_JOIN`; loop
  edges require `body`/`done` (one each); condition handles unchanged.
- Inspector empty state edits workflow-level `settings.variables`.
- Execution detail: step keys include `invocationKey`/`branchKey` (loop
  iterations no longer collide), iteration/branch chips per step, and a
  parent-execution link with depth for child runs.

## Execution examples

Condition merge with variables (payload `{"plan":"pro"}`):

```text
TRIGGER_MANUAL → CONDITION(plan EQUALS pro)
  true  → ACTION_SET_VARIABLE {greeting: "PRO"} ─┐
  false → ACTION_SET_VARIABLE {greeting: "FREE"} ─┴→ CONTROL_JOIN
→ ACTION_TRANSFORM {operations:[UPPERCASE {{variables.greeting}} → upper]}
→ ACTION_LOG "{{nodes.transform_1.output.upper}}"   // logs "PRO", false branch SKIPPED
```

Parallel:

```text
CONTROL_PARALLEL {failurePolicy: COLLECT}
  ├─ branch-0 → ACTION_LOG A ─┐
  └─ branch-1 → ACTION_LOG B ─┴→ CONTROL_JOIN → ACTION_LOG done
```

Loop:

```text
CONTROL_LOOP {source: "{{trigger.body.items}}", maxIterations: 100}
  body → ACTION_LOG "{{loop.item}}"        // one step row per item
  done → ACTION_LOG "count={{nodes.loop_1.output.count}}"
```

Sub-workflow:

```text
ACTION_SUB_WORKFLOW {workflowId: <active child>, input: {name: "{{trigger.body.name}}"}}
→ ACTION_LOG "logged={{nodes.sub_1.output.outputs.log_child.logged}}"
```

## Testing

New tests:

- Backend IT `Phase6AdvancedIT` (Testcontainers): condition merge + variables +
  transform, parallel success + branch keys, parallel COLLECT failure, loop
  iterations/limit, settings variables, sub-workflow + foreign-owner rejection at
  activation, invalid condition. Plus `AdvancedHandlersTest` unit tests.
- Frontend `phase6Advanced.test.ts`: connection rules (join/loop/parallel),
  palette, serializer/schema round-trip incl. settings variables, store variables.

Results at implementation time (Java 21, local Docker for Testcontainers):

- Backend `mvn verify`: **293 unit tests + 69 integration tests, BUILD SUCCESS**
  (includes the 7 new `Phase6AdvancedIT` tests and `AdvancedHandlersTest`).
  One pre-existing Phase 5 poller IT flaked once under full-suite load
  (stuck `PENDING`); it passed alone and on the full re-run unchanged.
- Frontend: `npm run typecheck` clean, `npm test` **281/281 passed** (23 files,
  incl. 7 new Phase 6 tests), `npm run build` succeeds,
  `npm run check:api` passes against the regenerated `frontend/openapi.json`.

No existing test was weakened or skipped; the only test changes were fixes to
the *new* Phase 6 test's own assertions.

## Known limitations

- `ACTION_DELAY` and `ACTION_NOTIFICATION` still have no handlers (pre-existing
  Phase 4/5 gap, unchanged by Phase 6): a delay node fails with
  `ACTION_NOT_SUPPORTED`. Loops/bodies containing them fail the same way.
- Parallel failure mid-branch: with `COLLECT`, a retryable branch failure pauses
  the whole execution into Phase 5 `RETRYING` after all branches settle;
  completed branches are replayed, not re-run, on resume. `FAIL_FAST` interrupts
  branch threads and in-flight action futures best-effort (an already-sent
  external request may still complete — same caveat as action timeouts).
- Sub-workflow output is the child's per-node outputs map (last invocation wins
  per node); there is no explicit "return node" concept in Trigrid definitions.
- Cancelling a parent does not proactively cancel an inline child execution
  (it runs to its own terminal/retry state); the parent observes cancellation
  between nodes. Child executions remain visible via the parent link.
- Validator-time sub-workflow cycle detection is not implemented (see depth cap
  rationale above); depth is enforced at runtime.
- Loop body nodes referencing the loop node's own output see the previous
  iteration's merged outputs for shared upstream nodes; `loop_1` output itself
  is only available after completion on the `done` path.
