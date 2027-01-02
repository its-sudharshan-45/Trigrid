> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Workflow Engine Design

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 06 · Workflow Engine |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |

> **The engine is the product.** The visual editor is only an interface that produces the JSON this document defines.

---

## Table of Contents

1. [Engine Overview](#1-engine-overview)
2. [Workflow Definition (JSON)](#2-workflow-definition-json)
3. [Node Types and Configuration](#3-node-types-and-configuration)
4. [Expressions and Data Passing](#4-expressions-and-data-passing)
5. [Workflow Validation](#5-workflow-validation)
6. [Trigger Execution](#6-trigger-execution)
7. [Execution Model and Node Processing](#7-execution-model-and-node-processing)
8. [Condition Evaluation and Branching](#8-condition-evaluation-and-branching)
9. [Execution State Machine](#9-execution-state-machine)
10. [Retry Mechanism](#10-retry-mechanism)
11. [Idempotency](#11-idempotency)
12. [Scheduling](#12-scheduling)
13. [Delays and Waiting Steps](#13-delays-and-waiting-steps)
14. [Crash Recovery and Leases](#14-crash-recovery-and-leases)
15. [Manual Retry and Cancellation](#15-manual-retry-and-cancellation)
16. [Core Classes and Pseudocode](#16-core-classes-and-pseudocode)
17. [Worked Example](#17-worked-example)
18. [Engine Limits](#18-engine-limits)

---

## 1. Engine Overview

```mermaid
flowchart LR
    TR[Trigger event] --> TS[TriggerService<br/>validate, dedupe]
    TS --> EX[(Execution<br/>PENDING)]
    EX --> Q[[Job queue]]
    Q --> WK[Worker]
    WK --> EE[ExecutionEngine]
    EE --> NP[Node processor]
    NP --> CE[ConditionEvaluator]
    NP --> AH[ActionHandlers]
    NP --> RM[RetryManager]
    EE --> ST[(Steps and logs)]
```

**Engine responsibilities**

| Responsibility | Component |
|---|---|
| Parse and validate definitions | `WorkflowValidator` |
| Turn a trigger into an execution | `TriggerService` |
| Walk the graph and run nodes | `ExecutionEngine` |
| Resolve `{{ }}` expressions | `ExpressionResolver` |
| Evaluate conditions | `ConditionEvaluator` |
| Run side effects | `ActionHandler` implementations |
| Decide and schedule retries | `RetryManager` |
| Enforce legal status changes | `ExecutionStateMachine` |
| Recover interrupted work | `RecoverySweeper` |

---

## 2. Workflow Definition (JSON)

A **definition** is the complete, versioned description of a workflow. It is stored in `workflow_versions.definition` (JSONB) and is shaped to be directly compatible with React Flow (`nodes` and `edges`).

### 2.1 Structure

```json
{
  "schemaVersion": 1,
  "settings": {
    "timeoutSeconds": 300,
    "retryPolicy": {
      "maxRetries": 3,
      "initialDelayMs": 5000,
      "multiplier": 2.0,
      "maxDelayMs": 60000,
      "jitter": 0.1
    }
  },
  "nodes": [ ],
  "edges": [ ]
}
```

| Field | Type | Description |
|---|---|---|
| `schemaVersion` | integer | Format version; allows migrating old definitions |
| `settings.timeoutSeconds` | integer | Maximum total run time (default 300, max 900) |
| `settings.retryPolicy` | object | Default retry behavior for all actions |
| `nodes` | array | Trigger, condition, and action nodes |
| `edges` | array | Directed connections between nodes |

### 2.2 Node Object

```json
{
  "id": "email_1",
  "type": "ACTION_SEND_EMAIL",
  "position": { "x": 580, "y": 60 },
  "data": {
    "label": "Welcome email",
    "config": { },
    "retry": { "maxRetries": 5 }
  }
}
```

| Field | Description |
|---|---|
| `id` | Unique within the definition: `[a-zA-Z0-9_-]{1,64}` |
| `type` | One of the node types in [Section 3](#3-node-types-and-configuration) |
| `position` | Canvas coordinates (ignored by the engine) |
| `data.label` | Display name |
| `data.config` | Type-specific configuration |
| `data.retry` | *(Optional)* Overrides workflow-level retry settings for this node |

### 2.3 Edge Object

```json
{ "id": "e2", "source": "cond_1", "sourceHandle": "true", "target": "email_1" }
```

| Field | Description |
|---|---|
| `source` / `target` | Node IDs |
| `sourceHandle` | Required only on condition nodes: `"true"` or `"false"` |

### 2.4 Full Example: Customer Onboarding

```json
{
  "schemaVersion": 1,
  "settings": {
    "timeoutSeconds": 300,
    "retryPolicy": { "maxRetries": 3, "initialDelayMs": 5000, "multiplier": 2.0, "maxDelayMs": 60000, "jitter": 0.1 }
  },
  "nodes": [
    { "id": "trigger_1", "type": "TRIGGER_WEBHOOK",
      "position": { "x": 60, "y": 140 }, "data": { "label": "New customer", "config": {} } },

    { "id": "cond_1", "type": "CONDITION",
      "position": { "x": 300, "y": 140 },
      "data": { "label": "Has email?", "config": {
        "logic": "AND",
        "rules": [ { "left": "{{trigger.body.email}}", "operator": "IS_NOT_EMPTY" } ] } } },

    { "id": "email_1", "type": "ACTION_SEND_EMAIL",
      "position": { "x": 560, "y": 60 },
      "data": { "label": "Welcome email", "config": {
        "integrationId": "7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33",
        "to": "{{trigger.body.email}}",
        "subject": "Welcome, {{trigger.body.name}}!",
        "body": "Thanks for joining Trigrid." } } },

    { "id": "db_1", "type": "ACTION_DATABASE",
      "position": { "x": 820, "y": 60 },
      "data": { "label": "Save customer", "config": {
        "operation": "UPSERT", "collection": "customers",
        "key": "{{trigger.body.email}}",
        "fields": { "name": "{{trigger.body.name}}", "emailStatus": "{{nodes.email_1.output.status}}" } } } },

    { "id": "log_1", "type": "ACTION_LOG",
      "position": { "x": 560, "y": 240 },
      "data": { "label": "Log invalid", "config": { "level": "WARN", "message": "Customer payload had no email" } } }
  ],
  "edges": [
    { "id": "e1", "source": "trigger_1", "target": "cond_1" },
    { "id": "e2", "source": "cond_1", "sourceHandle": "true",  "target": "email_1" },
    { "id": "e3", "source": "email_1", "target": "db_1" },
    { "id": "e4", "source": "cond_1", "sourceHandle": "false", "target": "log_1" }
  ]
}
```

### 2.5 TypeScript Types (Frontend)

The editor models the definition as a typed, discriminated union so each node's config is checked at compile time and `switch` statements over `type` are exhaustive.

```ts
export type RetryPolicy = {
  maxRetries: number; initialDelayMs: number;
  multiplier: number; maxDelayMs: number; jitter: number;
};

type NodeBase<T extends string, C> = {
  id: string;
  type: T;
  position: { x: number; y: number };
  data: { label: string; config: C; retry?: Partial<RetryPolicy> };
};

export type WorkflowNode =
  | NodeBase<'TRIGGER_WEBHOOK', { requireSignature?: boolean }>
  | NodeBase<'TRIGGER_MANUAL', Record<string, never>>
  | NodeBase<'TRIGGER_SCHEDULE', { cron?: string; intervalSeconds?: number; timezone?: string }>
  | NodeBase<'CONDITION', { logic: 'AND' | 'OR'; rules: ConditionRule[] }>
  | NodeBase<'ACTION_SEND_EMAIL', SendEmailConfig>
  | NodeBase<'ACTION_HTTP_REQUEST', HttpRequestConfig>
  | NodeBase<'ACTION_DATABASE', DatabaseActionConfig>
  | NodeBase<'ACTION_LOG', { message: string; level?: 'DEBUG' | 'INFO' | 'WARN' | 'ERROR' }>;
  // ...remaining node types follow the same pattern

export type WorkflowEdge = {
  id: string; source: string; target: string; sourceHandle?: 'true' | 'false';
};

export type WorkflowDefinition = {
  schemaVersion: 1;
  settings: { timeoutSeconds: number; retryPolicy: RetryPolicy };
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
};
```

These types come from the generated OpenAPI types where possible. A zod schema validates any definition **loaded at runtime** (from the API or an AI draft) before it reaches the canvas. The backend `WorkflowValidator` remains the single source of truth.

---

## 3. Node Types and Configuration

### 3.1 Triggers

| Type | Config | Starts when |
|---|---|---|
| `TRIGGER_WEBHOOK` | `{}` (optional `requireSignature: true`) | An HTTP request reaches the workflow's webhook URL |
| `TRIGGER_MANUAL` | `{}` | A user presses **Run** |
| `TRIGGER_SCHEDULE` | `{ "cron": "0 0 9 * * *", "timezone": "Asia/Kolkata" }` or `{ "intervalSeconds": 900 }` | The schedule is due |
| `TRIGGER_APP_EVENT` | `{ "eventName": "USER_REGISTERED" }` | The named internal event is published |

**Trigger output (available as `trigger`):**

| Trigger | Available fields |
|---|---|
| Webhook | `trigger.body`, `trigger.headers` (allow-listed), `trigger.eventId`, `trigger.receivedAt` |
| Manual | `trigger.body` (from the run payload), `trigger.userId` |
| Schedule | `trigger.scheduledFor`, `trigger.firedAt` |
| App event | `trigger.event`, `trigger.payload` |

### 3.2 Condition

```json
{
  "logic": "AND",
  "rules": [
    { "left": "{{nodes.http_1.output.status}}", "operator": "EQUALS", "right": 200 },
    { "left": "{{trigger.body.plan}}", "operator": "CONTAINS", "right": "pro" }
  ]
}
```

| Operator | Meaning | `right` required |
|---|---|:---:|
| `EQUALS` | Values are equal (type-aware) | ✅ |
| `NOT_EQUALS` | Values differ | ✅ |
| `GREATER_THAN` | Numeric or date comparison | ✅ |
| `LESS_THAN` | Numeric or date comparison | ✅ |
| `CONTAINS` | String contains substring, or array contains element | ✅ |
| `IS_EMPTY` | Null, missing, empty string, empty array/object | ❌ |
| `IS_NOT_EMPTY` | Inverse of `IS_EMPTY` | ❌ |

### 3.3 Actions

| Type | Key config | Output |
|---|---|---|
| `ACTION_SEND_EMAIL` | `integrationId`, `to`, `subject`, `body`, optional `cc` | `{ "status": "SENT", "messageId": "..." }` |
| `ACTION_HTTP_REQUEST` | `method`, `url`, `headers`, `query`, `body`, optional `integrationId`, `timeoutMs` | `{ "status": 200, "headers": {}, "body": {} }` |
| `ACTION_DATABASE` | `operation` (`READ`/`UPSERT`/`DELETE`), `collection`, `key`, `fields` (for `UPSERT`) | `{ "affected": 1, "record": {} }` |
| `ACTION_NOTIFICATION` | `title`, `message` | `{ "notificationId": "..." }` |
| `ACTION_DELAY` | `durationSeconds` (1 to 3600) | `{ "resumedAt": "..." }` |
| `ACTION_LOG` | `message`, optional `level` | `{ "logged": true }` |

> **Safety rule:** an action performs only what its handler defines. There is no "run script" node and no way to execute arbitrary code.

---

## 4. Expressions and Data Passing

### 4.1 Syntax

Expressions are written as `{{ path }}` inside any string value of a node's config.

```
{{trigger.body.email}}
{{nodes.http_1.output.body.items[0].id}}
{{execution.id}}
{{now}}
```

### 4.2 Execution Context

The engine builds a **context** object and updates it after every node.

```json
{
  "trigger":   { "body": { "email": "ravi@example.com" }, "eventId": "signup-1042" },
  "nodes": {
    "cond_1":  { "output": { "result": true, "branch": "true" } },
    "email_1": { "output": { "status": "SENT", "messageId": "<abc@smtp>" } }
  },
  "execution": { "id": "0c3f5e0e-...", "workflowId": "a1f0d9b2-...", "startedAt": "..." },
  "now": "2026-12-07T09:30:01Z"
}
```

### 4.3 Resolution Rules

| Rule | Behavior |
|---|---|
| Whole-value expression | `"{{trigger.body.age}}"` keeps its **original type** (number stays number) |
| Embedded expression | `"Hi {{trigger.body.name}}"` produces a **string** |
| Missing path | Resolves to `null`; strict mode (configurable) fails the node with `EXPRESSION_UNRESOLVED` |
| Nested access | Dot notation and `[index]` supported |
| No functions or logic | Expressions are **path lookups only**. No arithmetic, no method calls, no code evaluation |
| Escaping | Use `\{{` for a literal `{{` |
| Safety | Output size limited; results are never interpreted again (no recursive expansion) |

> **Why not SpEL, JavaScript, or Groovy?** They can execute arbitrary code. A path-only resolver removes that whole class of vulnerabilities (NFR-SEC-07).

### 4.4 Rebuilding Context

The context is reconstructed from `executions.trigger_payload` plus the `output` of completed rows in `execution_steps`. This makes resuming after a delay, retry, or crash straightforward.

---

## 5. Workflow Validation

`WorkflowValidator` runs on save (light checks) and on **activation / manual run / AI draft** (full checks). It collects **all** errors, not just the first.

### 5.1 Checks

| Code | Check |
|---|---|
| `UNKNOWN_NODE_TYPE` | Every node type is supported |
| `NO_TRIGGER` / `MULTIPLE_TRIGGERS` | Exactly one trigger node |
| `INVALID_CONFIG` / `MISSING_FIELD` | Each node's config passes its handler's `validate()` |
| `INVALID_EDGE` | Edges reference existing nodes; no self-loops |
| `CYCLE_DETECTED` | Graph is acyclic (DFS or Kahn's algorithm) |
| `UNREACHABLE_NODE` | Every node is reachable from the trigger |
| `MULTIPLE_INCOMING_EDGES` | MVP: each non-trigger node has exactly one incoming edge |
| `INVALID_EDGE` (handle) | Condition nodes have only `true`/`false` outputs; other nodes use none |
| `INVALID_EXPRESSION` | `{{ }}` syntax is well formed; referenced node IDs exist and are **upstream** of the referencing node |
| `INTEGRATION_NOT_OWNED` | Referenced integrations belong to the workflow owner |
| Limits | Node count, edge count, and definition size within limits |

### 5.2 Output

```json
{
  "valid": false,
  "errors": [
    { "nodeId": "email_1", "code": "MISSING_FIELD", "message": "'to' is required" },
    { "nodeId": "log_2",   "code": "UNREACHABLE_NODE", "message": "Node is not connected to the trigger" }
  ]
}
```

---

## 6. Trigger Execution

All trigger types call one method.

```java
ExecutionCreationResult TriggerService.fire(TriggerRequest request);
// request: workflowId, triggerType, payload, idempotencyKey, userId?
```

### 6.1 Steps

```mermaid
flowchart TD
    A[Receive trigger request] --> B{Trigger allowed and<br/>version resolved?}
    B -- no --> X[Reject 404 / 409 / 422]
    B -- yes --> C{Idempotency key<br/>available?}
    C -- no --> F
    C -- yes --> D{Redis SETNX<br/>key already set?}
    D -- yes --> E[Return existing execution<br/>duplicate = true]
    D -- no --> F[INSERT execution PENDING<br/>unique constraint guard]
    F --> G{Insert conflict?}
    G -- yes --> E
    G -- no --> H[Publish ExecutionRequested]
    H --> I[Return 202 + executionId]
```

### 6.2 Idempotency Key by Trigger

| Trigger | Key |
|---|---|
| Webhook | `X-Trigrid-Event-Id` header **if sent**. With no event ID there is no key and the request is **never deduplicated** (two identical payloads are two legitimate events). Opt-in *(ADV)*: `dedupeIdenticalBodiesSeconds` in the trigger config (default off, max 300) |
| Manual | None by default (each click is a new run); UI can send a client-generated key to guard double-clicks |
| Schedule | `schedule:{triggerId}:{scheduledForEpochSeconds}` |
| App event | `event:{eventName}:{eventId}` |

### 6.3 Trigger Eligibility Rules

| Trigger | Workflow status required | Version executed | Notes |
|---|---|---|---|
| Webhook | `ACTIVE` | Active version | Otherwise `409 WORKFLOW_NOT_ACTIVE`; no execution created |
| Schedule | `ACTIVE` | Active version | Trigger is disabled while the workflow is not active |
| App event | `ACTIVE` | Active version | Only subscribed, active workflows are matched |
| **Manual** | Any non-deleted status (`DRAFT`, `ACTIVE`, `INACTIVE`) | **Latest saved version** (optional `version` override) | Requires full validation (`422` if invalid). Does **not** activate the workflow. Actions are real. Recorded as `MANUAL` |
| Manual retry | n/a (source execution must be `FAILED`) | Same version as the original execution | See [§15](#15-manual-retry-and-cancellation) |

> **Why manual runs ignore status:** it lets users test a workflow before activating it, which is the normal build, test, activate flow.

---

## 7. Execution Model and Node Processing

### 7.1 Graph Traversal

Because the MVP graph is a **tree** (each node has one parent), execution is a depth-first or breadth-first traversal from the trigger. Fan-out (one node with several outgoing edges) runs children **sequentially in edge order**.

```mermaid
flowchart TD
    T([Trigger]) --> C{Condition}
    C -- true --> A1[Email]
    A1 --> A2[Database]
    C -- false --> A3[Log]
```

### 7.2 Algorithm

```
run(execution):
    definition = load(execution.workflowVersion)
    context    = rebuildContext(execution)
    queue      = readyNodes(definition, execution)         # trigger's children, or resume point

    while queue not empty:
        if deadlineExceeded(execution):  fail(EXECUTION_TIMEOUT); return
        if cancelRequested(execution):   mark CANCELLED;          return

        node = queue.pop()
        step = stepFor(execution, node)                          # create or load row

        if step already SUCCESS or SKIPPED:   queue.addAll(next(node, step)); continue

        outcome = processNode(node, step, context)

        switch outcome:
          SUCCESS  -> store output in context; queue.addAll(next(node, step))
          SKIPPED  -> mark descendants SKIPPED
          WAITING  -> persist resume_at; release worker; return          # delay
          RETRY    -> status RETRYING; persist resume_at; enqueueDelayed; return
          FAILED   -> mark execution FAILED; return

    mark execution SUCCESS
```

### 7.3 Processing One Node

```
processNode(node, step, context):
    markStep(RUNNING, attempt+1)           # short transaction, committed
    input = resolveExpressions(node.config, context)   # secrets masked in stored copy
    try:
        handler = registry.get(node.type)
        result  = handler.execute(input, context)      # may call SMTP / HTTP
        saveStep(SUCCESS, output=result)
        return SUCCESS
    catch RetryableActionException e:
        return retryManager.decide(node, step, e)      # RETRY or FAILED
    catch NonRetryableActionException e:
        saveStep(FAILED, e)
        return FAILED
    catch Exception e:                                  # unexpected bug
        saveStep(FAILED, INTERNAL_ERROR)
        return FAILED
```

> **Transaction rule:** commit the step as `RUNNING` **before** the external call, then use a fresh transaction to record the result. Never hold a transaction open across SMTP or HTTP.

### 7.4 Node Outcomes

| Outcome | Step status | Execution status |
|---|---|---|
| Completed | `SUCCESS` | stays `RUNNING` |
| Not on the chosen branch | `SKIPPED` | stays `RUNNING` |
| Delay pending | `WAITING` | stays `RUNNING` |
| Failed with retries left | `RETRYING` | `RETRYING` |
| Failed, no retries left or non-retryable | `FAILED` | `FAILED` |
| All nodes done | n/a | `SUCCESS` |

---

## 8. Condition Evaluation and Branching

### 8.1 Evaluation

```
evaluate(rules, logic, context):
    results = for each rule:
        left  = resolve(rule.left)
        right = resolve(rule.right)
        apply(rule.operator, left, right)
    return logic == AND ? all(results) : any(results)
```

### 8.2 Type-Aware Comparison

| Case | Behavior |
|---|---|
| number vs number | Numeric comparison |
| numeric string vs number | Parse the string to a number, then compare (`"10" == 10` is true) |
| string vs string | Case-sensitive by default |
| boolean | Compare as booleans; `"true"` string is **not** equal to boolean `true` unless coerced explicitly |
| `GREATER_THAN` / `LESS_THAN` on non-comparable types | Condition fails with a non-retryable `CONDITION_TYPE_ERROR` |
| `null` | Equals only `null`; `IS_EMPTY` is true |
| dates | ISO-8601 strings compared chronologically when both parse as dates |

### 8.3 Branching

1. Evaluate rules and store `output = { "result": true|false, "branch": "true"|"false" }`.
2. Follow edges whose `sourceHandle` equals the chosen branch.
3. Mark every node reachable **only** through the other branch as `SKIPPED` (so history shows them clearly).

```mermaid
flowchart LR
    C{Payment status<br/>EQUALS SUCCESS} -- true --> M[Send confirmation]
    C -- false --> N[Notify admin]
```

---

## 9. Execution State Machine

### 9.1 Diagram

```mermaid
stateDiagram-v2
    [*] --> PENDING : trigger accepted
    PENDING --> RUNNING : worker picks up
    PENDING --> CANCELLED : user cancels
    RUNNING --> SUCCESS : all nodes done
    RUNNING --> RETRYING : retryable failure, retries left
    RUNNING --> FAILED : non-retryable or timeout or retries exhausted
    RUNNING --> CANCELLED : user cancels
    RETRYING --> RUNNING : retry time reached
    RETRYING --> FAILED : timeout or retry limit reached
    RETRYING --> CANCELLED : user cancels
    SUCCESS --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

### 9.2 Allowed Transitions

| From \ To | PENDING | RUNNING | RETRYING | SUCCESS | FAILED | CANCELLED |
|---|:---:|:---:|:---:|:---:|:---:|:---:|
| **PENDING** | n/a | ✅ | ❌ | ❌ | ❌ | ✅ |
| **RUNNING** | ❌ | n/a | ✅ | ✅ | ✅ | ✅ |
| **RETRYING** | ❌ | ✅ | n/a | ❌ | ✅ | ✅ |
| **SUCCESS** | ❌ | ❌ | ❌ | n/a | ❌ | ❌ |
| **FAILED** | ❌ | ❌ | ❌ | ❌ | n/a | ❌ |
| **CANCELLED** | ❌ | ❌ | ❌ | ❌ | ❌ | n/a |

**Terminal statuses:** `SUCCESS`, `FAILED`, `CANCELLED`. A terminal execution never changes. A manual retry creates a **new** execution.

### 9.3 Required Paths

```
PENDING → RUNNING → SUCCESS
PENDING → RUNNING → RETRYING → RUNNING → SUCCESS
PENDING → RUNNING → RETRYING → FAILED
PENDING → CANCELLED
```

### 9.4 Enforcement

```java
public final class ExecutionStateMachine {
    private static final Map<ExecutionStatus, Set<ExecutionStatus>> ALLOWED = Map.of(
        PENDING,   Set.of(RUNNING, CANCELLED),
        RUNNING,   Set.of(RETRYING, SUCCESS, FAILED, CANCELLED),
        RETRYING,  Set.of(RUNNING, FAILED, CANCELLED),
        SUCCESS,   Set.of(), FAILED, Set.of(), CANCELLED, Set.of()
    );

    public static void assertTransition(ExecutionStatus from, ExecutionStatus to) {
        if (!ALLOWED.getOrDefault(from, Set.of()).contains(to)) {
            throw new InvalidStateTransitionException(from, to);
        }
    }
}
```

All status changes go through **one** service method that calls `assertTransition`, updates the row with optimistic locking, and writes a log line.

---

## 10. Retry Mechanism

### 10.1 Default Policy

| Setting | Default | Notes |
|---|---|---|
| `maxRetries` | 3 | Retries after the first attempt (up to 4 attempts in total) |
| `initialDelayMs` | 5000 | |
| `multiplier` | 2.0 | |
| `maxDelayMs` | 60000 | Cap |
| `jitter` | 0.1 | ±10% randomization to avoid retry storms |

### 10.2 Exponential Backoff Formula

```
delay(n) = min(maxDelayMs, initialDelayMs × multiplier^(n−1)) × (1 ± jitter)
```

| Retry # | Base delay |
|---|---|
| 1 | 5 s |
| 2 | 10 s |
| 3 | 20 s |

### 10.3 What Is Retryable

| Retryable | Non-retryable |
|---|---|
| Network I/O errors, connection refused/reset | HTTP `400`, `401`, `403`, `404`, `422` |
| Timeouts (connect or read) | Missing or invalid configuration |
| HTTP `408`, `425`, `429`, `500`, `502`, `503`, `504` | Destination blocked by SSRF guard (`DESTINATION_BLOCKED`) |
| SMTP temporary failures (4xx codes) | Missing integration or credential |
| Temporary database lock or deadlock | SMTP permanent failures (5xx), such as invalid recipient |
| | Expression errors in strict mode, condition type errors |

For `429` (and `503`) responses with a `Retry-After` header, use that value (bounded by `maxDelayMs`).

### 10.4 Retry Flow

```mermaid
sequenceDiagram
    participant EN as Engine
    participant RM as RetryManager
    participant DB as PostgreSQL
    participant Q as Job queue

    EN->>RM: decide(node, step, RetryableException)
    alt attempts < maxRetries + 1
        RM->>DB: step RETRYING, resume_at = now + delay, execution RETRYING
        RM->>Q: enqueueDelayed(executionId, resume_at)
        Note over EN: worker returns, no thread blocked
        Q-->>EN: deliver at resume_at
        EN->>DB: execution RUNNING, step RUNNING (attempt + 1)
    else retries exhausted
        RM->>DB: step FAILED, execution FAILED (error stored)
    end
```

### 10.5 Rules

1. **Never `Thread.sleep` for backoff.** Persist `resume_at` and release the worker.
2. Retry **only the failed node**; earlier successful steps are never repeated.
3. Each attempt writes a log line (`WARN`: attempt number, error, next delay).
4. Retries honor the overall `timeoutSeconds` deadline; if the deadline passes, the execution fails with `EXECUTION_TIMEOUT`.
5. A node-level `data.retry` overrides the workflow default.

---

## 11. Idempotency

Goal: **at-least-once delivery with idempotent effects.** Exactly-once is guaranteed only for *execution creation*; for external effects it depends on the target (see [§11.4](#114-guarantee-levels)).

### 11.1 Execution-Level (Duplicate Triggers)

```mermaid
flowchart LR
    E[Event with ID] --> R{Redis SETNX<br/>idem:wf:event}
    R -- new --> D{DB unique<br/>workflow_id + key}
    R -- exists --> DUP[Return existing execution]
    D -- inserted --> OK[New execution]
    D -- conflict --> DUP
```

- Redis gives a fast path.
- The **database unique constraint is the final authority**, so correctness never depends on Redis.
- Idempotency records live as long as the execution rows (and the Redis key TTL covers the common duplicate window of 24 h).

### 11.2 Action-Level (Retried Side Effects)

Each step has a stable **operation key**: `executionId:nodeId`. It does **not** change between attempts.

| Action | How the operation key is used |
|---|---|
| HTTP Request | Sent as header `Idempotency-Key: <operationKey>` so APIs that support it dedupe the call |
| Send Email | Before sending, check whether this step already recorded a `messageId`; if the failure happened *after* the provider accepted the message, the stored output prevents a second send. Documented limitation: SMTP offers no true exactly-once guarantee |
| Database UPSERT | Naturally idempotent via the `key` field (upsert semantics) |
| Notification | Unique `(execution_id, node_id)` rule prevents duplicates |

> **Honest limitation:** "exactly-once" for external systems is only as strong as what they support. Trigrid minimizes duplicates and documents the remaining edge cases.

### 11.3 Consumer Idempotency

A worker receiving a message must first check state:

```
on message(executionId):
    lock = redis.tryLock("lock:execution:" + executionId, lease)
    if not lock: return
    execution = load(executionId)
    if execution.status is terminal: ack and return
    run(execution)
```

### 11.4 Guarantee Levels

| Layer | Guarantee | Mechanism |
|---|---|---|
| Execution creation, event ID provided | **Exactly once** | DB unique constraint on `(workflow_id, idempotency_key)` |
| Execution creation, no event ID | Not deduplicated (by design) | Every request is a distinct event |
| Step execution | **At-least-once** (a step can run again after a crash or a lost response) | Leases, recovery sweeper, retries |
| Database `UPSERT` | Effectively exactly-once | Unique `(owner_id, collection, record_key)` |
| HTTP Request | Exactly-once **only if** the target honors `Idempotency-Key`; otherwise at-least-once | Stable `Idempotency-Key: executionId:nodeId` header |
| Send Email | **At-least-once in rare failure windows.** If the SMTP server accepts a message but the connection fails before Trigrid records the result, a retry can send a second email | Stored `messageId` narrows the window but cannot close it |
| Notification | Exactly once | Unique `(execution_id, node_id)` |

> **Honesty rule:** the README, UI, and resume must say "idempotent execution creation and retry-safe steps," never "exactly-once delivery." SMTP and arbitrary HTTP APIs cannot provide that guarantee.

---

## 12. Scheduling

### 12.1 Mechanism

A scheduler component runs every **30 seconds** (`@Scheduled`):

```
tick():
    begin transaction
    triggers = SELECT ... FROM workflow_triggers
               WHERE enabled AND type = 'SCHEDULE' AND next_fire_at <= now()
               ORDER BY next_fire_at LIMIT 50
               FOR UPDATE SKIP LOCKED
    for each trigger:
        scheduledFor = trigger.next_fire_at
        fire(trigger, idempotencyKey = "schedule:{id}:{epoch(scheduledFor)}")
        trigger.next_fire_at = computeNext(trigger, after = max(now, scheduledFor))
        trigger.last_fired_at = now
    commit
```

### 12.2 Properties

| Property | How it is achieved |
|---|---|
| Multi-instance safety | `FOR UPDATE SKIP LOCKED`; each trigger is claimed by exactly one instance |
| No double fire after crash | The idempotency key includes the scheduled time |
| Time zones | Cron evaluated in the trigger's IANA zone (use Spring's `CronExpression`) |
| Missed runs (downtime) | Default policy: **fire once** for the missed window and skip to the next future slot (avoids a flood) |
| Minimum interval | 60 seconds |
| Activation | Sets `enabled = true` and computes the first `next_fire_at`; deactivation sets `enabled = false` |

---

## 13. Delays and Waiting Steps

The `ACTION_DELAY` node must **not block a thread**.

```
processDelay(step):
    step.status = WAITING
    step.resume_at = now + durationSeconds
    queue.enqueueDelayed(executionId, step.resume_at)
    return WAITING            # worker releases the execution

on resume:
    step.status = SUCCESS; continue with next nodes
```

Delayed delivery options:

| Option | Notes |
|---|---|
| MVP (in-process) | Scheduled executor plus recovery sweeper reading `resume_at` |
| Kafka | Publish to a retry topic and have the consumer hold messages until `resume_at`, or use the sweeper pattern with the database as the source of truth |

> The database `resume_at` column is the **source of truth**. Queues are only a fast delivery mechanism.

---

## 14. Crash Recovery and Leases

Workers can crash mid-execution. Trigrid uses **leases**.

| Mechanism | Details |
|---|---|
| Lease | When a worker starts an execution it sets `locked_by` and `lease_expires_at = now + 60s`, renewing every 20 s while running |
| Redis lock | Short-lived coordination to avoid duplicate pickup |
| Recovery sweeper | Runs every 60 s (see the query in [04_DATABASE_DESIGN.md](04_DATABASE_DESIGN.md)) |

**Sweeper rules**

| Found | Action |
|---|---|
| `PENDING` older than 2 min, not queued | Re-enqueue |
| `RETRYING` or `WAITING` with `resume_at` passed | Re-enqueue |
| `RUNNING` with expired lease | Mark the in-flight step for re-attempt (counts as one attempt), set execution `RETRYING`, re-enqueue |
| Past `timeoutSeconds` | Fail with `EXECUTION_TIMEOUT` |

Because steps are persisted and actions use operation keys, resuming does not repeat completed work.

---

## 15. Manual Retry and Cancellation

### 15.1 Manual Retry

Allowed on `FAILED` executions.

1. Create a **new** execution (`trigger_type = RETRY`, `retry_of_execution_id = original`).
2. Copy `trigger_payload` from the original.
3. Copy `SUCCESS` steps (including their `output`) so they are **not re-run**.
4. Re-run from the failed node onward using the **same workflow version**.

### 15.2 Cancellation

- `PENDING` → `CANCELLED` immediately.
- `RUNNING` or `RETRYING` → sets a cancel flag; the engine checks it **between nodes**, so a node already in flight finishes first. Pending retries and delays are removed.

---

## 16. Core Classes and Pseudocode

### 16.1 Package Layout

```
com.trigrid
├── engine
│   ├── ExecutionEngine.java
│   ├── ExecutionStateMachine.java
│   ├── RetryManager.java
│   ├── RetryPolicy.java
│   ├── RecoverySweeper.java
│   ├── context/ExecutionContext.java
│   ├── expression/ExpressionResolver.java
│   ├── condition/ConditionEvaluator.java
│   └── graph/WorkflowGraph.java
├── action
│   ├── ActionHandler.java
│   ├── ActionHandlerRegistry.java
│   ├── RetryableActionException.java
│   ├── NonRetryableActionException.java
│   └── handlers/ (SendEmailHandler, HttpRequestHandler, ...)
├── trigger
│   ├── TriggerService.java
│   ├── WebhookController.java
│   └── ScheduleTicker.java
└── execution
    ├── Execution.java, ExecutionStep.java, ExecutionLog.java
    └── ExecutionService.java
```

### 16.2 Backoff Calculation

```java
public Duration delayFor(int retryNumber, RetryPolicy p) {
    double base = p.initialDelayMs() * Math.pow(p.multiplier(), retryNumber - 1);
    double capped = Math.min(base, p.maxDelayMs());
    double jitter = 1 + (ThreadLocalRandom.current().nextDouble(-1, 1) * p.jitter());
    return Duration.ofMillis(Math.round(capped * jitter));
}
```

### 16.3 Retry Decision

```java
public Outcome decide(Node node, ExecutionStep step, Exception error) {
    RetryPolicy policy = policyFor(node);
    boolean canRetry = (error instanceof RetryableActionException)
                       && step.getAttempt() <= policy.maxRetries();
    if (!canRetry) {
        return Outcome.failed(error);
    }
    Duration delay = honorRetryAfter(error, delayFor(step.getAttempt(), policy), policy);
    step.scheduleRetry(Instant.now().plus(delay));
    return Outcome.retry(step.getResumeAt());
}
```

### 16.4 Handler Contract

```java
public interface ActionHandler {
    String type();
    void validate(JsonNode config) throws InvalidNodeConfigException;
    ActionResult execute(ActionContext ctx)
        throws RetryableActionException, NonRetryableActionException;
}

public record ActionContext(
    JsonNode resolvedConfig,
    UUID executionId,
    String nodeId,
    String operationKey,      // executionId:nodeId (stable across attempts)
    UUID ownerId,
    Logger executionLogger    // writes to execution_logs with masking
) {}
```

---

## 17. Worked Example

**Scenario:** the onboarding workflow from [Section 2.4](#24-full-example-customer-onboarding) receives a webhook while the SMTP server is briefly down.

| Time | Event |
|---|---|
| 09:30:00.000 | `POST /api/webhooks/{token}` with `{"email":"ravi@example.com","name":"Ravi"}` and `X-Trigrid-Event-Id: signup-1042` |
| 09:30:00.040 | Execution `E1` created `PENDING`; response `202` returned |
| 09:30:00.100 | Worker locks `E1`; status `RUNNING` |
| 09:30:00.110 | `cond_1`: email is not empty → `true`; `log_1` marked `SKIPPED` |
| 09:30:00.120 | `email_1` attempt 1 → SMTP timeout (retryable). Step `RETRYING`, execution `RETRYING`, `resume_at = +5 s` |
| 09:30:05.200 | `email_1` attempt 2 → fails again. `resume_at = +10 s` |
| 09:30:15.500 | `email_1` attempt 3 → success (`messageId` stored) |
| 09:30:15.510 | `db_1` UPSERT succeeds using `{{nodes.email_1.output.status}}` |
| 09:30:15.520 | Execution `SUCCESS`; duration 15.5 s; 3 log lines show the retries |
| 09:30:20.000 | Duplicate webhook with the same event ID → returns `E1` with `duplicate: true`; **no second email** |

---

## 18. Engine Limits

| Limit | Default | Reason |
|---|---|---|
| Nodes per workflow | 100 | Predictable execution cost and UI performance |
| Edges per workflow | 200 | |
| Definition size | 512 KB | Storage and transfer |
| Execution timeout | 300 s (max 900) | Prevent runaway runs |
| Retry attempts per node | 3 retries (max 10) | Prevent retry storms |
| Delay duration | 1 to 3600 s | Bound waiting executions |
| Step input/output stored | 64 KB each (truncated and flagged) | Database growth |
| HTTP action response read | 1 MB | Memory safety |
| HTTP action timeouts | connect 5 s, read 10 s (configurable up to 30 s) | Resource protection |
| Concurrent executions per workflow | 20 | Fairness |
| Concurrent executions per user | 50 | Fairness |
| Webhook payload | 256 KB | Abuse prevention |

---

**Previous:** [← 05 · API Documentation](05_API_DOCUMENTATION.md)  |  **Next:** [07 · Security →](07_SECURITY.md)
