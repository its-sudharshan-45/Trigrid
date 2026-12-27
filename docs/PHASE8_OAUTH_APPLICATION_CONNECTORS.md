# Phase 8 — OAuth 2.0 & Application Connectors

Implements a reusable OAuth 2.0 Authorization Code framework (PKCE S256 where
supported) and three application connectors — Google Sheets, Slack, and GitHub —
whose operations run as native workflow actions on top of the Phase 1–7 engine
(see [PHASE5_RELIABILITY.md](PHASE5_RELIABILITY.md),
[PHASE6_ADVANCED_WORKFLOWS.md](PHASE6_ADVANCED_WORKFLOWS.md), and
[PHASE7_EXTERNAL_INTEGRATIONS.md](PHASE7_EXTERNAL_INTEGRATIONS.md)).
No Redis/Kafka/MongoDB, no AI features, definition `schemaVersion` stays `1`
(all changes additive), and all pre-Phase-8 workflow definitions remain valid.
Phase 7 `SMTP`/`HTTP_API` integrations are untouched.

## OAuth architecture

Two new slices (forced by the ArchUnit acyclic-slices rule — `action` already
depends on `integration`, so connector handlers cannot live in `integration`):

```text
com.trigrid.oauth        provider-agnostic framework
  OAuthProvider          enum: endpoints, scopes, PKCE support per provider
  OAuthProperties        trigrid.oauth.* (env-only client secrets, never in DTOs)
  OAuthStateService      issue/consume single-use state (SHA-256 hash at rest)
  PkceSupport            RFC 7636 verifier + S256 challenge
  OAuthProviderClient    seam over token/identity endpoints (HttpOAuthProviderClient
                         over the SSRF-safe Phase 7 HttpTransport, fixed hosts)
  OAuthTokenService      decrypt-late token access, skew-aware refresh, rotation,
                         per-account striped lock + @Version race guard
  OAuthFlowService       authorize URL + single server-fixed redirect URI per provider
  OAuthCallbackService   state -> code exchange -> identity -> connected account upsert
  ConnectedAccount       entity (encrypted tokens, expiry, scopes, status)
com.trigrid.connector    applications
  ConnectorRegistry      provider -> ApplicationConnector (mirrors the Phase 7 registry)
  ApplicationConnector   metadata, operations (input descriptors, read-only flag), execute()
  AbstractConnectorActionHandler  node skeleton: validate, token, record, classify
  google/ slack/ github/ connector implementations (fixed provider API templates)
  ConnectorController / ConnectorAccountService   directory, accounts, resources
common.port
  ConnectedAccountOwnershipPort   workflow validation (mirrors IntegrationOwnershipPort)
  ConnectedAccountUsagePort       disconnect-in-use guard (impl in workflow module)
```

Adding a provider = one `ApplicationConnector` + one `ActionHandler` adapter +
one `OAuthProvider` enum entry + one additive CHECK widening. The engine,
`ActionHandlerRegistry`, interpolation, DAG scheduler, and retry machinery need
no changes.

## Authorization flow

1. `POST /api/connectors/{provider}/authorize` (JWT) creates server-side state:
   32 random bytes (only the SHA-256 hash is stored), a PKCE verifier when the
   provider supports it (stored AES-256-GCM-encrypted, AAD `oauth-state:<id>`),
   10-minute expiry (configurable). Returns `{authorizationUrl, expiresAt}`;
   the browser navigates there. Scopes are server-defined per provider.
2. The provider redirects to the single backend callback
   `GET /api/oauth/callback/{provider}?code&state` (the one new public
   endpoint — protected by the state credential, since provider redirects
   carry no Trigrid JWT). The code never transits frontend JS or storage.
3. The callback validates/consumes state atomically
   (`UPDATE … WHERE consumed_at IS NULL AND expires_at > now` — exactly one
   concurrent callback wins, so replay and cross-user injection fail closed),
   exchanges the code (+ verifier) at the provider token endpoint, fetches the
   external identity, encrypts tokens into `connected_accounts` (upsert on
   `(owner_id, provider, external_account_id)`), and `302`-redirects to the
   frontend `/integrations?oauth=success|error&provider=<key>` (generic codes
   only; no tokens, codes, or provider error detail in the URL).

PKCE: Google and GitHub use S256 (`code_challenge_method=S256`); Slack is
flagged `pkceSupported=false` until Slack PKCE support is verified — state-based
CSRF protection applies to every provider regardless.

## Token encryption and refresh

- Tokens are encrypted with the existing `CredentialEncryptionService`
  (AES-256-GCM, fresh IV per value, 32-byte `TRIGRID_ENCRYPTION_KEY`) using
  per-purpose AAD: `oauth-account:<accountId>:<ownerId>:access|refresh`.
