# Phase 7 — External Integrations & Webhooks

Implements inbound webhooks, outbound webhooks, a hardened HTTP Request
action, a centralized integration registry, secure credential handling, and
integration request history on top of the Phase 1–6 engine (see
[06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md),
[PHASE5_RELIABILITY.md](PHASE5_RELIABILITY.md), and
[PHASE6_ADVANCED_WORKFLOWS.md](PHASE6_ADVANCED_WORKFLOWS.md)).
No Redis/Kafka/MongoDB, no AI features, definition `schemaVersion` stays `1`
(all changes are additive), and all pre-Phase-7 workflow definitions remain
valid. Much of the foundation (HTTP action, SSRF guard, encrypted
credentials, POST webhook intake) existed since Phase 2/4; Phase 7 completes
and unifies it.

## Architecture overview

```text
External system ──POST/GET /api/webhooks/{token}──► WebhookController
                                                       │ token hash lookup,
                                                       │ rate limit, HMAC,
                                                       │ dedupe, recording
                                                       ▼
                                              TriggerService.fire (WEBHOOK)
                                                       │ executions.trigger_payload (body)
                                                       │ executions.trigger_metadata (envelope)
                                                       ▼
External service ◄──SafeHttpClient (SSRF + DNS pinning)── HttpRequestHandler
        ▲                                                    ▲
        └── OutboundWebhookHandler (ACTION_OUTBOUND_WEBHOOK)─┘  delegate
IntegrationService ──► IntegrationProviderRegistry (metadata for the UI)
                   ──► IntegrationAuthenticator (BEARER / API_KEY / NONE)
                   ──► IntegrationRequestRecorder ──► integration_requests
```

Module boundaries are preserved (enforced by `ArchitectureTest` — slices must
stay acyclic): new collaborators live behind `common.port` interfaces
(`WebhookSecretPort`, `IntegrationUsagePort`, `OutboundHttpTestPort`) so
`workflow`, `trigger`, `integration`, and `action` never form a cycle.

## Integration architecture

- `IntegrationProvider` + `IntegrationProviderRegistry` (`integration/`) is
  the centralized registry. Providers are metadata + field descriptors for
  the management UI: `HTTP_API` (baseUrl, authType, apiKeyHeader) and `SMTP`
  (host, port, startTls, username, fromAddress, fromName). `GET
  /api/integrations/providers` exposes them so the frontend renders
  structured forms instead of raw JSON.
- Adding a future provider (Slack, Discord, GitHub, Google Sheets, …) means:
  1. one new `@Component IntegrationProvider` (and an `ActionHandler` if it
     needs its own node type), 2. one additive migration widening the
     `ck_integrations_type` CHECK, 3. an `IntegrationAuthenticator` if it
     needs a new auth scheme. The engine, registry, and UI need no changes.
  No third-party integrations are implemented in this phase by design.
- `IntegrationAuthenticator` (`integration/auth/`) applies auth headers:
  `BearerTokenAuthenticator`, `ApiKeyAuthenticator` (configurable header),
  `NoneAuthenticator`. The secret supplier decrypts lazily and only for
  schemes that need it; OAuth2 can be added as another component later.
  `HttpRequestHandler.applyIntegrationAuth` keeps the exact error codes
  (`INTEGRATION_NOT_FOUND/DISABLED/INVALID`) it had before.

## Inbound webhook design

`POST|GET /api/webhooks/{token}` (public; the token is the credential).

- Token: 32 random bytes, `trg_` prefixed, SHA-256 hash stored
  (`workflow_triggers.webhook_token_hash`), plaintext shown once at creation
  or rotation. Unknown token → `404 WEBHOOK_NOT_FOUND`.
- POST requires `application/json` (`415` otherwise), 256 KB cap enforced by
  bounded read before parsing (`413`), malformed JSON → `400`. Error
  precedence over token lookup is unchanged from earlier phases.
- GET (new): no body/content-type requirement; query parameters become the
  trigger payload, so `{{trigger.body.<param>}}` works the same as POST.
