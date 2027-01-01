# Phase 11 plan — Audit Logging, Activity Tracking & Security Visibility

Status: pre-implementation analysis complete. No implementation code was written before this plan.
Baseline: `main` @ `832c6b9` (pulled/fast-forwarded from `origin/main`, 11 commits, clean tree).

## 1. Existing architecture (verified)

- **Stack**: Java 21, Spring Boot 3.4.1, Maven single module (`backend/pom.xml:7-21`), Spring Web/Security/Data-JPA/Validation/Actuator, Flyway + PostgreSQL, jjwt 0.12.6, springdoc-openapi 2.7.0, Lombok. Tests: JUnit5, spring-security-test, Testcontainers PG17, ArchUnit 1.3.0, Awaitility. No Redis/Kafka/Mongo (queue is `inprocess`).
- **Modular monolith**: `com.trigrid.{action,ai,auth,common,config,connector,engine,execution,integration,monitoring,notification,oauth,organization,security,trigger,user,workflow}`. `monitoring`/`notification` are empty `package-info` placeholders.
- **ArchUnit** (`backend/src/test/java/com/trigrid/ArchitectureTest.java:17-39`): slices `com.trigrid.(*)` must be acyclic; `workflow` must not depend on `engine`; controllers must not depend on repositories. Cross-module calls therefore go through ports in `common.port` (`OrganizationAccessPort`, `WorkflowOwnershipPort`, …).
- **Pattern**: thin controllers (`@AuthenticationPrincipal AuthenticatedUser`, `ApiResponse.ok(...)` envelope) → `@Service` (`@Transactional(readOnly=true)` class-level, `@Transactional` writes, `Clock` injected) → Spring Data repositories. DTOs are records; entities never escape services. Cross-module ports are injected setter-style with `@Autowired(required=false)` and null-checked (e.g. `WorkflowService.java:84-87`).
- **API conventions**: envelope `ApiResponse(success,data,pagination,error,timestamp)` (`common/response/ApiResponse.java:5-27`); manual `page/size` params, defaults `0/20`, size 1–100 validated in services; errors via `ErrorCode` enum (status + message) + `TrigridException`/`ValidationException`, handled by `GlobalExceptionHandler` (`common/exception/GlobalExceptionHandler.java:29-31`). No audit `ErrorCode` exists yet.
- **Auth**: stateless JWT (HS256, DB-reloaded user, `ROLE_<platform role>`), `SecurityConfig` (`@EnableMethodSecurity` but no `@PreAuthorize` anywhere — authorization lives in services). `RequestTraceFilter` (`security/RequestTraceFilter.java:17-39`) puts a validated `X-Request-Id` (`traceId`) in MDC. No code captures IP/User-Agent anywhere.
- **Organization resolution (Phase 10)**: path-based for org management (`/api/organizations/{id}/…`, `organization/OrganizationController.java:60-151`); `X-Organization-Id` header → `OrganizationContextHolder` ThreadLocal for resource APIs. `OrganizationService implements OrganizationAccessPort` (`organization/OrganizationService.java:48`): non-member → `ORGANIZATION_NOT_FOUND` 404 (existence hiding); member lacking permission → `ACCESS_DENIED` 403 (`:131-145`, `common/port/OrganizationAccessPort.java:20-60`). Permission matrix is the single source of truth in `common/security/OrganizationPermission.java:12-26` (OWNER everything; ADMIN = members/integrations/resources, no org deletion; EDITOR = workflows/executions/AI only; VIEWER = read-only). There is **no audit-read permission yet**.
- **DB**: PostgreSQL `trigrid` schema, Flyway-owned (`ddl-auto: validate`, `application.yml:15-29`), UUID PKs `gen_random_uuid()`, `TIMESTAMPTZ … DEFAULT now()`, enum-as-string with `CHECK`, raw-UUID FKs, `IF NOT EXISTS` idempotent migrations. Latest Flyway version is **V12** (`V12__phase10_organizations.sql`); manual Supabase mirrors live in `docs/sql/` (`phase10_team_collaboration.sql` is the V12 twin + verification/rollback comments). **Next migration version: V13.**

## 2. What already exists — reuse, do not duplicate

