# Phase 10 — Team Collaboration & Organization Management

Multi-user organizations with secure invitations, backend-enforced RBAC
(OWNER / ADMIN / EDITOR / VIEWER) and organization-level resource isolation,
built additively on Phases 1–9. Existing single-user behaviour is preserved:
legacy rows keep working owner-scoped, and every pre-existing user gets a
personal organization (owner membership) via the migration backfill.

## Architecture changes

- New `com.trigrid.organization` module: `Organization`, `OrganizationMember`,
  `OrganizationInvitation` entities, repositories, `OrganizationService`
  (implements the authorization port) and `OrganizationController`.
- Centralized authorization lives behind `common.port.OrganizationAccessPort`
  (implemented by `OrganizationService`) so other modules never depend on
  organization persistence — the ArchUnit acyclic-slice rule is preserved.
  Role/permission enums live in `common.security` (`OrganizationRole`,
  `OrganizationPermission`, `OrganizationContextHolder`).
- Active organization is selected with the `X-Organization-Id` header. The JWT
  filter copies it into `OrganizationContextHolder` (the id is not a secret;
  membership is re-verified on every request by the backend).
- `organization_id` (nullable) added to `workflows`, `integrations`,
  `credentials`, `connected_accounts`, `executions`. `owner_id` (creator) is
  kept unchanged: runtime lookups (credentials, OAuth tokens, workflow
  validation, execution engine) keep resolving against the creator, while
  user-facing operations check the actor's organization role.
- Resource services (`WorkflowService`, `ExecutionService`,
  `ReliabilityService`, `IntegrationService`, `ConnectorAccountService`,
  `TriggerServiceImpl`, AI services, connector authorize/reconnect) enforce
  permissions through the port. Non-members always receive the resource's
  404 (existence hiding); members with an insufficient role receive 403.
- Webhooks/schedules are actor-less (token/active-workflow based) and are
  unchanged. Manual runs require `EXECUTE_WORKFLOWS`.
- Frontend: organization switcher in the app layout, Organizations page
  (list/create/activate, pending invitations for your email), Team page
  (members, roles, removal confirmation, invite + pending invitations),
  Organization settings page, and the invitation accept page
  (`/invitations/accept?token=…`). Only the non-secret organization id is
  kept in `localStorage`; access tokens remain memory-only.

## Organization & membership model

- Every organization has exactly one owner (`organizations.owner_id`, the
  creator) who holds the OWNER membership. Ownership transfer is out of
  scope; the owner role can never be granted or changed via the API.
- Membership is a row in `organization_members` (unique per org+user) with a
  role. `GET /api/organizations` auto-provisions a "Personal workspace"
  organization for accounts that have no memberships yet.
- Deleting an organization is OWNER-only. Organization-scoped resources keep
  their `owner_id` and lose `organization_id` (`ON DELETE SET NULL`), falling
  back to legacy owner-only access — nothing is exposed or deleted silently.

## Role–permission matrix

Enforced in `OrganizationPermission` (backend services); the frontend only
hides controls, never grants access.

| Permission | OWNER | ADMIN | EDITOR | VIEWER |
|---|---|---|---|---|
| View organization / list members | ✓ | ✓ | ✓ | ✓ |
| Update organization name/description | ✓ | ✓ | | |
| Delete organization | ✓ | | | |
| Manage members & invitations | ✓ | ✓ | | |
| Read workflows / executions / logs | ✓ | ✓ | ✓ | ✓ |
| Create/edit/activate/delete workflows, rotate webhook secrets | ✓ | ✓ | ✓ | |
| Execute workflows, cancel/retry executions | ✓ | ✓ | ✓ | |
| Debug executions with AI | ✓ | ✓ | ✓ | |
| Read integrations / connected accounts | ✓ | ✓ | ✓ | ✓ |
| Create/edit/test/delete integrations, disconnect accounts, OAuth authorize | ✓ | ✓ | | |
| AI generate/validate/suggest/approve | ✓ | ✓ | ✓ | |

Privilege-escalation guards: OWNER cannot be granted by invitation or role
update; ADMIN actors cannot grant ADMIN/OWNER or modify/remove other ADMINs
or the owner; nobody can change their own role or remove the owner.

## Invitation lifecycle

1. OWNER/ADMIN creates an invitation (`POST /api/organizations/{id}/invitations`)
   for an email + role (EDITOR/VIEWER, or ADMIN for OWNER actors only).
2. A 256-bit `SecureRandom` token is generated; only its SHA-256 hash is
   stored (`token_hash`). The raw token/link is returned once in the create
   response and is never logged. There is no email provider, so the link is
   a secure invitation-link flow the admin shares out-of-band.
3. The invitee opens `/invitations/accept?token=…` while signed in with the
   invited email, previews the organization, then accepts (or rejects).
   Acceptance requires the authenticated user's email to match the invited
   email, the token to be `PENDING` and unexpired — it then creates the
   membership and marks the invitation `ACCEPTED` (single-use).
4. Expired pending invitations are lazily marked `EXPIRED`; cancelled ones
   are `CANCELLED`. Duplicate pending invitations and duplicate memberships
   are rejected with 409. Default TTL is 7 days
   (`TRIGRID_INVITATION_TTL_DAYS`, clamped 1–90).

## API endpoints

All endpoints are authenticated (JWT) and documented in OpenAPI
(`/v3/api-docs`, regenerated `frontend/openapi.json` + `schema.d.ts`).

