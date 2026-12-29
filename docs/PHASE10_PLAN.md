# Phase 10 implementation plan (pre-implementation analysis)

## Findings
- Auth: JWT (30m access), `AuthenticatedUser(id, role)`; global `role` USER/ADMIN is platform-level, unrelated to org roles.
- Ownership: `owner_id` (user UUID) on workflows, integrations, credentials, connected_accounts, records; executions scoped via `workflows.owner_id`. Cross-user access returns 404.
- Services: WorkflowService/ExecutionService/IntegrationService/ConnectorAccountService/AiWorkflowService all take `ownerId` and scope queries by it. TriggerServiceImpl manual run checks owner. Webhook/schedule triggers are token/active-workflow based (no actor) and stay unchanged.
- ArchUnit: slices `com.trigrid.(*)..` acyclic, controllers must not depend on repositories. So cross-module checks go through a port in `common.port` implemented by the new `organization` module (which depends only on `common` + `user`).
- DB: Flyway V1..V11 in `backend/src/main/resources/db/migration`, Hibernate `ddl-auto=validate`; Supabase manual SQL lives in `docs/sql/`. V0_1 revokes anon/authenticated schema access; backend uses its own DB role.
- Frontend: React Router, zustand auth store (tokens in memory only), axios `apiClient` with interceptors; generated types from committed `frontend/openapi.json`.

## Design
- Add nullable `organization_id` to workflows, integrations, credentials, connected_accounts, executions (derived/backfilled). `owner_id` preserved.
- Existing rows: migration creates a personal organization per user (OWNER membership) and backfills `organization_id`, so existing data stays accessible to its owner.
- Legacy rows with `organization_id IS NULL` remain owner-scoped (backward compatible).
- Active organization: `X-Organization-Id` request header (frontend stores only the non-secret org id in localStorage). A filter copies it to a ThreadLocal holder; services resolve via `OrganizationAccessPort`. No header -> user's default (first/personal) organization when one exists.
- RBAC enums + permission matrix in `common.security`; enforced in services (backend), non-members get 404 on org resources (existence hiding), members with insufficient role get 403.
- Invitations: SecureRandom token, SHA-256 hash stored, 7-day default TTL (configurable), single-use, email must match authenticated user.
- No new dependencies, no Redis/Kafka/email provider: invitation-link flow (link returned once to the inviting admin, shareable).