- Envelope capture (new): `executions.trigger_metadata` stores
  `{method, contentType, query, headers}`. `ExecutionContextFactory` exposes
  `trigger.query`, `trigger.headers`, `trigger.method` alongside the existing
  `trigger.body`/`eventId`/`receivedAt` — fully additive.
- Headers are allow-listed (`Content-Type`, `User-Agent`, `Accept`, `X-*`),
  count/size-capped, masked (`SensitiveJsonMasker`); `Authorization` and
  `Cookie` are never captured.
- Duplicates: `X-Trigrid-Event-Id` remains the idempotency key (existing
  `(workflow_id, idempotency_key)` unique index; duplicate → `200` with
  `duplicate: true`, no new execution). New opt-in
  `dedupeIdenticalBodiesSeconds` (0–300, validated since Phase 2, implemented
  now): without an event ID, key = `body:<sha256(rawPayload)>:<windowBucket>`.
- Activation: the trigger row is `enabled` only while the workflow is
  `ACTIVE` (existing mechanism); inactive → `409 WORKFLOW_NOT_ACTIVE`.
- Rate limiting (new): per-token fixed window, default 60/min
  (`trigrid.rate-limits.webhook-per-minute`, `TRIGRID_WEBHOOK_RATE_PER_MINUTE`),
  → `429 RATE_LIMITED`. In-process per instance (no Redis in this
  deployment); the DB unique constraint remains the correctness authority.
- HMAC signatures (new, per docs/07 §7.2): when the trigger config sets
  `requireSignature: true`, requests must send
  `X-Trigrid-Timestamp` (Unix seconds, ±5 min) and
  `X-Trigrid-Signature: sha256=<hex>` over `timestamp + "." + rawPayload`
  (raw body for POST, raw query string for GET), compared in constant time.
  The secret is generated at activation when none is stored, encrypted with
  AES-256-GCM (AAD `webhook:<workflowId>:<ownerId>`) into the pre-existing
  `workflow_triggers.webhook_secret_enc` column, and returned **once** in the
  activation response (`data.webhookSecret`). Without a valid signature the
  request fails closed with `401 WEBHOOK_SIGNATURE_INVALID` (unchanged).
- Rotation: `POST /api/workflows/{id}/webhook-token/rotate` → `{url}` and
  `POST /api/workflows/{id}/webhook-secret/rotate` → `{secret}`, each shown
  once; the previous value stops working immediately. Both are owner-scoped
  (`404` cross-owner).

```bash
curl -X POST "http://localhost:8080/api/webhooks/trg_..." \
  -H "Content-Type: application/json" -H "X-Trigrid-Event-Id: signup-1042" \
  -d '{"email":"ravi@example.com"}'
curl "http://localhost:8080/api/webhooks/trg_...?id=42"
```

## Outbound webhook design

New action node `ACTION_OUTBOUND_WEBHOOK`: `method` (POST/PUT/PATCH/DELETE,
default POST), `url`, optional `integrationId`, `headers`, `query`, `body`,
`timeoutMs`. `OutboundWebhookHandler` validates the method subset and
delegates to `HttpRequestHandler`, so SSRF protection, timeouts, integration
auth, retry classification, `Idempotency-Key` propagation, and request
recording are shared — not duplicated. It adds
`X-Trigrid-Delivery-Id: <operationKey>` so receivers can deduplicate, and the
node is in `ExecutionRecoveryService.SAFE_REPLAY_TYPES` for the same reason
as `ACTION_HTTP_REQUEST` (provider-honoured idempotency key). Output is the
HTTP output shape `{status, headers, body}` so downstream nodes and
conditions work identically.

With an `integrationId`, `url` must be a relative path resolved against the
integration `baseUrl` (absolute URLs are rejected — existing HTTP handler
rule), which prevents a workflow from steering a credentialed integration to
an arbitrary host.

## HTTP Request implementation

Unchanged surface (`ACTION_HTTP_REQUEST`: GET/POST/PUT/PATCH/DELETE, headers,
query, body, integration, timeout), hardened internals:

- Auth application moved behind `IntegrationAuthenticator` (same codes).
- Every call is recorded (see history below) including failures, with a
  masked, truncated response-body snippet on non-2xx outcomes (previously
  the body was discarded when the handler threw).
- Retry semantics (Phase 5): 2xx success; 408/425/429/5xx, network errors,
  and timeouts (`HTTP_TIMEOUT`, retryable) go through per-node exponential
  backoff; other 4xx → `HTTP_REQUEST_REJECTED`, 3xx → `HTTP_REDIRECT_BLOCKED`,
  SSRF-blocked → `DESTINATION_BLOCKED` — all non-retryable.
- `SafeHttpClient`/`SsrfGuard` unchanged: http/https only, ports 80/443
  allowlist, no URL credentials, localhost/internal names blocked, every
  resolved IP must be publicly routable (private, loopback, link-local incl.
  `169.254.169.254`, CGNAT, documentation, IPv4-mapped IPv6, etc.), DNS
  resolved once and pinned, redirects disabled, connect 5 s / response
  timeout ≤30 s, response read capped (1 MB default).

## Authentication and credential management

- Secrets: write-only API (`secret` on create/update, only `hasSecret`
  returned), AES-256-GCM with per-secret IV and AAD `credentialId:ownerId`
  (`CredentialEncryptionService`), 32-byte `TRIGRID_ENCRYPTION_KEY` required
  at startup. Phase 7 adds AAD-parameterized `encryptWithAad/decryptWithAad`
  (existing credential ciphertext format is byte-compatible) used for
  webhook HMAC secrets.
- Isolation: every integration/credential/request query is owner-scoped;
  cross-owner access is `404`. Credentials are decrypted only inside the
  authenticator supplier at call time and never logged; stored step/history
  data passes through `SensitiveJsonMasker`.
- Test endpoint (`POST /api/integrations/{id}/test`, new): HTTP_API issues a
  guarded GET to `baseUrl` with the integration's auth headers through the
  SSRF-safe transport (behind `OutboundHttpTestPort`, implemented in the
  action module); SMTP probes `host:port` with a TCP connect (no mail sent).
  Updates `last_tested_at`, sets status `ACTIVE`/`ERROR` (never overrides
  `DISABLED`), and returns `{ok, statusCode, latencyMs, errorCode}` — no
  bodies or secrets. The attempt is recorded in history.
- Lifecycle: `POST /api/integrations/{id}/activate|deactivate` (new;
  disabled integrations are rejected at runtime with `INTEGRATION_DISABLED`).
  Delete is blocked with `409 INTEGRATION_IN_USE` while an ACTIVE workflow
  references the integration (`IntegrationUsagePort`, implemented in the
  workflow module).
- Future OAuth2: add an `IntegrationAuthenticator` component + a
  `CredentialType` value + CHECK widening. No token-refresh machinery exists
  yet — deliberately deferred.

## Database changes

Flyway `V10__phase7_external_integrations.sql` with an identical manual copy
at `docs/sql/phase7_external_integrations.sql` (additive, idempotent):

- `executions.trigger_metadata JSONB` — webhook envelope (method/query/
  allow-listed headers). Null for non-webhook triggers.
- `integration_requests` — one row per inbound delivery or outbound call:
  `owner_id` (FK users CASCADE), `direction` (`INBOUND|OUTBOUND`),
  `kind` (`WEBHOOK_INBOUND|HTTP_REQUEST|OUTBOUND_WEBHOOK|INTEGRATION_TEST`),
  `workflow_id`/`execution_id`/`integration_id` (nullable FKs, SET NULL),
  `node_id`, `method`, `url` (query secrets masked, userinfo stripped,
  ≤2048 chars), `status_code`, `success`, `duplicate`, `error_code`,
  `error_message` (masked, ≤500), `response_body_snippet` (failed outbound
  only, masked, ≤4 KB), `duration_ms`, `attempt`, `headers` JSONB
  (allow-listed/masked), `created_at`. Indexes on `(owner_id, created_at
  DESC)`, `(execution_id)`, `(workflow_id, created_at DESC)`.