- `OAuthTokenService.getValidAccessToken` decrypts late (in-memory only),
  refreshes when expiry is within 60 s, and is serialized per account
  (in-process striped lock) plus a `@Version`/ciphertext re-check after the
  provider call to guard cross-instance rotation races.
- Refresh-token rotation: a replacement refresh token replaces the stored
  ciphertext; absence keeps the existing one (Google returns a refresh token
  on consent — reconnect uses `prompt=consent`). Providers that issue
  non-expiring tokens (Slack default, GitHub user tokens) store
  `access_expires_at = NULL` and never refresh.
- `invalid_grant`/revoked refresh → account `EXPIRED`, refresh ciphertext
  wiped, workflows fail non-retryably with `ACCOUNT_RECONNECT_REQUIRED`;
  the UI offers Reconnect (a fresh authorize flow that reactivates the row).
- Disconnect: best-effort provider revocation (Google revoke endpoint, Slack
  `auth.revoke`, GitHub application-token DELETE), then the row is deleted;
  blocked with `409 ACCOUNT_IN_USE` while an ACTIVE workflow references it.
- Tokens never appear in API responses, logs, step data, or history (Phase 7
  `SensitiveJsonMasker` on everything recorded).

## Connector architecture

Each connector declares operations with field descriptors (drives the
directory API and editor forms), a `readOnly` flag, and an `execute` returning
structured output + the provider call's method/URL/status for recording.
All user inputs flow through the existing path-only `{{...}}` interpolation
(engine resolves config before handlers run), so `trigger`, previous-node,
`variables`, and `loop` roots work unchanged. Failures map to Phase 5
semantics: 429/5xx/timeout/network → `RetryableActionException` (exponential
backoff); 401/403-scope/400/404/422 and missing/revoked accounts →
`NonRetryableActionException` (`PROVIDER_*`, `ACCOUNT_*` codes — also added to
`FailureClassifier` so they never retry indefinitely).

Recovery honesty: provider write APIs here have **no idempotency keys**, so a
crash mid-write is uncertain. `ExecutionRecoveryService` treats connector
nodes as safe-to-replay only when the step's persisted `operation` is
read-only (`LIST_*`, `READ_ROWS`); writes dead-letter as `UNCERTAIN_OUTCOME`
for manual retry (same contract as email). Within-execution retries of writes
remain at-least-once — documented limitation, unchanged from Phase 5.

### Google Sheets integration

Scopes: `spreadsheets`, `drive.readonly`, `openid`, `email`
(`access_type=offline`, `prompt=consent`, PKCE S256).
Operations: `LIST_SPREADSHEETS` (Drive `files.list`, spreadsheet MIME type,
paged/capped), `READ_ROWS`, `APPEND_ROWS` (`:append`, `INSERT_ROWS`),
`UPDATE_ROWS` (values overwrite), `CREATE_SPREADSHEET` — via Sheets API v4.

### Slack integration

Scopes: `channels:read`, `chat:write` (bot token). Operations:
`LIST_CHANNELS` (`conversations.list`, public channels),
`SEND_MESSAGE` (`chat.postMessage`, optional `thread_ts`),
`SEND_FORMATTED_MESSAGE` (Block Kit `blocks` + text fallback).
Slack's HTTP-200 `{ok:false}` errors are mapped (auth → non-retryable,
missing scope → non-retryable, rate limit → retryable).

### GitHub integration

Scope: `repo`. PKCE S256 supported. Operations: `LIST_REPOSITORIES`,
`LIST_ISSUES` (`owner/repo` config), `CREATE_ISSUE` (title/body/labels),
`CREATE_ISSUE_COMMENT` (issue number + body), via `api.github.com` with
`Accept: application/vnd.github+json`.

## Database changes

Flyway `V11__phase8_oauth_connectors.sql` with an identical manual copy at
`docs/sql/phase8_oauth_connectors.sql` (additive, idempotent):

- `connected_accounts` — owner FK CASCADE, provider CHECK
  (`GOOGLE|SLACK|GITHUB`), external account/team identity, encrypted
  access/refresh tokens, token type, granted scopes, `access_expires_at`,
  status CHECK (`CONNECTED|EXPIRED|REVOKED`), `last_refreshed_at`,
  `@Version` version column, unique `(owner_id, provider, external_account_id)`.
- `oauth_authorization_states` — owner FK, provider, unique `state_hash`,
  encrypted PKCE verifier, redirect URI, scopes, expiry, `consumed_at`.