| Existing piece | Location | Phase 11 reuse / boundary |
|---|---|---|
| `SensitiveJsonMasker` + `DefaultSensitiveDataMasker` | `common/util/SensitiveJsonMasker.java:22-98`, `DefaultSensitiveDataMasker.java:13-39` | Recursive key masking (`password,secret,token,apikey,authorization,credential,cookie,signature,privatekey`) + Bearer/JWT/token text regexes. Audit metadata **must** pass through this before persist. |
| `IntegrationRequestRecorder` | `integration/IntegrationRequestRecorder.java:40-60` | Best persistence template: `@Transactional(REQUIRES_NEW)`, sanitize+truncate, `saveAndFlush`, failures swallowed/logged. |
| `ExecutionLogService` / `execution_logs` | `execution/ExecutionLogService.java:17-59` | Phase 5 per-execution operational lines (masked, append-only) — **not** an audit trail (no actor/org/action). Phase 11 must not add another log here. |
| `execution_attempts` / `step_attempts` / `execution_tasks` (`AttemptHistoryService`, `DurableTaskService`, `ExecutionLifecycleService`) | `execution/*`, `V8__phase5_reliability.sql` | Phase 5 retry/recovery history. Untouched. Phase 11 may add *actor* events for manual retry/cancel (actor is currently only an SLF4J line, `ReliabilityService.java:125,142`) — that is not duplicating attempt history. |
| Reliability/execution read APIs + frontend (`ExecutionsPage`, `ExecutionDetailPage`) | `execution/ExecutionController.java:36-155` | Untouched. Page/pagination/filter patterns are the frontend template for the Activity page. |
| `OrganizationAccessPort` + `OrganizationPermission` matrix | `common/port/OrganizationAccessPort.java`, `common/security/OrganizationPermission.java` | Read-side authorization for the audit API (404 non-member / 403 insufficient role). Phase 11 adds one permission, changing no existing grant. |
| `RequestTraceFilter` MDC `traceId` | `security/RequestTraceFilter.java:31` | `request_id` on every audit row (already exposed on errors via `GlobalExceptionHandler`). |
| `Clock` bean, `ApiResponse`/`PaginationMeta`, `ErrorCode`/`ValidationException` | `config/ClockConfig.java`, `common/response`, `common/exception` | Timestamps, envelope, pagination metadata, validation errors — follow existing conventions exactly. |
| AD-hoc SLF4J `log.info` in services (org created/deleted, role changed, invite created/accepted, workflow create/update/activate/delete/rotate, integration CRUD, …) | `OrganizationService.java:170,243,280-300,347,429`; `WorkflowService`, `IntegrationService` | These call sites define the Phase 11 event inventory. SLF4J lines stay (they are ops logs, not queryable history); some mutations (org update, member leave, invitation cancel/reject) have **no** log line today — audit fills exactly that gap. |
| Frontend patterns: `organizationApi.ts` (Zod + `unwrap`), `ExecutionsPage` (filters/pagination/empty/error), `TeamPage` (param-scoped org page, role-gated section), `organizationStore` role helpers | `frontend/src/features/organizations/*`, `features/executions/pages/ExecutionsPage.tsx`, `stores/organizationStore.ts` | Template for `activityApi.ts` + `ActivityPage.tsx`. Org pages currently have **no page tests** (only `organizationApi.test.ts`) — Phase 11 adds the first org-page tests. |
| `docs/07_SECURITY.md:352-375` §13 | Masking table + audit event table (login, password change, workflow activate/deactivate/delete, webhook rotation, credential CRUD, SSRF block, admin actions) | Normative input for redaction rules and the event list. |

**Verified absence**: no `audit`/`activity` code, table, permission, or endpoint exists in backend or frontend today (grep + entity/migration inventory). Phase 9 explicitly built no AI audit table.

## 3. Identified gaps