- No changes to `credentials`, `integrations`, or `workflow_triggers`
  (`webhook_secret_enc` and `enabled` already existed); no CHECK widening.

> **Manual setup (required before starting the new backend against
> Supabase):** Hibernate runs with `ddl-auto=validate`, so startup fails
> until the column/table exist. Open the Supabase SQL Editor, paste the full
> contents of `docs/sql/phase7_external_integrations.sql`, and run it
> **before** deploying the Phase 7 backend. Local Docker/Testcontainers
> apply V10 via Flyway automatically. No SQL was executed by the author of
> this change against any hosted database. Exact SQL is in
> `docs/sql/phase7_external_integrations.sql`.

Recording is best-effort (`REQUIRES_NEW`, failures swallowed) so history
never breaks execution. Rejected inbound requests are recorded once the
trigger is resolved (inactive/signature/rate-limit); unknown-token probes
have no owner and are not recorded. Full bodies are deliberately not stored
(privacy + Supabase size); success bodies remain in step output as before.

## API documentation

All additive; JSON is wrapped in the existing `ApiResponse` envelope.

| Method | Endpoint | Notes |
|---|---|---|
| POST | `/api/webhooks/{token}` | Existing — now HMAC-verified when configured, rate-limited (`429`), recorded |
| GET | `/api/webhooks/{token}` | **New** — query params are the payload |
| POST | `/api/workflows/{id}/webhook-token/rotate` | **New** — `{url, tokenShownOnce}` |
| POST | `/api/workflows/{id}/webhook-secret/rotate` | **New** — `{secret, tokenShownOnce}` |
| POST | `/api/workflows/{id}/activate` | Extended — `data.webhookSecret` present once when newly provisioned |
| GET | `/api/integrations/providers` | **New** — registry metadata |
| POST | `/api/integrations/{id}/test` | **New** — connectivity test |
| POST | `/api/integrations/{id}/activate` · `/deactivate` | **New** |
| GET | `/api/integration-requests?direction=&workflowId=&executionId=&page=&size=` | **New** — paginated, owner-scoped |

Workflow definitions accept the new `ACTION_OUTBOUND_WEBHOOK` node and the
trigger config keys `requireSignature`, `dedupeIdenticalBodiesSeconds`.
Execution context for webhook triggers gains `trigger.query`,
`trigger.headers`, `trigger.method`.

## Frontend

- **Integrations page**: structured create/edit forms driven by
  `/api/integrations/providers` (no more raw JSON), write-only secret field
  (blank = keep on edit), status display, Activate/Deactivate toggle, Test
  button with result, delete-in-use (`409`) surfaced, and a "Recent
  integration requests" table linking to executions.
- **HTTP Request / Outbound webhook forms**: integration select (owner's
  ACTIVE `HTTP_API` integrations) plus the manual `Integration ID` field
  (Phase 6 sub-workflow picker precedent). Outbound form restricts methods
  to POST/PUT/PATCH/DELETE.
- **Editor**: `ACTION_OUTBOUND_WEBHOOK` in palette (Actions), discriminated
  union, defaults, zod schema, serializer round-trip, canvas card/icon.
  Webhook trigger form gains the dedupe window field.
- **Workflows page**: per-webhook-workflow "Rotate URL" / "Rotate secret"
  actions with show-once notice + copy.
- OpenAPI regenerated (`mvn verify -Dopenapi.update=true`, `npm run
  gen:api`); `npm run check:api` passes.

## Security considerations

- SSRF: all outbound paths (HTTP node, outbound webhook, integration test)
  go through `SsrfGuard` + `SafeHttpClient` (scheme/port allowlist, public-IP
  requirement on *every* resolved address, DNS pinning against rebinding,
  redirects disabled, no URL credentials, header blocklist, timeouts and
  size caps). Blocked attempts are logged and recorded as
  `DESTINATION_BLOCKED` (non-retryable).
