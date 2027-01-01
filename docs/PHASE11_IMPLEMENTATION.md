# Phase 11 implementation — Audit Logging, Activity Tracking & Security Visibility

Status: **implemented and automated-tested** against local Flyway/Testcontainers.
**Pending deployment**: the Supabase SQL (`docs/sql/phase11_audit_logging.sql`) has
**not** been executed — run it manually (see §8) before starting the Phase 11 backend
against Supabase (`ddl-auto: validate`).

Pre-implementation analysis: [`PHASE11_PLAN.md`](PHASE11_PLAN.md).

## 1. Architecture

New dedicated slice `com.trigrid.audit` in the existing modular monolith. Every other
module records audits through `common.port.AuditRecorderPort` (setter-injected,
`@Autowired(required = false)`, null-safe — the Phase 10 pattern), and the audit slice
resolves authorization through `common.port.OrganizationAccessPort`. The action/resource
enums (`common.security.AuditActionType`, `AuditResourceType`) live in `common` so no
slice depends on `audit` and the ArchUnit slice graph stays acyclic
(`ArchitectureTest` green).

Two recording modes:

- **`record(...)`** — participates in the caller's transaction. Call sites record
  *after* the mutation is flushed, so a rollback erases the audit row too (no false
  success events).
- **`recordDenied(...)`** — `REQUIRES_NEW`, best-effort (modeled on
  `IntegrationRequestRecorder`): denial/probe events survive the caller's rollback and
  a recording failure never masks the original error.