1. No persisted, queryable, organization-scoped audit trail: role changes overwrite in place (`OrganizationMember.changeRole`), member removal deletes the row, org deletion deletes members/invitations — no before/after history survives.
2. SLF4J-only trails are incomplete and unqueryable; actor for manual execution retry/cancel is not persisted anywhere.
3. No `VIEW_AUDIT_LOG` permission; EDITOR/VIEWER audit access policy undefined.
4. No correlation id on business events (MDC `traceId` exists but is never persisted outside execution logs' scope).
5. Denial events (403s, cross-org probes) leave no security trail.
6. Frontend has no organization Activity/Audit view.

## 4. Proposed module structure (`com.trigrid.audit`)

New dedicated slice, depending only on `common` (+ `user` repository for actor display-name resolution):

```
backend/src/main/java/com/trigrid/
  common/security/AuditActionType.java        // enum (see §5)
  common/security/AuditResourceType.java      // enum
  common/port/AuditRecorderPort.java          // record(...) + recordDenied(...) + AuditEventCommand record
  common/exception/ErrorCode.java             // + AUDIT_EVENT_NOT_FOUND (404)
  common/security/OrganizationPermission.java // + VIEW_AUDIT_LOG (OWNER, ADMIN)
  audit/
    AuditLog.java                             // entity, @Table(schema="trigrid"), append-only
    AuditLogRepository.java                   // JpaRepository + JpaSpecificationExecutor, save only in practice
    AuditService.java                         // implements AuditRecorderPort; recording + read API
    AuditController.java                      // GET list/detail (+ /activity alias)
    AuditLogSpecifications.java               // org/action/actor/resource/date filters, whitelisted sort
    AuditDescriptions.java                    // central human-readable description templates
    dto/AuditDtos.java                        // AuditEventResponse (+ metadata JsonNode), page carrier reuse
```

Critical ArchUnit point: `AuditActionType`/`AuditResourceType`/`AuditEventCommand` **must live in `common`** — if they lived in `audit`, `common.port` (which callers in every slice use) would depend on `audit` while `audit` depends on `common` → slice cycle. `audit` depends on `common` and `user` only; no slice depends on `audit` except through `common.port`.

**Recording API** (`AuditRecorderPort`, implemented by `AuditService`):
- `record(AuditEventCommand)` — `@Transactional` (REQUIRED, participates in caller's tx). Called by source services **after** the mutation `saveAndFlush`, before return: if the tx later rolls back, the audit row rolls back too (transaction-aware; no false success events).
- `recordDenied(AuditEventCommand)` — `@Transactional(REQUIRES_NEW)`, best-effort (catch + log, modeled on `IntegrationRequestRecorder:51-59`). Used for access-denied/probe events that must survive the caller's rollback.
- Callers inject optionally (`@Autowired(required=false)` setter, following `WorkflowService.java:86-87`) and null-check via a small private helper. In Spring runtime the bean always exists; in hand-built unit tests null = no-op (same fallback contract as `OrganizationAccessPort`).

**Call-site denials**: the single choke points are `OrganizationService.requirePermission` (insufficient-role 403 branch) and `requireMemberWithPermission` (403 branch), plus the non-member branch of `resolveOrganization` (probe). Recording `ACCESS_DENIED`/`AUTHORIZATION_FAILURE` there (org-scoped branch only, `REQUIRES_NEW`) covers denials from every module — including `VIEW_AUDIT_LOG` denials on the audit endpoints themselves — with one hook each, no per-service duplication.

**Command fields**: `actorId, organizationId, actionType, resourceType, resourceId, resourceName, metadata(Map)`. The recorder resolves `actorEmail`/`actorDisplayName` snapshots via `UserRepository`, stamps `createdAt` from `Clock`, copies MDC `traceId` → `requestId`, masks/truncates metadata, and generates `description` centrally (no per-call-site prose, no secret material ever).

## 5. Audit events (Phase 11 scope)

Action types (`AuditActionType`), each recorded once, after success (except denials):

- **Organization**: `ORGANIZATION_CREATED`, `ORGANIZATION_UPDATED` (name/description — the settings page *is* this update; no separate settings object exists), `ORGANIZATION_DELETED`.
- **Members/invitations**: `MEMBER_INVITED`, `MEMBER_JOINED` (accept), `MEMBER_ROLE_CHANGED` (metadata: previous/new role), `MEMBER_REMOVED`, `MEMBER_LEFT`, `INVITATION_CANCELLED`, `INVITATION_REJECTED`.
- **Workflow**: `WORKFLOW_CREATED`, `WORKFLOW_UPDATED`, `WORKFLOW_DELETED`, `WORKFLOW_ACTIVATED`, `WORKFLOW_DEACTIVATED`, `WORKFLOW_WEBHOOK_SECRET_ROTATED` (§13.2 of `07_SECURITY.md`; never the secret).
- **Integration**: `INTEGRATION_CREATED`, `INTEGRATION_CONFIGURATION_UPDATED`, `INTEGRATION_DELETED`; **connected accounts**: `CONNECTED_ACCOUNT_CONNECTED`, `CONNECTED_ACCOUNT_DISCONNECTED`, `CONNECTED_ACCOUNT_CONFIGURATION_UPDATED` (if a config-update op exists).
- **Execution actor events** (who, not retry history): `EXECUTION_CANCEL_REQUESTED`, `EXECUTION_RETRY_REQUESTED` (manual API ops only; poller/recovery/schedule runs are system-side and unrecorded).
- **Security**: `ACCESS_DENIED` (member lacking permission, 403), `AUTHORIZATION_FAILURE` (non-member requesting an org by id, 404 probe).

Hook points (all already have actor id + org id at the call site): `OrganizationService.create/update/delete/invite/updateRole/removeMember/leave/cancelInvitation/acceptInvitation/rejectInvitation`; `WorkflowService.create/update/delete/activate/deactivate` (+ webhook rotate); `IntegrationService.create/update/delete`; `ConnectorAccountService.connect/disconnect`; `ReliabilityService.cancel/retry`. Metadata may carry only safe facts (old/new role, resource name, counts) — never payloads, definitions, URLs with query secrets, or credential values.

**Explicitly deferred** (documented, not silently dropped): login success/failure and password events (§13.2) — they have no organization context at authentication time and the feed is org-scoped; IP/User-Agent capture (no holder exists today; `requestId` correlation ships now). Both are additive later via the nullable `actor_id`/`organization_id` columns. No AI-generation events (Phase 9 drafts are stateless by design).

**Org-delete ordering**: `ORGANIZATION_DELETED` is recorded *before* members/org rows are deleted in the same tx, so the FK insert succeeds; `ON DELETE SET NULL` then nulls `organization_id` on surviving rows (history retained, no longer reachable through org endpoints). Same reasoning keeps member-removal events valid (raw UUIDs, no FK to the member row).

## 6. Database changes

Flyway `V13__phase11_audit_logging.sql` + identical manual twin `docs/sql/phase11_audit_logging.sql` (header + verification queries, per Phase 10 convention). **SQL is authored only — not executed against Supabase.**

Table `trigrid.audit_logs` (append-only; no `updated_at`):

| Column | Type | Notes |
|---|---|---|
| `id` | `UUID PK DEFAULT gen_random_uuid()` | entity `@GeneratedValue(UUID)` |
| `organization_id` | `UUID REFERENCES organizations(id) ON DELETE SET NULL` (nullable) | nullable for legacy/system/denial rows + post-deletion retention |
| `actor_id` | `UUID REFERENCES users(id) ON DELETE SET NULL` (nullable) | null = system/unknown |
| `actor_email`, `actor_display_name` | `VARCHAR(255)` nullable | write-time snapshots (display survives member removal) |
| `action_type` | `VARCHAR(60) NOT NULL CHECK (…all §5 values…)` | mirrors `AuditActionType` |
| `resource_type` | `VARCHAR(60) NOT NULL CHECK (…)` | mirrors `AuditResourceType` |
| `resource_id` | `UUID` nullable | raw UUID, survives resource deletion |
| `resource_name` | `VARCHAR(255)` nullable | masked/truncated display name snapshot |
| `description` | `VARCHAR(500) NOT NULL` | generated centrally |
| `metadata` | `JSONB` nullable | masked via `SensitiveJsonMasker`, size-capped (§8) |
| `request_id` | `VARCHAR(64)` nullable | MDC `traceId` |
| `created_at` | `TIMESTAMPTZ NOT NULL DEFAULT now()` | `Clock`-stamped by entity |

Indexes (all org-leading, matching the feed's query shapes):
`idx_audit_logs_org_created (organization_id, created_at DESC)`,
`idx_audit_logs_org_actor_created (organization_id, actor_id, created_at DESC)`,
`idx_audit_logs_org_action_created (organization_id, action_type, created_at DESC)`,
`idx_audit_logs_org_resource (organization_id, resource_type, resource_id, created_at DESC)`.

RLS: `ENABLE ROW LEVEL SECURITY` + guarded (`auth` schema exists) OWNER/ADMIN member-read policy modeled on the invitations policy in `V12:143-150`. Immutability is application-level (no update/delete endpoints; repository writes are save-only in `AuditService`; no DB trigger — a trigger would break the org-delete `SET NULL`).

## 7. API design (existing conventions: `ApiResponse` envelope, manual page/size)

- `GET /api/organizations/{organizationId}/audit-logs` — paginated feed. Params: `page=0`, `size=20` (1–100), `actionType`, `actorId`, `resourceType`, `from`, `to` (ISO instants, `from <= to` else 400), `sort=createdAt,desc|asc` (whitelist only). Default sort `createdAt DESC, id DESC` (stable pagination).
- `GET /api/organizations/{organizationId}/activity` — alias mapping to the same handler (spec uses both names; one implementation, no logic duplication).
- `GET /api/organizations/{organizationId}/audit-logs/{eventId}` — detail (incl. masked metadata). Unknown or cross-org id → `AUDIT_EVENT_NOT_FOUND` 404 (no cross-org existence leak).
- No POST/PUT/DELETE endpoints exist for audit records (ordinary users can never modify/delete history).
- Authorization (service layer, via `OrganizationAccessPort`): non-member → `ORGANIZATION_NOT_FOUND` 404 (existence hiding, incl. probing other orgs by id); member without `VIEW_AUDIT_LOG` (EDITOR/VIEWER) → `ACCESS_DENIED` 403, and the attempt itself is recorded. Path org id is always taken from the URL and re-validated — header manipulation cannot widen scope (endpoints do not use `X-Organization-Id`).
- DTO: `AuditEventResponse(id, organizationId, actorId, actorEmail, actorDisplayName, actionType, resourceType, resourceId, resourceName, description, metadata, requestId, createdAt)` — never the JPA entity. New `ErrorCode.AUDIT_EVENT_NOT_FOUND` (404). Committed OpenAPI snapshot must be regenerated (`mvn verify -Dopenapi.update=true` → `npm run gen:api`) or `OpenApiContractIT` fails.

## 8. Security considerations

- **Permission**: `VIEW_AUDIT_LOG` granted to OWNER/ADMIN only, added to the existing matrix enum (no existing grant changes). EDITOR/VIEWER get 403 on both endpoints; frontend hides the nav entry for known non-OWNER/ADMIN roles but backend enforcement is authoritative.
- **Redaction**: metadata passes `SensitiveJsonMasker.maskNode` (key-based + text-pattern) and is size-capped (oversized → replaced with `{"truncated":true}`); `description`/`resource_name` are text-masked and truncated (500/255). **Never** stored: passwords, access/refresh tokens, OAuth secrets, API keys, `Authorization` headers, credential values, webhook secrets, invitation tokens/links (invite events carry email/role only — never token or link).
- **Isolation**: every read requires membership in the path org; filters are built as Specifications AND-ed with `organization_id = pathId`; detail lookup is `(id, organization_id)` scoped. Denied probes are recorded, not leaked.
- **Immutability**: append-only by construction (save-only service/repository usage, no mutating endpoints). Audit writes participate in the caller's tx for success events; denial writes use `REQUIRES_NEW` best-effort so a recording failure never masks the original 403/404.
- No new dependencies, no auth-architecture changes, no `@PreAuthorize` introduction.

## 9. Frontend changes (existing design system, no redesign)

- New feature slice `frontend/src/features/organizations/`: `api/activityApi.ts` (Zod schemas + `unwrap`/paginated envelope, modeled on `organizationApi.ts`/`executionApi.ts`), `pages/ActivityPage.tsx`, `components/AuditActionBadge.tsx`.
- Route `/organizations/:organizationId/activity` inside the `AppLayout` block (`AppRouter.tsx:54-55` neighbors); sidebar “Activity” link following the dynamic Team-link pattern (`AppLayout.tsx:53-58`); “Activity” pill on `OrganizationsPage` rows beside Team/Settings. `organizationStore` gains a `canViewAuditLog(role)` helper (OWNER/ADMIN) mirroring `canManageMembers`.
- Page (from `ExecutionsPage` skeleton + `TeamPage` org semantics): action-type select, actor select (populated from `getMembers`, org-scoped), resource-type select, from/to `datetime-local` inputs; timeline/table rows with actor name/email, snake-case-agreeable action badge + description, resource type/name, formatted timestamp; row click loads `GET …/audit-logs/{eventId}` into a detail panel (metadata `<pre>`); pagination footer (Prev / “Page X of Y” / Next); distinct loading (`role="status"`), empty (filtered vs truly-empty copy), error (with Retry), and access-restricted (403 → friendly “Owners and admins can view audit activity”) states. API error mapping added in `lib/apiErrors.ts` for the new code.
- Frontend calls pass the org id in the path (TeamPage style); the auto `X-Organization-Id` header is harmless redundancy.

## 10. Testing strategy

- **Backend unit** (`Phase11AuditTest`): metadata redaction (sensitive keys + Bearer/JWT text), description templates, recorder no-op when port absent, `VIEW_AUDIT_LOG` matrix assertions, specification/filter construction + pagination validation (`from > to`, bad size/page, sort whitelist). Follow `Phase10OrganizationTest` style; existing tests untouched.
- **Backend integration** (`Phase11AuditIT`, extends `IntegrationTestBase`, real Flyway V13 + Testcontainers): success events recorded for org create/update, member invite/role-change/remove, workflow create/activate/delete, integration create/update; failed operations (validation/403 mid-op) create **no success** event; EDITOR/VIEWER audit access → 403 **and** an `ACCESS_DENIED` row; non-member/cross-org → 404 for list and detail; filters (action/actor/resource/date) + pagination compose correctly; denial probes recorded; PUT/DELETE on audit endpoints → 404/405 (immutability); persisted metadata contains no secret values.
- **Frontend** (`activityApi.test.ts`, `ActivityPage.test.tsx`, `organizationApi`-style spies + `ExecutionsPage`-style page tests via `testUtils`): list rendering, loading/empty/error states, filter + pagination param assertions, detail fetch, 403 restricted state.
- **Suites**: full backend `mvn test` (+ failsafe ITs incl. `OpenApiContractIT` after snapshot regen, `ArchitectureTest` slice check) and frontend `npm test` + `npm run typecheck`/`build`. Docker availability for Testcontainers is verified before claiming IT results.

## 11. Milestones

1. **M1 Contracts**: `OrganizationPermission.VIEW_AUDIT_LOG`, `AuditActionType`/`AuditResourceType`, `AuditRecorderPort` + command, `ErrorCode.AUDIT_EVENT_NOT_FOUND`, V13 migration + `docs/sql/phase11_audit_logging.sql` (authored, **not executed**), entity/repository matching the SQL exactly.
2. **M2 Recorder**: `AuditService` (masking, truncation, snapshots, descriptions, `record`/`recordDenied`), unit tests for redaction/templates/matrix. Slice/ArchUnit green.
3. **M3 Call-site instrumentation**: organization/member/invitation events + denial hooks in `OrganizationService`; workflow, integration, connected-account, manual execution cancel/retry events. No behavior change to existing flows.
4. **M4 Read API**: `AuditController` list/detail (+`/activity` alias), specifications, DTOs; OpenAPI snapshot regeneration.
5. **M5 Frontend**: `activityApi`, `ActivityPage`, route/nav/store/apiErrors wiring.
6. **M6 Tests**: backend unit + IT (`Phase11AuditIT`), frontend tests; run all suites (backend test+IT, frontend test+typecheck+build).
7. **M7 Docs**: `docs/PHASE11_IMPLEMENTATION.md` (architecture, permission matrix, endpoints, SQL instructions, manual test script, limitations).

## 12. Constraints honored

No Phase 5 execution-log/retry duplication; no Phase 10 authorization rework (one additive permission); additive/idempotent SQL only; no new infrastructure or dependencies; no Supabase execution; no git commit/push.