- `integration_requests.connected_account_id` (nullable FK, SET NULL) so
  connector calls appear in the Phase 7 history (kinds `GOOGLE_SHEETS`,
  `SLACK`, `GITHUB`).

> **Manual setup (required before starting the Phase 8 backend against
> Supabase):** Hibernate runs with `ddl-auto=validate`, so startup fails
> until the tables exist. Open the Supabase SQL Editor, paste the full
> contents of `docs/sql/phase8_oauth_connectors.sql`, and run it **before**
> deploying the Phase 8 backend. Local Docker/Testcontainers apply V11 via
> Flyway automatically. No SQL was executed against any hosted database by
> the author of this change. Exact SQL is in
> `docs/sql/phase8_oauth_connectors.sql`.

## API endpoints

All additive, `ApiResponse`-wrapped, owner-scoped (cross-owner `404`).

| Method | Endpoint | Notes |
|---|---|---|
| GET | `/api/connectors` | Directory: metadata, operations, `configured`, scopes, connected counts |
| POST | `/api/connectors/{provider}/authorize` | `{authorizationUrl, expiresAt}`; `409 OAUTH_NOT_CONFIGURED` when env is missing |
| GET | `/api/oauth/callback/{provider}` | Public, state-protected; 302 to frontend outcome |
| GET | `/api/connected-accounts?provider=` | Safe projection only (no token fields) |
| GET | `/api/connected-accounts/{id}` | Single account |
| POST | `/api/connected-accounts/{id}/test` | Identity check (refreshes if needed) |
| POST | `/api/connected-accounts/{id}/reconnect` | Fresh authorize URL |
| GET | `/api/connected-accounts/{id}/resources?kind=` | Editor dropdown data (spreadsheets/channels/repositories) |
| DELETE | `/api/connected-accounts/{id}` | Revoke + delete; `409 ACCOUNT_IN_USE` |

Workflow definitions accept `ACTION_GOOGLE_SHEETS`, `ACTION_SLACK`,
`ACTION_GITHUB` with `{operation, connectedAccountId, ...operationFields}`.
Full validation additionally checks operation allowlists and connected-account
ownership (`CONNECTOR_NOT_OWNED`).

## Environment variables

No new **required** variables (unconfigured providers degrade gracefully).
Optional per provider:

```bash
TRIGRID_OAUTH_GOOGLE_CLIENT_ID= / TRIGRID_OAUTH_GOOGLE_CLIENT_SECRET=
TRIGRID_OAUTH_SLACK_CLIENT_ID=  / TRIGRID_OAUTH_SLACK_CLIENT_SECRET=
TRIGRID_OAUTH_GITHUB_CLIENT_ID= / TRIGRID_OAUTH_GITHUB_CLIENT_SECRET=
TRIGRID_FRONTEND_BASE_URL=http://localhost:5173   # post-callback redirect origin
TRIGRID_OAUTH_STATE_TTL_MINUTES=10
```

Redirect URI to register in every provider console:
`<TRIGRID_PUBLIC_BASE_URL>/api/oauth/callback/<provider>`
(e.g. `http://localhost:8080/api/oauth/callback/google` locally).

## Provider developer-console setup

**Google Cloud** — APIs & Services → Credentials → OAuth client ID (Web
application): add the redirect URI above; enable Google Sheets API and Google
Drive API for the project; OAuth consent screen scopes: `spreadsheets`,
`drive.readonly`, `openid`, `email` (sensitive scopes require Google
verification before external production use).

**Slack API** — Your Apps → Create New App → OAuth & Permissions: Bot Token
scopes `channels:read`, `chat:write`; Redirect URLs: the callback above;
install to workspace. Trigrid uses the resulting bot token returned by
`oauth.v2.access`.

**GitHub** — Settings → Developer settings → OAuth Apps → New OAuth App:
Homepage URL (your frontend), Authorization callback URL (the callback
above). No scopes are configured in the app; Trigrid requests `repo` at
authorize time.

Never commit real client secrets; keep them only in backend environment
variables (`.env` is git-ignored; `.env.example` lists blank placeholders).

## Security considerations

State entropy 256-bit, hashed at rest, single-use atomic consume, short TTL,
owner+provider bound (a callback can only ever create an account for the
initiating user). PKCE S256 where supported; verifiers encrypted at rest and
never sent to the browser. Redirect URIs are server-fixed per provider;
frontend origin is allowlist-resolved (`TRIGRID_FRONTEND_BASE_URL`, else first
CORS origin). Client secrets exist only in backend env and are never
serialized. Tokens AES-256-GCM with per-purpose AAD, decrypted late, masked
in records/history, never in browser storage (frontend keeps only its
in-memory JWT; OAuth outcome arrives as a generic query flag that is scrubbed
on dismiss). Provider calls use fixed host templates through the Phase 7
SSRF-safe transport — users cannot supply URLs. Least-privilege scopes per
provider (§above).

