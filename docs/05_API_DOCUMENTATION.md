> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — API Documentation

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 05 · API Documentation |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |
| **Base URL (local)** | `http://localhost:8080/api` |
| **Format** | JSON over HTTPS |

---

## Table of Contents

1. [Conventions](#1-conventions)
2. [Authentication](#2-authentication)
3. [Auth Endpoints](#3-auth-endpoints)
4. [User Endpoints](#4-user-endpoints)
5. [Dashboard Endpoint](#5-dashboard-endpoint)
6. [Workflow Endpoints](#6-workflow-endpoints)
7. [Webhook Endpoint](#7-webhook-endpoint)
8. [Execution Endpoints](#8-execution-endpoints)
9. [Integration Endpoints](#9-integration-endpoints)
10. [AI Endpoint](#10-ai-endpoint)
11. [Status Codes](#11-status-codes)
12. [Error Format and Error Codes](#12-error-format-and-error-codes)
13. [Pagination, Sorting, and Filtering](#13-pagination-sorting-and-filtering)
14. [Validation Rules](#14-validation-rules)
15. [Rate Limits](#15-rate-limits)
16. [Endpoint Summary](#16-endpoint-summary)

---

## 1. Conventions

| Topic | Rule |
|---|---|
| Content type | `Content-Type: application/json; charset=utf-8` |
| IDs | UUID strings |
| Timestamps | ISO-8601 in UTC, e.g. `2026-12-07T09:30:00Z` |
| Field names | `camelCase` |
| Enums | `UPPER_SNAKE_CASE` strings |
| Unknown fields | Ignored on input (do not rely on them) |
| Tracing | Every response includes `X-Request-Id`; send your own to correlate |
| Versioning | URL prefix `/api` for v1; breaking changes will introduce `/api/v2` |

### 1.1 Success Envelope

```json
{
  "success": true,
  "data": { },
  "timestamp": "2026-12-07T09:30:00Z"
}
```

### 1.2 Paginated Success Envelope

```json
{
  "success": true,
  "data": [ ],
  "pagination": {
    "page": 0,
    "size": 20,
    "totalElements": 135,
    "totalPages": 7
  },
  "timestamp": "2026-12-07T09:30:00Z"
}
```

### 1.3 Error Envelope

```json
{
  "success": false,
  "error": {
    "code": "VALIDATION_FAILED",
    "message": "Request validation failed.",
    "details": [
      { "field": "email", "message": "must be a valid email address" }
    ],
    "traceId": "9f1c2b7a4d3e"
  },
  "timestamp": "2026-12-07T09:30:00Z"
}
```

---

## 2. Authentication

- Protected endpoints require a header:

```
Authorization: Bearer <accessToken>
```

- Access tokens are JWTs (default lifetime **30 minutes**).
- Refresh tokens *(Advanced)* are stored in an `HttpOnly; Secure; SameSite=Strict` cookie and exchanged at `POST /api/auth/refresh`.
- **Public endpoints:** register, login, forgot/reset password, refresh, webhooks.

---

## 3. Auth Endpoints

### 3.1 Register

`POST /api/auth/register` · **Public**

**Request**
```json
{
  "email": "asha@example.com",
  "password": "S3cure-Passw0rd!",
  "fullName": "Asha Kumar"
}
```

**Response `201 Created`**
```json
{
  "success": true,
  "data": {
    "id": "5b8e7a1c-4d2f-4e0a-9c1b-2f6f8a9d1e11",
    "email": "asha@example.com",
    "fullName": "Asha Kumar",
    "role": "USER",
    "createdAt": "2026-12-07T09:30:00Z"
  },
  "timestamp": "2026-12-07T09:30:00Z"
}
```

**Errors:** `400 VALIDATION_FAILED`, `409 EMAIL_ALREADY_REGISTERED`

---

### 3.2 Login

`POST /api/auth/login` · **Public**

**Request**
```json
{ "email": "asha@example.com", "password": "S3cure-Passw0rd!" }
```

**Response `200 OK`**
```json
{
  "success": true,
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiIs...",
    "tokenType": "Bearer",
    "expiresIn": 1800,
    "user": {
      "id": "5b8e7a1c-4d2f-4e0a-9c1b-2f6f8a9d1e11",
      "email": "asha@example.com",
      "fullName": "Asha Kumar",
      "role": "USER"
    }
  },
  "timestamp": "2026-12-07T09:31:00Z"
}
```

**Errors:** `401 INVALID_CREDENTIALS` (never reveal whether the email exists), `423 ACCOUNT_LOCKED`, `429 RATE_LIMITED`

---

### 3.3 Current User

`GET /api/auth/me` · **Auth required**

**Response `200 OK`** returns the user object shown in login.

---

### 3.4 Refresh Token *(Advanced)*

`POST /api/auth/refresh` · cookie-based, no body

**Response `200 OK`:** same shape as login `data` (new `accessToken`; refresh cookie rotated).
**Errors:** `401 REFRESH_TOKEN_INVALID`

---

### 3.5 Forgot Password *(Advanced)*

`POST /api/auth/forgot-password` · **Public**

```json
{ "email": "asha@example.com" }
```

**Response `202 Accepted`:** always the same message, whether or not the email exists.

```json
{ "success": true, "data": { "message": "If the account exists, a reset link has been sent." }, "timestamp": "..." }
```

### 3.6 Reset Password *(Advanced)*

`POST /api/auth/reset-password` · **Public**

```json
{ "token": "<token-from-email>", "newPassword": "N3w-Secure-Passw0rd!" }
```

**Response `204 No Content`**
**Errors:** `400 VALIDATION_FAILED`, `400 RESET_TOKEN_INVALID`

---

## 4. User Endpoints

All user endpoints require authentication and always operate on the authenticated user; client-supplied IDs, roles, or email fields are ignored.

### 4.1 Get Current User Profile

`GET /api/users/me` · **Auth required**

**Response `200 OK`:** the authenticated user object (same shape as `GET /api/auth/me`).

### 4.2 Update Profile

`PUT /api/users/me` · **Auth required**

```json
{ "fullName": "Asha K." }
```
**Response `200 OK`:** updated user object.

### 4.3 Change Password

`PUT /api/users/me/password` · **Auth required**

```json
{ "currentPassword": "S3cure-Passw0rd!", "newPassword": "N3w-Secure-Passw0rd!" }
```
**Response `204 No Content`**
**Errors:** `400 CURRENT_PASSWORD_INCORRECT`, `400 VALIDATION_FAILED`

---

## 5. Dashboard Endpoint

### 5.1 Statistics

`GET /api/dashboard/stats?period=7d` · **Auth required**

`period`: `24h`, `7d` (default), `30d`

**Response `200 OK`**
```json
{
  "success": true,
  "data": {
    "workflows": { "total": 12, "active": 8, "inactive": 3, "draft": 1 },
    "executions": {
      "period": "7d",
      "total": 340,
      "success": 322,
      "failed": 15,
      "running": 2,
      "retrying": 1,
      "successRate": 94.7
    },
    "recentExecutions": [
      {
        "id": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10",
        "workflowId": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
        "workflowName": "Customer Onboarding",
        "status": "SUCCESS",
        "triggerType": "WEBHOOK",
        "startedAt": "2026-12-07T09:30:01Z",
        "durationMs": 842
      }
    ]
  },
  "timestamp": "2026-12-07T09:35:00Z"
}
```

---

## 6. Workflow Endpoints

All workflow endpoints require authentication and enforce ownership. Another user's workflow returns `404 WORKFLOW_NOT_FOUND`.

### 6.1 List Workflows

`GET /api/workflows?page=0&size=20&status=ACTIVE&q=onboard&sort=updatedAt,desc`

**Response `200 OK`** (paginated)
```json
{
  "success": true,
  "data": [
    {
      "id": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
      "name": "Customer Onboarding",
      "description": "Welcome email and record creation",
      "status": "ACTIVE",
      "triggerType": "WEBHOOK",
      "latestVersion": 3,
      "lastExecutionStatus": "SUCCESS",
      "updatedAt": "2026-12-06T18:20:00Z"
    }
  ],
  "pagination": { "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 },
  "timestamp": "2026-12-07T09:36:00Z"
}
```

---

### 6.2 Create Workflow

`POST /api/workflows`

**Request**
```json
{
  "name": "Customer Onboarding",
  "description": "Welcome email and record creation",
  "definition": {
    "schemaVersion": 1,
    "settings": {
      "timeoutSeconds": 300,
      "retryPolicy": { "maxRetries": 3, "initialDelayMs": 5000, "multiplier": 2.0, "maxDelayMs": 60000 }
    },
    "nodes": [
      {
        "id": "trigger_1",
        "type": "TRIGGER_WEBHOOK",
        "position": { "x": 80, "y": 120 },
        "data": { "label": "New customer", "config": {} }
      },
      {
        "id": "cond_1",
        "type": "CONDITION",
        "position": { "x": 320, "y": 120 },
        "data": {
          "label": "Has email?",
          "config": {
            "logic": "AND",
            "rules": [ { "left": "{{trigger.body.email}}", "operator": "IS_NOT_EMPTY" } ]
          }
        }
      },
      {
        "id": "email_1",
        "type": "ACTION_SEND_EMAIL",
        "position": { "x": 580, "y": 60 },
        "data": {
          "label": "Welcome email",
          "config": {
            "integrationId": "7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33",
            "to": "{{trigger.body.email}}",
            "subject": "Welcome, {{trigger.body.name}}!",
            "body": "Thanks for joining Trigrid."
          }
        }
      }
    ],
    "edges": [
      { "id": "e1", "source": "trigger_1", "target": "cond_1" },
      { "id": "e2", "source": "cond_1", "sourceHandle": "true", "target": "email_1" }
    ]
  }
}
```

**Response `201 Created`**
```json
{
  "success": true,
  "data": {
    "id": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
    "name": "Customer Onboarding",
    "status": "DRAFT",
    "latestVersion": 1,
    "webhook": {
      "url": "https://api.trigrid.app/api/webhooks/trg_8Zc3...Qp",
      "tokenShownOnce": true
    },
    "createdAt": "2026-12-07T09:40:00Z"
  },
  "timestamp": "2026-12-07T09:40:00Z"
}
```

> A webhook token is returned **only once** (creation or rotation). Only its hash is stored.

**Errors:** `400 VALIDATION_FAILED`, `409 WORKFLOW_NAME_TAKEN`

> Saving a **draft** may contain incomplete graphs. Full structural validation runs on **activation** (`422`). Basic shape errors (unknown node type, malformed JSON) are still `400`.

---

### 6.3 Get Workflow

`GET /api/workflows/{id}`

Returns metadata plus the **active or latest** version's definition.

```json
{
  "success": true,
  "data": {
    "id": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
    "name": "Customer Onboarding",
    "description": "Welcome email and record creation",
    "status": "ACTIVE",
    "latestVersion": 3,
    "activeVersion": 3,
    "definition": { "schemaVersion": 1, "nodes": [], "edges": [] },
    "trigger": { "type": "WEBHOOK", "enabled": true },
    "createdAt": "2026-12-01T10:00:00Z",
    "updatedAt": "2026-12-06T18:20:00Z"
  },
  "timestamp": "..."
}
```

**Errors:** `404 WORKFLOW_NOT_FOUND`

---

### 6.4 Update Workflow

`PUT /api/workflows/{id}`

Creates a **new immutable version**.

**Request**
```json
{
  "name": "Customer Onboarding",
  "description": "Welcome email and record creation",
  "changeNote": "Added empty-email check",
  "baseVersion": 2,
  "definition": { }
}
```

`baseVersion` is the version the client edited; if it is behind the latest, the API returns `409 VERSION_CONFLICT`.

**Response `200 OK`:** workflow summary with the new `latestVersion`.
**Errors:** `400`, `404`, `409 VERSION_CONFLICT`, `409 WORKFLOW_NAME_TAKEN`

> If the workflow is `ACTIVE`, the new version does **not** go live automatically. The user reviews and activates it (or choose "save and activate" in the UI).

---

### 6.5 Delete Workflow

`DELETE /api/workflows/{id}` → `204 No Content` (soft delete; also disables its trigger)

---

### 6.6 Activate / Deactivate

`POST /api/workflows/{id}/activate` · optional body `{ "version": 3 }`

**Response `200 OK`**
```json
{ "success": true, "data": { "id": "...", "status": "ACTIVE", "activeVersion": 3 }, "timestamp": "..." }
```

**Errors:** `404`, `422 WORKFLOW_INVALID`

```json
{
  "success": false,
  "error": {
    "code": "WORKFLOW_INVALID",
    "message": "Workflow definition failed validation.",
    "details": [
      { "nodeId": "email_1", "code": "MISSING_FIELD", "message": "'to' is required" },
      { "nodeId": "log_2", "code": "UNREACHABLE_NODE", "message": "Node is not connected to the trigger" }
    ],
    "traceId": "..."
  },
  "timestamp": "..."
}
```

`POST /api/workflows/{id}/deactivate` → `200 OK` with `status: "INACTIVE"`.

---

### 6.7 Run Workflow Manually

`POST /api/workflows/{id}/run`

**Rules (manual run)**
- Allowed for any non-deleted workflow: `DRAFT`, `ACTIVE`, or `INACTIVE`. Running never activates the workflow or enables its triggers.
- The definition must pass **full validation**; otherwise `422 WORKFLOW_INVALID` and no execution is created.
- Runs the **latest saved version** unless the optional `version` field is sent.
- Actions are **real** (emails are sent, HTTP calls are made). Use a test integration for experiments.
- The execution is recorded with `triggerType: "MANUAL"`.
- Webhook, schedule, and app-event triggers are different: they require `ACTIVE` and use the active version.

**Request** (body optional)
```json
{ "payload": { "body": { "email": "test@example.com", "name": "Test" } } }
```

**Response `202 Accepted`**
```json
{ "success": true, "data": { "executionId": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10", "status": "PENDING" }, "timestamp": "..." }
```

**Errors:** `404`, `422 WORKFLOW_INVALID`

---

### 6.8 Versions

| Endpoint | Description |
|---|---|
| `GET /api/workflows/{id}/versions` | List versions (number, changeNote, createdAt, isActive) |
| `GET /api/workflows/{id}/versions/{n}` | Full definition of version *n* |
| `POST /api/workflows/{id}/versions/{n}/restore` | Create a new version copied from *n* → `201` |

### 6.9 Rotate Webhook Token *(Advanced)*

`POST /api/workflows/{id}/webhook-token/rotate` → `200 OK`

```json
{ "success": true, "data": { "url": "https://api.trigrid.app/api/webhooks/trg_NEW...", "tokenShownOnce": true }, "timestamp": "..." }
```
The previous token stops working immediately.

---

## 7. Webhook Endpoint

### 7.1 Receive Webhook

`POST /api/webhooks/{token}` · **Public (token is the credential)**

**Headers**

| Header | Required | Purpose |
|---|---|---|
| `Content-Type: application/json` | Yes | Payload format |
| `X-Trigrid-Event-Id` | Recommended | Idempotency key. **If absent, the request is not deduplicated** and always creates a new execution |
| `X-Trigrid-Timestamp` | If signing enabled | Unix seconds; must be within ±5 minutes |
| `X-Trigrid-Signature` | If signing enabled | `sha256=<hex>` HMAC of `timestamp + "." + rawBody` |

**Request body:** any JSON up to **256 KB**.

> **Deduplication:** only requests that carry an event ID are deduplicated. Two identical bodies without an event ID are treated as two legitimate events. *(Advanced, opt-in)* A workflow's webhook config may set `dedupeIdenticalBodiesSeconds` (default off, max 300) to also merge identical bodies received within that window.
```json
{ "email": "ravi@example.com", "name": "Ravi" }
```

**Response `202 Accepted`**
```json
{ "success": true, "data": { "executionId": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10", "status": "PENDING", "duplicate": false }, "timestamp": "..." }
```

**Duplicate event (same event ID sent before) → `200 OK`**
```json
{ "success": true, "data": { "executionId": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10", "status": "SUCCESS", "duplicate": true }, "timestamp": "..." }
```

**Errors**

| Status | Code | When |
|---|---|---|
| `401` | `WEBHOOK_SIGNATURE_INVALID` | Signature required and wrong or timestamp stale |
| `404` | `WEBHOOK_NOT_FOUND` | Unknown or rotated token |
| `409` | `WORKFLOW_NOT_ACTIVE` | Workflow is inactive |
| `413` | `PAYLOAD_TOO_LARGE` | Body exceeds 256 KB |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | Not JSON |
| `429` | `RATE_LIMITED` | Too many requests for this token |

**cURL example**
```bash
curl -X POST "http://localhost:8080/api/webhooks/trg_8Zc3...Qp" \
  -H "Content-Type: application/json" \
  -H "X-Trigrid-Event-Id: signup-1042" \
  -d '{"email":"ravi@example.com","name":"Ravi"}'
```

---

## 8. Execution Endpoints

### 8.1 List Executions

`GET /api/executions?workflowId=...&status=FAILED&from=2026-12-01T00:00:00Z&to=2026-12-07T23:59:59Z&page=0&size=20`

```json
{
  "success": true,
  "data": [
    {
      "id": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10",
      "workflowId": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
      "workflowName": "Customer Onboarding",
      "workflowVersion": 3,
      "status": "FAILED",
      "triggerType": "WEBHOOK",
      "failedNodeId": "email_1",
      "errorCode": "SMTP_UNAVAILABLE",
      "startedAt": "2026-12-07T09:30:01Z",
      "finishedAt": "2026-12-07T09:30:41Z",
      "durationMs": 40120
    }
  ],
  "pagination": { "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 },
  "timestamp": "..."
}
```

### 8.2 Get Execution

`GET /api/executions/{id}`

```json
{
  "success": true,
  "data": {
    "id": "0c3f5e0e-1b2c-4a55-8d1f-3b7a6c9e2a10",
    "workflowId": "a1f0d9b2-8c7e-4d3b-9a21-6e5f4c3b2a10",
    "workflowName": "Customer Onboarding",
    "workflowVersion": 3,
    "status": "SUCCESS",
    "triggerType": "WEBHOOK",
    "triggerPayload": { "email": "ravi@example.com", "name": "Ravi" },
    "startedAt": "2026-12-07T09:30:01Z",
    "finishedAt": "2026-12-07T09:30:02Z",
    "durationMs": 842,
    "retryOfExecutionId": null,
    "steps": [
      {
        "nodeId": "cond_1",
        "nodeType": "CONDITION",
        "nodeName": "Has email?",
        "status": "SUCCESS",
        "attempt": 1,
        "input": { "left": "ravi@example.com", "operator": "IS_NOT_EMPTY" },
        "output": { "result": true, "branch": "true" },
        "durationMs": 3
      },
      {
        "nodeId": "email_1",
        "nodeType": "ACTION_SEND_EMAIL",
        "nodeName": "Welcome email",
        "status": "SUCCESS",
        "attempt": 2,
        "input": { "to": "ravi@example.com", "subject": "Welcome, Ravi!" },
        "output": { "messageId": "<abc123@smtp>" },
        "durationMs": 611
      }
    ]
  },
  "timestamp": "..."
}
```

Sensitive values appear masked (`"***"`).

### 8.3 Get Execution Logs

`GET /api/executions/{id}/logs?level=ERROR&page=0&size=100`

```json
{
  "success": true,
  "data": [
    {
      "id": 18231,
      "stepNodeId": "email_1",
      "level": "WARN",
      "message": "Attempt 1 failed: SMTP timeout. Retrying in 5000 ms.",
      "createdAt": "2026-12-07T09:30:01Z"
    }
  ],
  "pagination": { "page": 0, "size": 100, "totalElements": 1, "totalPages": 1 },
  "timestamp": "..."
}
```

### 8.4 Retry Execution *(Advanced)*

`POST /api/executions/{id}/retry`

Allowed only when status is `FAILED`. Creates a **new** execution linked by `retryOfExecutionId`; steps that already succeeded are reused.

**Response `202 Accepted`**
```json
{ "success": true, "data": { "executionId": "f2d7b0c1-...", "status": "PENDING", "retryOf": "0c3f5e0e-..." }, "timestamp": "..." }
```
**Errors:** `404`, `409 INVALID_STATE_TRANSITION`

### 8.5 Cancel Execution *(Advanced)*

`POST /api/executions/{id}/cancel` → `200 OK` with `status: "CANCELLED"`
**Errors:** `404`, `409 INVALID_STATE_TRANSITION` (already terminal)

---

## 9. Integration Endpoints

Secrets are **write-only**. They are never returned.

| Endpoint | Description |
|---|---|
| `GET /api/integrations` | List own integrations |
| `POST /api/integrations` | Create an integration |
| `GET /api/integrations/{id}` | Get one (no secret) |
| `PUT /api/integrations/{id}` | Update; send `secret` only to change it |
| `DELETE /api/integrations/{id}` | Delete (`409 INTEGRATION_IN_USE` if an active workflow uses it) |
| `POST /api/integrations/{id}/test` | Test connectivity *(Advanced)* |

**Create SMTP integration: request**
```json
{
  "name": "Company SMTP",
  "type": "SMTP",
  "config": {
    "host": "smtp.example.com",
    "port": 587,
    "startTls": true,
    "username": "no-reply@example.com",
    "fromAddress": "no-reply@example.com",
    "fromName": "Trigrid"
  },
  "secret": "smtp-password-here"
}
```

**Response `201 Created`**
```json
{
  "success": true,
  "data": {
    "id": "7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33",
    "name": "Company SMTP",
    "type": "SMTP",
    "config": { "host": "smtp.example.com", "port": 587, "startTls": true, "username": "no-reply@example.com", "fromAddress": "no-reply@example.com", "fromName": "Trigrid" },
    "hasSecret": true,
    "status": "ACTIVE",
    "createdAt": "2026-12-07T09:20:00Z"
  },
  "timestamp": "..."
}
```

**Test response `200 OK`**
```json
{ "success": true, "data": { "ok": true, "message": "Connected and authenticated." }, "timestamp": "..." }
```

---

## 10. AI Endpoints (Phase 9)

All AI endpoints require a JWT, are owner-scoped, and are rate-limited per user
(`TRIGRID_LLM_REQUESTS_PER_MINUTE`, default 10/min). When no LLM provider is
configured they return `503 AI_NOT_CONFIGURED` (validation still returns the
deterministic report). See [PHASE9_AI_WORKFLOW_BUILDER.md](PHASE9_AI_WORKFLOW_BUILDER.md)
for architecture and security details.

| Method & path | Purpose |
|---|---|
| `GET /api/ai/status` | `{configured, model}` — whether AI features are enabled |
| `POST /api/ai/workflows/generate` | Natural-language prompt → sanitized draft + deterministic validation + missing credentials. Draft only: nothing is saved, activated, or executed |
| `POST /api/ai/workflows/validate` | Full deterministic validation (authoritative) plus best-effort AI node-configuration suggestions |
| `POST /api/ai/workflows/suggest-connections` | AI connection suggestions filtered by deterministic graph rules (accepted + rejected with reasons) |
| `POST /api/ai/workflows/approve` | **Explicit human approval**: stores the reviewed definition as an inactive draft via the existing workflow service (`201`). Never activates or runs it |
| `POST /api/ai/executions/{executionId}/explain` | AI explanation of a failed execution from sanitized logs/error metadata (separates confirmed vs possible causes); never modifies or reruns the execution |

**Generate request:** `{ "prompt": "...", "existingDefinition": { ... }? }` (prompt ≤ 4000 chars;
`existingDefinition` enables revise/regenerate).

**Generate response data:** `{ name, description, definition, validation: {valid, errors[], nodeSuggestions[], aiConfigured}, missingCredentials[], unsupportedRequirements[], assumptions[], nodeSuggestions[] }`.

**Behavior rules**
- The generated draft is **not saved** and **not active**. Saving requires the explicit approve call.
- Output is sanitized (supported types/fields only, only the caller's own resource IDs, secrets masked)
  and validated by the same full validator as manual workflow activation; its errors are authoritative.
- Integration/connected-account IDs and secrets are never invented by the AI; missing ones are reported
  in `missingCredentials` for the user to configure.
- Prompts and execution context sent to the provider contain no tokens, credentials, or step payloads.

**Errors:** `400 VALIDATION_FAILED` (empty or too-long prompt), `404 EXECUTION_NOT_FOUND` (explain, other users' executions), `422 AI_DRAFT_INVALID`, `429 RATE_LIMITED`, `502 AI_PROVIDER_ERROR`, `503 AI_NOT_CONFIGURED`

---

## 11. Status Codes

| Code | Meaning | Typical use |
|---|---|---|
| `200 OK` | Success | Reads, updates, duplicate webhook |
| `201 Created` | Resource created | Register, create workflow/integration |
| `202 Accepted` | Accepted for async processing | Webhook, manual run, retry |
| `204 No Content` | Success with no body | Delete, change password |
| `400 Bad Request` | Malformed or invalid input | Validation errors |
| `401 Unauthorized` | Missing or invalid credentials | No/expired token |
| `403 Forbidden` | Authenticated but not allowed | Role-restricted endpoints |
| `404 Not Found` | Missing resource **or** not yours | Ownership failures |
| `409 Conflict` | State or uniqueness conflict | Duplicate email, version conflict, inactive workflow |
| `413 Payload Too Large` | Body too big | Webhook > 256 KB |
| `415 Unsupported Media Type` | Wrong content type | Non-JSON body |
| `422 Unprocessable Entity` | Syntactically valid, semantically invalid | Workflow validation failed |
| `423 Locked` | Account locked | Too many failed logins |
| `429 Too Many Requests` | Rate limit exceeded | Includes `Retry-After` header |
| `500 Internal Server Error` | Unexpected failure | Never exposes internals |
| `502 Bad Gateway` | Upstream provider failed | LLM provider error |
| `503 Service Unavailable` | Temporarily unavailable | Dependency down |

---

## 12. Error Format and Error Codes

| Code | HTTP | Description |
|---|---|---|
| `VALIDATION_FAILED` | 400 | One or more fields invalid (see `details`) |
| `MALFORMED_JSON` | 400 | Body could not be parsed |
| `INVALID_CREDENTIALS` | 401 | Wrong email or password |
| `CURRENT_PASSWORD_INCORRECT` | 400 | Current password supplied to password change is wrong |
| `RESOURCE_NOT_FOUND` | 404 | Unknown route |
| `METHOD_NOT_ALLOWED` | 405 | HTTP method not supported by the route |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Request body is not JSON |
| `TOKEN_EXPIRED` | 401 | Access token expired |
| `TOKEN_INVALID` | 401 | Token malformed or signature invalid |
| `REFRESH_TOKEN_INVALID` | 401 | Refresh cookie invalid or reused |
| `ACCESS_DENIED` | 403 | Role does not permit the action |
| `ACCOUNT_LOCKED` | 423 | Temporary lockout |
| `EMAIL_ALREADY_REGISTERED` | 409 | Email in use |
| `WORKFLOW_NOT_FOUND` | 404 | Missing or not owned |
| `EXECUTION_NOT_FOUND` | 404 | Missing or not owned |
| `INTEGRATION_NOT_FOUND` | 404 | Missing or not owned |
| `WORKFLOW_NAME_TAKEN` | 409 | Duplicate name for this owner |
| `VERSION_CONFLICT` | 409 | `baseVersion` is behind latest |
| `WORKFLOW_INVALID` | 422 | Definition failed validation (see `details`) |
| `WORKFLOW_NOT_ACTIVE` | 409 | Trigger fired on an inactive workflow |
| `INVALID_STATE_TRANSITION` | 409 | Action not allowed in the current status |
| `INTEGRATION_IN_USE` | 409 | Referenced by an active workflow |
| `WEBHOOK_NOT_FOUND` | 404 | Unknown or rotated token |
| `WEBHOOK_SIGNATURE_INVALID` | 401 | Signature or timestamp check failed |
| `PAYLOAD_TOO_LARGE` | 413 | Body exceeds limit |
| `RATE_LIMITED` | 429 | Too many requests |
| `AI_DRAFT_INVALID` | 422 | AI output failed validation and could not be repaired |
| `AI_PROVIDER_ERROR` | 502 | LLM provider failure |
| `AI_NOT_CONFIGURED` | 503 | No LLM provider configured (`TRIGRID_LLM_API_KEY`/`TRIGRID_LLM_MODEL` unset) |
| `INTERNAL_ERROR` | 500 | Unexpected error (use `traceId` to investigate) |

**Workflow validation `details` item codes:** `MISSING_FIELD`, `UNKNOWN_NODE_TYPE`, `NO_TRIGGER`, `MULTIPLE_TRIGGERS`, `UNREACHABLE_NODE`, `CYCLE_DETECTED`, `INVALID_EDGE`, `MULTIPLE_INCOMING_EDGES`, `INVALID_EXPRESSION`, `INTEGRATION_NOT_OWNED`, `INVALID_CONFIG`.

> Error responses must never include stack traces, SQL, file paths, or secrets.

---

## 13. Pagination, Sorting, and Filtering

| Parameter | Default | Rules |
|---|---|---|
| `page` | `0` | Zero-based |
| `size` | `20` | Max `100` |
| `sort` | endpoint-specific | `field,asc` or `field,desc`; only whitelisted fields |
| Filters | none | Documented per endpoint (e.g. `status`, `workflowId`, `from`, `to`, `q`) |

- Invalid sort fields return `400 VALIDATION_FAILED`.
- Date filters use ISO-8601 UTC; `from` is inclusive and `to` is inclusive.
- Large collections like logs use the same scheme; ordered by `id` ascending by default.

---

## 14. Validation Rules

### 14.1 Field Rules

| Field | Rule |
|---|---|
| `email` | Valid format, max 255 chars, normalized to lowercase |
| `password` | 10–72 characters, must include a letter and a digit; not equal to the email |
| `fullName` | 2–120 characters, trimmed |
| `workflow.name` | 1–150 characters, trimmed, unique per owner (case-insensitive) |
| `workflow.description` | Max 1000 characters |
| `definition` | Max 512 KB JSON; max 100 nodes; max 200 edges |
| Node `id` | `[a-zA-Z0-9_-]{1,64}`, unique within the definition |
| `prompt` (AI) | 10–2000 characters |
| Webhook body | Valid JSON, max 256 KB |
| Pagination | `size` between 1 and 100 |

### 14.2 Node Configuration Rules

| Node | Required fields | Notes |
|---|---|---|
| `TRIGGER_WEBHOOK` | none | Token generated server-side |
| `TRIGGER_SCHEDULE` | `cron` or `intervalSeconds` | Minimum interval 60 s; valid IANA `timezone` |
| `TRIGGER_MANUAL` | none | |
| `TRIGGER_APP_EVENT` | `eventName` | Must be a supported event |
| `CONDITION` | `rules[]` with `left`, `operator` (and `right` unless `IS_EMPTY` / `IS_NOT_EMPTY`) | `logic` is `AND` or `OR` |
| `ACTION_SEND_EMAIL` | `integrationId`, `to`, `subject`, `body` | Integration must be owned by the user |
| `ACTION_HTTP_REQUEST` | `method`, `url` | Allowed methods: GET, POST, PUT, PATCH, DELETE; destination checked for SSRF at run time |
| `ACTION_DATABASE` | `operation` (`READ`/`UPSERT`/`DELETE`), `collection`, `key`; `fields` for `UPSERT` | Operates only on the owner's `records` store; `collection` must match `^[a-z0-9_-]{1,80}$` |
| `ACTION_NOTIFICATION` | `title`, `message` | |
| `ACTION_DELAY` | `durationSeconds` | 1 to 3600 |
| `ACTION_LOG` | `message` | `level` optional |

> The complete definition format and expression syntax are in [06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md).

---

## 15. Rate Limits

| Scope | Limit | Window |
|---|---|---|
| Login and register (per IP) | 10 requests | 1 minute |
| Forgot password (per IP and per email) | 5 requests | 1 hour |
| Authenticated API (per user) | 120 requests | 1 minute |
| Webhook (per token) | 60 requests | 1 minute |
| Manual run (per user) | 30 requests | 1 minute |
| AI generate (per user) | 10 requests | 1 hour |

Exceeded limits return `429` with headers:

```
Retry-After: 30
X-RateLimit-Limit: 60
X-RateLimit-Remaining: 0
```

---

## 16. Endpoint Summary

| Method | Path | Auth | Tier |
|---|---|:---:|:---:|
| POST | `/api/auth/register` | Public | MVP |
| POST | `/api/auth/login` | Public | MVP |
| GET | `/api/auth/me` | ✅ | MVP |
| GET | `/api/users/me` | ✅ | MVP |
| POST | `/api/auth/refresh` | Cookie | ADV |
| POST | `/api/auth/forgot-password` | Public | ADV |
| POST | `/api/auth/reset-password` | Public | ADV |
| PUT | `/api/users/me` | ✅ | MVP |
| PUT | `/api/users/me/password` | ✅ | MVP |
| GET | `/api/dashboard/stats` | ✅ | MVP |
| GET | `/api/workflows` | ✅ | MVP |
| POST | `/api/workflows` | ✅ | MVP |
| GET | `/api/workflows/{id}` | ✅ | MVP |
| PUT | `/api/workflows/{id}` | ✅ | MVP |
| DELETE | `/api/workflows/{id}` | ✅ | MVP |
| POST | `/api/workflows/{id}/activate` | ✅ | MVP |
| POST | `/api/workflows/{id}/deactivate` | ✅ | MVP |
| POST | `/api/workflows/{id}/run` | ✅ | MVP |
| GET | `/api/workflows/{id}/versions` | ✅ | ADV |
| GET | `/api/workflows/{id}/versions/{n}` | ✅ | ADV |
| POST | `/api/workflows/{id}/versions/{n}/restore` | ✅ | ADV |
| POST | `/api/workflows/{id}/webhook-token/rotate` | ✅ | ADV |
| POST | `/api/webhooks/{token}` | Token | MVP |
| GET | `/api/executions` | ✅ | MVP |
| GET | `/api/executions/{id}` | ✅ | MVP |
| GET | `/api/executions/{id}/logs` | ✅ | MVP |
| POST | `/api/executions/{id}/retry` | ✅ | ADV |
| POST | `/api/executions/{id}/cancel` | ✅ | ADV |
| GET/POST | `/api/integrations` | ✅ | MVP |
| GET/PUT/DELETE | `/api/integrations/{id}` | ✅ | MVP |
| POST | `/api/integrations/{id}/test` | ✅ | ADV |
| GET | `/api/ai/status` | ✅ | ADV |
| POST | `/api/ai/workflows/generate` | ✅ | ADV |
| POST | `/api/ai/workflows/validate` | ✅ | ADV |
| POST | `/api/ai/workflows/suggest-connections` | ✅ | ADV |
| POST | `/api/ai/workflows/approve` | ✅ | ADV |
| POST | `/api/ai/executions/{id}/explain` | ✅ | ADV |

> Also publish an OpenAPI 3 specification (springdoc) at `/v3/api-docs` with Swagger UI at `/swagger-ui.html` in non-production profiles. The frontend generates its **TypeScript API types** from this specification (for example with `openapi-typescript`), and CI fails if the generated types are out of date.

---

**Previous:** [← 04 · Database Design](04_DATABASE_DESIGN.md)  |  **Next:** [06 · Workflow Engine →](06_WORKFLOW_ENGINE.md)