- Webhook auth: capability token hashed at rest; optional HMAC with
  timestamp window and constant-time compare; secret AES-GCM encrypted,
  shown once; header capture allow-list with masking.
- Credentials: AES-256-GCM at rest, write-only API, owner isolation,
  decrypt-late, masked storage/logging everywhere (`SensitiveJsonMasker`).
- Limits: inbound 256 KB bounded read; outbound body ≤256 KB, response
  ≤1 MB; history fields truncated; rate limit 60/min/token.
- Known residual risks are listed below.

## Testing results

New tests (backend): `Phase7WebhookTest` (signature verifier valid/tamper/
stale, rate limiter, GET ingest + metadata, header allowlist, identical-body
dedupe, fail-closed signature), `Phase7OutboundTest` (GET rejection, POST
delegation + delivery header, recording success/failure with snippet),
`Phase7IntegrationComponentsTest` (URL masking, authenticators, provider
registry), `Phase7IntegrationsIT` (integration test endpoint with auth,
webhook POST + duplicate, GET query → outbound interpolation, history rows,
invalid token 404, delete-in-use 409 then delete after deactivate,
cross-owner 404, 503 → retryable failure recorded). One pre-existing
assertion in `WorkflowActivationApiIT` was updated to the new contract
(activation with `requireSignature` now provisions `webhook_secret_enc` and
returns the secret once; the test now also asserts it never appears in
later responses) — no test was weakened or removed.

Frontend: `phase7Integrations.test.ts` (palette/defaults, serializer
round-trip incl. dedupe, GET rejection in zod schema) plus extended
`integrationApi.test.ts` (providers/test/activate/deactivate/history calls).

Results (Java 21, local Docker/Testcontainers):

- Backend `mvn verify`: **305 unit tests + 71 integration tests, BUILD
  SUCCESS** (includes 12 new Phase 7 unit tests + 2 new ITs; OpenAPI
  contract regenerated and passing).
- Frontend: `npm run typecheck` clean, `npm test` **285/285 passed** (24
  files, incl. 3 new + 1 extended Phase 7 tests), `npm run build` succeeds,
  `npm run check:api` passes.

## Known limitations

- Rate limiting is in-process per instance; with multiple instances the
  effective limit is per-instance (DB constraints still guarantee execution
  correctness). A shared limiter needs the deferred Redis layer.
- `Retry-After` on 429/503 is not yet honoured; backoff uses the configured
  policy only.
- Inbound non-JSON POST bodies remain `415` (docs/07 §7.3); form-encoded
  bodies are not accepted.
- Rejected unknown-token webhook probes are not recorded (no owner known).
- Integration-request retention/purge is not implemented (same status as
  execution logs; watch Supabase size).
- `POST /api/integrations/{id}/test` for SMTP only probes TCP reachability;
  it does not authenticate. HTTP test follows no redirects and discards
  bodies by design.
- Outbound exactly-once depends on the receiver honouring
  `Idempotency-Key`/`X-Trigrid-Delivery-Id` (at-least-once otherwise) —
  same honesty rule as Phase 5.
- Workflows created before Phase 7 with `requireSignature: true` have no
  stored secret and fail closed (`401`); activate them (secret is provisioned
  and returned once) or rotate one from the Workflows page.

## Manual setup instructions

1. **Database (Supabase):** run `docs/sql/phase7_external_integrations.sql`
   in the Supabase SQL Editor before deploying the Phase 7 backend.
2. **Environment:** no new required variables. Optional:
   `TRIGRID_WEBHOOK_RATE_PER_MINUTE` (default 60),
   `TRIGRID_HTTP_ALLOWED_PORTS` (default `80,443`),
   `TRIGRID_PUBLIC_BASE_URL` (webhook URLs in responses).
3. **Verify:** create a webhook workflow, activate it, `curl` the webhook
   URL (see above), then check Executions and Integrations → Recent
   requests. For signed webhooks, copy the one-time `webhookSecret` from the
   activation response (or Rotate secret) and sign with
   `HMAC_SHA256(secret, timestamp + "." + rawBody)`.