| Method & path | Purpose |
|---|---|
| `POST /api/organizations` | Create (creator becomes OWNER) |
| `GET /api/organizations` | List my organizations (auto-provisions personal org) |
| `GET /api/organizations/{id}` | Details + my role + member count |
| `PUT /api/organizations/{id}` | Update name/description (OWNER/ADMIN) |
| `DELETE /api/organizations/{id}` | Delete (OWNER only) |
| `POST /api/organizations/active` | Validate an organization to mark active |
| `POST /api/organizations/{id}/leave` | Leave (owner cannot) |
| `GET /api/organizations/{id}/members` | List members |
| `PUT /api/organizations/{id}/members/{userId}/role` | Change role |
| `DELETE /api/organizations/{id}/members/{userId}` | Remove member |
| `POST /api/organizations/{id}/invitations` | Invite by email (201, token/link once) |
| `GET /api/organizations/{id}/invitations` | List invitations (OWNER/ADMIN) |
| `DELETE /api/organizations/{id}/invitations/{invitationId}` | Cancel pending invitation |
| `GET /api/organization-invitations/mine` | Pending invitations for my email |
| `GET /api/organization-invitations/preview?token=` | Preview (no membership created) |
| `POST /api/organization-invitations/accept` | Accept by token (email must match) |
| `POST /api/organization-invitations/reject` | Reject by token |

Resource APIs accept the optional `X-Organization-Id` header to scope lists
and creation to the active organization; without it, the caller's default
organization (owned first, else first membership) is used when one exists.

## Database schema

Flyway `V12__phase10_organizations.sql`; identical manual Supabase script in
`docs/sql/phase10_team_collaboration.sql` (including verification queries and
rollback). Tables: `organizations`, `organization_members` (unique
org+user), `organization_invitations` (unique `token_hash`, partial unique
index on one PENDING invitation per org+email). `organization_id` columns +
partial indexes on workflows/integrations/credentials/connected_accounts/
executions. Backfill creates a personal organization per existing user and
stamps their resources.

## RLS policies

RLS is enabled on the three new tables. Policies are created only when the
Supabase `auth` schema exists (guarded `DO` block): authenticated users may
read organizations/memberships they belong to, and invitations only for
OWNER/ADMIN memberships. The backend connects as the table-owning service
role, which bypasses RLS (no `FORCE`), so application enforcement in
`OrganizationService` is authoritative; the policies govern direct
PostgREST access. Existing tables keep the V0_1 posture (anon/authenticated
revoked at schema level).

## Security decisions

- Backend-only enforcement; frontend checks are visibility only.
- Non-member → 404 (existence hiding) everywhere; insufficient role → 403.
- Invitation tokens: SecureRandom 256-bit, SHA-256 hash at rest, expiry,
  single-use, email binding, never logged, never in list responses.
- No new dependencies, no Redis/Kafka, no paid email provider.
- Preserved Phase 9 restrictions: AI approval still creates an inactive
  draft via `WorkflowService.create`; AI endpoints additionally require the
  `USE_AI` organization permission, and AI execution debugging requires
  `DEBUG_EXECUTIONS` (VIEWERs can read executions/logs but cannot debug).
- Credential/OAuth secrets remain encrypted and owner-bound at runtime;
  organization membership grants management rights, never secret visibility
  (all API responses stay secret-free as before).

## Environment variables

| Variable | Default | Purpose |
|---|---|---|
| `TRIGRID_INVITATION_TTL_DAYS` | `7` | Invitation validity in days (1–90) |

Invitation links are built from `TRIGRID_PUBLIC_BASE_URL`/frontend origin
configuration already used by the app; no new secret is introduced.

## Manual Supabase setup

1. Stop the backend, then run `docs/sql/phase10_team_collaboration.sql`
   **once** in the Supabase SQL Editor.
2. Run the verification queries at the bottom of that file.
3. Start the Phase 10 backend (Flyway will see the schema already applied;
   `V12` is idempotent — `IF NOT EXISTS`/`ADD COLUMN IF NOT EXISTS`).
   For local Docker development, Flyway applies `V12` automatically.
4. Rollback: prefer rolling back the backend only (schema is additive).
   A destructive SQL rollback is documented at the bottom of the manual
   script.

## Testing instructions

```bash
cd backend
mvn test          # unit tests incl. Phase10OrganizationTest,
                  # Phase10ResourceIsolationTest, ArchUnit
mvn verify        # + Testcontainers ITs (requires Docker) incl.
                  # OpenApiContractIT (regenerate with
                  # -Dopenapi.update=true after API changes)
cd ../frontend
npm run typecheck && npm test && npm run build
npm run check:api # generated types match frontend/openapi.json
```

Covered: org create/update/list/delete rules, invitation valid/expired/
duplicate/invalid-token/wrong-email/reused-token, RBAC matrix, escalation
attempts, cross-organization workflow hiding (404) and viewer mutation
denial (403), plus the full Phase 1–9 regression suites.

## Known limitations

- Reliability aggregates (`/executions/reliability`, `/executions/failed`)
  remain creator-scoped as in Phases 1–9; per-execution reads are
  organization-aware.
- Workflow/integration name uniqueness remains owner-scoped (existing
  indexes), not per-organization.
- Platform-level `USER`/`ADMIN` account roles are unchanged and unrelated
  to organization roles.
- OAuth reconnect by a non-creator admin re-authorizes for that admin's
  account (existing Phase 8 account binding is owner-based); use the
  original connecting user to refresh a shared account.
- Ownership transfer is not supported (owner deletion is the exit path).