## Frontend

- **Integrations page**: OAuth outcome banner (scrubbed on dismiss),
  Application Directory cards (Connect / Connect another account, disabled
  with hint when unconfigured), Connected Accounts list (identity, status,
  scopes, Test, Reconnect when expired, Disconnect with confirm).
- **Workflow editor**: new *Applications* palette section with Google Sheets,
  Slack, and GitHub nodes; per-operation config forms with a connected-account
  picker (owner's accounts for the provider + manual UUID fallback, the
  Phase 7 picker precedent); expression hints on all fields; zod runtime
  schema + serializer round-trip; canvas icons.
- OpenAPI regenerated (`mvn verify -Dopenapi.update=true`, `npm run gen:api`);
  `npm run check:api` passes.

## Testing results

New tests (backend): `Phase8OAuthComponentTest` (RFC 7636 PKCE vector/tamper,
token encryption at rest, valid-token passthrough, refresh + rotation,
revoked-refresh → EXPIRED/reconnect, transient → retryable, cross-owner
account rejection, state consume replay/wrong-provider), 
`Phase8ConnectorComponentsTest` (Sheets read/append/update/create request
shapes + values validation, Slack ok/error mapping incl. rate-limit retryable,
GitHub issue/comment shapes + repo validation, provider status mapping,
handler operation/account validation, refreshed-token header propagation,
registry ↔ `NodeSpecRegistry` parity, recovery read-only replay rules),
`Phase8ConnectorsIT` (authorize URL → callback → encrypted account storage,
state replay rejection, directory/accounts contain no token material,
manual-trigger → Slack action end-to-end with interpolation + history row,
foreign account rejected at activation with 422, cross-owner 404s,
disconnect-in-use 409). All provider HTTP is mocked at the transport/client
seams — no real credentials in CI.

Frontend: `connectorApi.test.ts` (directory/authorize/accounts/test/disconnect
calls, no-token assertions, malformed-payload rejection),
`phase8Connectors.test.ts` (palette section, typed defaults, serializer
round-trip for all three node types, unknown-operation zod rejection).

Results (Java 21, local Docker/Testcontainers):

- Backend `mvn verify`: **321 unit tests + 73 integration tests, BUILD
  SUCCESS** (includes 15 new Phase 8 unit tests + 2 new ITs; OpenAPI
  contract regenerated and passing, `check:api` clean).
- Frontend: `npm run typecheck` clean, `npm test` **294/294 passed**
  (26 files, incl. 9 new Phase 8 tests), `npm run build` succeeds,
  `npm run check:api` passes against the regenerated `frontend/openapi.json`.

## Known limitations

- **No connector triggers in this release.** The initial operations are all
  actions; polling/webhook-based app triggers (new sheet rows, new Slack
  messages, new GitHub issues) are deferred — the palette's Applications
  section contains action nodes only.
- Connector write operations are at-least-once under ambiguous failures
  (providers offer no idempotency keys); see recovery notes above.
- `Retry-After` on provider 429s is not honoured per-failure (Phase 5 policy
  has no per-failure delay hook; same limitation as Phase 7).
- Token refresh serialization is per-instance first-line (striped lock) with
  DB version/ciphertext race guards; a hard multi-instance refresh mutex
  would need the deferred shared-store layer.
- Slack private channels need the additional `groups:read` scope, which is
  deliberately not requested by default; `LIST_CHANNELS` covers public
  channels. Slack PKCE is disabled pending provider-support verification.
- GitHub `repo` scope is broad (needed for private-repository issues);
  public-only deployments may narrow it to `public_repo` deliberately.
- Google `drive.readonly` is a sensitive scope (Google verification required
  for external apps); listing is limited to spreadsheets by query + page size.
- Expired OAuth states are purged opportunistically per owner on issue; no
  global retention job exists yet (same status as other Phase 7 history).

## Manual setup instructions

1. **Database (Supabase):** run `docs/sql/phase8_oauth_connectors.sql` in the
   Supabase SQL Editor before deploying the Phase 8 backend.
2. **Provider apps:** create the three OAuth apps per §Provider setup and set
   the `TRIGRID_OAUTH_*` variables (backend `.env` only).
3. **Verify:** start backend + frontend, open Integrations → Connect Google
   Sheets → consent → lands back with a success banner; then build
   Manualtrigger → Google Sheets `READ_ROWS` (or Slack `SEND_MESSAGE`) with
   the connected account and run it; check Executions and the integration
   request history.