`AuditService` resolves the Phase 10 port through a lazy
`ObjectProvider<OrganizationAccessPort>` constructor parameter (plus a non-autowired
setter used only by unit tests). A direct setter/constructor cycle
`OrganizationService ↔ AuditService` failed context startup during development; the
lazy provider breaks it (same technique as `ConnectorAccountService`'s usage port).

Non-duplication boundaries respected: Phase 5 `execution_logs`/`execution_attempts`/
`step_attempts` untouched; Phase 11 adds only the *actor* events for manual
cancel/retry. Phase 9 AI remains stateless with no audit rows. Phase 10 RBAC unchanged
except one additive permission.

## 2. New modules/files

Backend (`backend/src/main/java/com/trigrid/`):

- `audit/AuditLog.java` — append-only entity (`trigrid.audit_logs`)
- `audit/AuditLogRepository.java` — save + scoped reads only; no update/delete use
- `audit/AuditService.java` — `AuditRecorderPort` impl (recording) + read API
- `audit/AuditController.java` — `GET …/audit-logs`, `GET …/activity` (alias), `GET …/audit-logs/{eventId}`
- `audit/AuditLogSpecifications.java` — org-scoped feed filters
- `audit/AuditDescriptions.java` — central description templates
- `audit/dto/AuditDtos.java` — `AuditEventResponse`, `AuditEventPage`
- `common/port/AuditRecorderPort.java` — port + `AuditEventCommand`
- `common/security/AuditActionType.java` (27 values), `common/security/AuditResourceType.java` (7 values)
- `common/security/OrganizationPermission.java` — added `VIEW_AUDIT_LOG`
- `common/exception/ErrorCode.java` — added `AUDIT_EVENT_NOT_FOUND` (404)

Modified services (hook points only, no behavior change): `OrganizationService`
(success events + centralized denial hooks in `requirePermission`,
`requireMemberWithPermission`, `requireMember`, `resolveOrganization`),
`WorkflowService` (create/update/activate/deactivate/delete/webhook rotate×2),
`IntegrationService` (create/update/activate/deactivate/delete),
`ConnectorAccountService` (disconnect), `OAuthCallbackService` (first connect only —
reconnects emit no duplicate), `ReliabilityService` (manual cancel/retry actor events).

Frontend: `features/organizations/api/activityApi.ts` (+ tests),
`features/organizations/pages/ActivityPage.tsx` (+ tests),
`features/organizations/components/AuditActionBadge.tsx`, route
`/organizations/:organizationId/activity`, sidebar “Activity” entry, “Activity” pill on
the organizations list (OWNER/ADMIN roles only), `canViewAuditLog` in
`stores/organizationStore.ts`, `AUDIT_EVENT_NOT_FOUND` friendly message in
`lib/apiErrors.ts`, regenerated `frontend/openapi.json` + `src/types/api/schema.d.ts`.

## 3. Database schema

Flyway `V13__phase11_audit_logging.sql` (local/tests) and its manual Supabase twin
`docs/sql/phase11_audit_logging.sql` (identical body + header/verification/rollback
comments — same convention as Phase 10). One table, additive only:

`trigrid.audit_logs(id UUID PK, organization_id UUID → organizations ON DELETE SET NULL,
actor_id UUID → users ON DELETE SET NULL, actor_email, actor_display_name,
action_type CHECK(27), resource_type CHECK(7), resource_id, resource_name,
description, metadata JSONB, request_id, created_at)` — no `updated_at` (append-only).
Indexes: `(organization_id, created_at DESC)`, `(…, actor_id, created_at DESC)`,
`(…, action_type, created_at DESC)`, `(…, resource_type, resource_id, created_at DESC)`.
RLS enabled with a guarded OWNER/ADMIN member-read policy (backend service role bypasses
RLS; the policy governs PostgREST only). Enum↔CHECK sync verified programmatically
(27/27 actions, 7/7 resource types).

Event lifecycle: mutation flushed → `record()` in same tx → row commits atomically with
the business change. Denials: port check fails → `recordDenied()` in `REQUIRES_NEW` →
original 403/404 propagates. `ORGANIZATION_DELETED` is recorded *before* the org rows are
deleted in the same tx; the FK `SET NULL` then detaches the surviving row.

Redaction (defense in depth, all at write time): metadata passes
`SensitiveJsonMasker` (key-based + Bearer/JWT/token text patterns) and is size-capped
(>8 KiB JSON → `{"truncated": true}`); `resource_name`/`description`/actor fields are
text-masked and truncated (255/500/64). Never stored: passwords, tokens, API keys,
`Authorization` headers, credential values, webhook secrets, invitation tokens/links
(invite events carry email + role only). `request_id` is the existing MDC `traceId`.

## 4. API endpoints

| Endpoint | Description |
|---|---|
| `GET /api/organizations/{organizationId}/audit-logs` | Paginated feed. Params: `page=0`, `size=20` (1–100), `actionType`, `actorId`, `resourceType`, `from`, `to` (ISO instants, `from ≤ to` else 400), `sort=createdAt,asc\|desc` (whitelist, default desc, `id` tie-break) |
| `GET /api/organizations/{organizationId}/activity` | Alias of the above (same handler) |
| `GET /api/organizations/{organizationId}/audit-logs/{eventId}` | Single event incl. masked metadata; unknown/cross-org id → `AUDIT_EVENT_NOT_FOUND` 404 |

No POST/PUT/DELETE exists for audit records (verified by IT: 405). Responses use the
standard envelope + `PaginationMeta`; DTOs only, never entities.

## 5. Permission matrix (change in bold)

`VIEW_AUDIT_LOG` — **OWNER ✓, ADMIN ✓, EDITOR ✗, VIEWER ✗** (new). All Phase 10 grants
unchanged. Enforcement: path org id → membership required (non-member → 404
`ORGANIZATION_NOT_FOUND`, existence hiding) → `VIEW_AUDIT_LOG` required (member without
it → 403 `ACCESS_DENIED`). Both denial shapes are themselves recorded
(`AUTHORIZATION_FAILURE` / `ACCESS_DENIED` with `permission` metadata), including
denied attempts on the audit endpoints. The `X-Organization-Id` header plays no role in
these endpoints, so header manipulation cannot widen scope.

## 6. Frontend functionality

`ActivityPage` (route above): filter selects for action type / actor (populated from
`listMembers`, best-effort) / resource type, `datetime-local` from–to inputs, timeline
table (actor name + email, action badge + description, resource type/name, formatted
timestamp), pagination footer (Prev / “Page X of Y” / Next), row “Details” loading
`GET …/audit-logs/{eventId}` into a detail panel (fields + pretty-printed masked
metadata), and distinct loading (`role="status"`), empty (filtered vs. unfiltered copy),
error (with Retry) and restricted (403 → “Only organization owners and admins can view
audit activity”) states. Patterns/classes copied from `ExecutionsPage`/`TeamPage` —
no new design language.

## 7. Testing results (automated)

- **Backend unit**: `Phase11AuditTest` — 16 tests (permission matrix, descriptions,
  metadata redaction incl. nested keys + Bearer text, oversized-metadata truncation,
  actor snapshot + MDC `traceId`, `recordDenied` failure swallowing, read
  authorization/validation, OrganizationService denial hooks). Full suite:
  **373 unit tests pass** (`mvn verify`, includes `ArchitectureTest`).
- **Backend integration**: `Phase11AuditIT` — 8 tests (real Flyway V13 + Testcontainers
  PG17): lifecycle events recorded & feed readable by OWNER/ADMIN; failed update creates
  no success event; invite/role-change events with the raw invitation token absent from
  persisted metadata; EDITOR/VIEWER 403 + `ACCESS_DENIED` rows recorded, non-member 404 +
  `AUTHORIZATION_FAILURE` row; cross-org list/detail hidden (404); filters
  (action/actor/resource/date) + pagination + inverted-range 400 + ascending sort;
  sensitive metadata masked end-to-end through the API; PUT/DELETE/POST on audit
  endpoints → 405. Full IT suite: **81 tests pass** (incl. `OpenApiContractIT` against
  the regenerated snapshot).
- **Frontend**: `activityApi.test.ts` (4) + `ActivityPage.test.tsx` (7: rows, empty,
  error+retry, 403 restricted state, action-filter refetch, pagination, detail view) —
  full suite **317 tests pass (31 files)**; `npm run typecheck` and `npm run build` pass;
  `npm run check:api` passes. Docker was started locally for Testcontainers.

No existing tests were deleted, skipped, or weakened.

## 8. SQL execution instructions (manual, Supabase)

1. Open the Supabase SQL Editor for the Trigrid project.
2. Run **`docs/sql/phase11_audit_logging.sql`** in full (idempotent: `IF NOT EXISTS`
   everywhere; the RLS policy is dropped/recreated inside its guarded block).
3. Run the verification queries at the end of the file (table exists, 4 indexes,
   rows start empty).
4. Only then start/restart the backend (Flyway V13 will see the schema already applied;
   Hibernate `validate` requires the table to exist). Locally, Flyway V13 applies
   automatically — no manual step.

## 9. Manual testing instructions

1. Sign in as an organization OWNER. Create/rename an organization, invite a member,
   change a member’s role, create and activate a workflow.
2. Open **Activity** in the sidebar (or the “Activity” pill on the Organizations page):
   confirm the events appear newest-first with actor email, badge, description, resource.
3. Filter by action type, actor, resource type, and a date window; page through results;
   open **Details** on the member-invite row and confirm no token/link is shown.
4. Sign in as an EDITOR (or VIEWER) member: Activity link is hidden; opening
   `/organizations/{id}/activity` directly shows the restricted message. As OWNER,
   confirm an `Access denied` event was recorded for that attempt.
5. Sign in as a user from another organization: the feed URL returns “organization could
   not be found” (404 existence hiding).

## 10. Deployment considerations & known limitations

- Deploy order: SQL first, then backend, then frontend (backend `validate` fails
  without the table; frontend is safe to deploy independently — it only adds a page).
- History is **not backfilled**: events begin at deployment (pre-Phase 11 SLF4J lines
  remain ops logs only). Organization deletion retains rows with `organization_id`
  nulled (no longer reachable via the API).
- Deferred (documented, additive later): login/password events (no org context at auth
  time; nullable columns already allow them), IP/User-Agent capture (no holder exists;
  `request_id` correlation ships now), retention/purge policy, export.
- Denial recording covers the centralized Phase 10 port checks (`requirePermission`,
  `requireMember*`, `resolveOrganization`); legacy (non-org) denials and portal-level
  failures before the service layer are not recorded.
- Audit volume grows with member/workflow/integration mutations only (no execution
  internals); indexes keep feed queries org-scoped. No retention job in this phase.
