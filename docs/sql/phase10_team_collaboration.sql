-- Phase 10 manual Supabase migration (run in SQL Editor BEFORE starting Phase 10 backend)
-- Identical schema to backend Flyway V12__phase10_organizations.sql.
-- Backend connects as the owning service role and bypasses RLS; the policies below
-- only govern anon/authenticated PostgREST access.
-- Phase 10: organizations, membership, invitations, organization-scoped resources.
-- Additive and backward compatible: organization_id is nullable; existing rows are
-- backfilled into a per-user "Personal workspace" organization owned by their owner.
-- Rollback: see docs/sql/phase10_team_collaboration.sql (rollback section).

CREATE TABLE IF NOT EXISTS trigrid.organizations (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id    UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    name        VARCHAR(120) NOT NULL,
    description TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_organizations_owner ON trigrid.organizations (owner_id);

CREATE TABLE IF NOT EXISTS trigrid.organization_members (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES trigrid.organizations (id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    role            VARCHAR(20) NOT NULL
                    CHECK (role IN ('OWNER', 'ADMIN', 'EDITOR', 'VIEWER')),
    invited_by      UUID REFERENCES trigrid.users (id) ON DELETE SET NULL,
    joined_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_organization_members_org_user UNIQUE (organization_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_organization_members_user ON trigrid.organization_members (user_id);
CREATE INDEX IF NOT EXISTS idx_organization_members_org_role ON trigrid.organization_members (organization_id, role);

CREATE TABLE IF NOT EXISTS trigrid.organization_invitations (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES trigrid.organizations (id) ON DELETE CASCADE,
    email           VARCHAR(255) NOT NULL,
    role            VARCHAR(20) NOT NULL
                    CHECK (role IN ('OWNER', 'ADMIN', 'EDITOR', 'VIEWER')),
    token_hash      VARCHAR(64) NOT NULL UNIQUE,
    status          VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED', 'EXPIRED')),
    expires_at      TIMESTAMPTZ NOT NULL,
    invited_by      UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    responded_at    TIMESTAMPTZ,
    accepted_user_id UUID REFERENCES trigrid.users (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_organization_invitations_org ON trigrid.organization_invitations (organization_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_organization_invitations_email_status ON trigrid.organization_invitations (lower(email), status);
CREATE UNIQUE INDEX IF NOT EXISTS uq_organization_invitations_pending
    ON trigrid.organization_invitations (organization_id, lower(email))
    WHERE status = 'PENDING';

-- Resource scoping (nullable = legacy personal resource of owner_id).
ALTER TABLE trigrid.workflows
    ADD COLUMN IF NOT EXISTS organization_id UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL;
ALTER TABLE trigrid.integrations
    ADD COLUMN IF NOT EXISTS organization_id UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL;
ALTER TABLE trigrid.credentials
    ADD COLUMN IF NOT EXISTS organization_id UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL;
ALTER TABLE trigrid.connected_accounts
    ADD COLUMN IF NOT EXISTS organization_id UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL;
ALTER TABLE trigrid.executions
    ADD COLUMN IF NOT EXISTS organization_id UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_workflows_org ON trigrid.workflows (organization_id) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_integrations_org ON trigrid.integrations (organization_id) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_credentials_org ON trigrid.credentials (organization_id) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_connected_accounts_org ON trigrid.connected_accounts (organization_id) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_executions_org ON trigrid.executions (organization_id) WHERE organization_id IS NOT NULL;

-- Backfill: personal organization per existing user + OWNER membership, then stamp resources.
INSERT INTO trigrid.organizations (owner_id, name)
SELECT u.id, 'Personal workspace'
FROM trigrid.users u
WHERE NOT EXISTS (
    SELECT 1 FROM trigrid.organization_members m
    JOIN trigrid.organizations o ON o.id = m.organization_id
    WHERE m.user_id = u.id AND m.role = 'OWNER' AND o.owner_id = u.id
);

INSERT INTO trigrid.organization_members (organization_id, user_id, role, joined_at)
SELECT o.id, o.owner_id, 'OWNER', now()
FROM trigrid.organizations o
WHERE NOT EXISTS (
    SELECT 1 FROM trigrid.organization_members m
    WHERE m.organization_id = o.id AND m.user_id = o.owner_id
);

-- Map each resource owner to their (earliest) personal organization.
CREATE TEMP TABLE IF NOT EXISTS tmp_phase10_personal_org ON COMMIT DROP AS
SELECT o.owner_id AS user_id, min(o.created_at) AS first_created, o.id AS organization_id
FROM trigrid.organizations o
GROUP BY o.owner_id, o.id;

UPDATE trigrid.workflows w SET organization_id = p.organization_id
FROM tmp_phase10_personal_org p
WHERE w.owner_id = p.user_id AND w.organization_id IS NULL
  AND p.first_created = (SELECT min(p2.first_created) FROM tmp_phase10_personal_org p2 WHERE p2.user_id = p.user_id);

UPDATE trigrid.integrations i SET organization_id = p.organization_id
FROM tmp_phase10_personal_org p
WHERE i.owner_id = p.user_id AND i.organization_id IS NULL
  AND p.first_created = (SELECT min(p2.first_created) FROM tmp_phase10_personal_org p2 WHERE p2.user_id = p.user_id);

UPDATE trigrid.credentials c SET organization_id = p.organization_id
FROM tmp_phase10_personal_org p
WHERE c.owner_id = p.user_id AND c.organization_id IS NULL
  AND p.first_created = (SELECT min(p2.first_created) FROM tmp_phase10_personal_org p2 WHERE p2.user_id = p.user_id);

UPDATE trigrid.connected_accounts a SET organization_id = p.organization_id
FROM tmp_phase10_personal_org p
WHERE a.owner_id = p.user_id AND a.organization_id IS NULL
  AND p.first_created = (SELECT min(p2.first_created) FROM tmp_phase10_personal_org p2 WHERE p2.user_id = p.user_id);

UPDATE trigrid.executions e SET organization_id = w.organization_id
FROM trigrid.workflows w
WHERE e.workflow_id = w.id AND e.organization_id IS NULL AND w.organization_id IS NOT NULL;

-- Row Level Security (Supabase): backend connects as the table-owning service role,
-- which bypasses RLS unless FORCE is set; policies below govern anon/authenticated
-- PostgREST access. auth schema may not exist outside Supabase, so guard creation.
ALTER TABLE trigrid.organizations ENABLE ROW LEVEL SECURITY;
ALTER TABLE trigrid.organization_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE trigrid.organization_invitations ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'auth') THEN
        EXECUTE $p$
            CREATE POLICY organizations_member_read ON trigrid.organizations
            FOR SELECT TO authenticated
            USING (EXISTS (SELECT 1 FROM trigrid.organization_members m
                           WHERE m.organization_id = organizations.id
                             AND m.user_id = auth.uid()::uuid))
        $p$;
        EXECUTE $p$
            CREATE POLICY organization_members_read ON trigrid.organization_members
            FOR SELECT TO authenticated
            USING (EXISTS (SELECT 1 FROM trigrid.organization_members m2
                           WHERE m2.organization_id = organization_members.organization_id
                             AND m2.user_id = auth.uid()::uuid))
        $p$;
        EXECUTE $p$
            CREATE POLICY organization_invitations_read ON trigrid.organization_invitations
            FOR SELECT TO authenticated
            USING (EXISTS (SELECT 1 FROM trigrid.organization_members m3
                           WHERE m3.organization_id = organization_invitations.organization_id
                             AND m3.user_id = auth.uid()::uuid
                             AND m3.role IN ('OWNER', 'ADMIN')))
        $p$;
    END IF;
END $$;


-- ============================================================
-- Verification queries (run after the migration)
-- ============================================================
-- SELECT count(*) FROM trigrid.organizations;
-- SELECT count(*) FROM trigrid.organization_members WHERE role = ''OWNER'';
-- SELECT count(*) FROM trigrid.workflows WHERE organization_id IS NULL;  -- expect 0 for pre-existing rows
-- SELECT o.id, o.name, o.owner_id, count(m.id) AS members
-- FROM trigrid.organizations o LEFT JOIN trigrid.organization_members m ON m.organization_id = o.id
-- GROUP BY o.id ORDER BY o.created_at;
-- SELECT tablename, rowsecurity FROM pg_tables WHERE schemaname = ''trigrid'' AND tablename LIKE ''organization%'';

-- ============================================================
-- Rollback considerations
-- ============================================================
-- Preferred rollback: stop the Phase 10 backend; the schema is additive and the
-- previous backend ignores organization_id columns and the new tables.
-- Full removal (DESTRUCTIVE, only if the previous code must run against a clean schema):
--   ALTER TABLE trigrid.workflows DROP COLUMN organization_id;
--   ALTER TABLE trigrid.integrations DROP COLUMN organization_id;
--   ALTER TABLE trigrid.credentials DROP COLUMN organization_id;
--   ALTER TABLE trigrid.connected_accounts DROP COLUMN organization_id;
--   ALTER TABLE trigrid.executions DROP COLUMN organization_id;
--   DROP TABLE trigrid.organization_invitations;
--   DROP TABLE trigrid.organization_members;
--   DROP TABLE trigrid.organizations;
