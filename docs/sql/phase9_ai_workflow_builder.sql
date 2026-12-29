-- Phase 9: AI-powered workflow builder.
--
-- NO SCHEMA CHANGES ARE REQUIRED. Phase 9 drafts are stateless: AI generation
-- returns a draft definition to the client, and persistence happens only on
-- explicit user approval through the existing workflow create path
-- (trigrid.workflows / trigrid.workflow_versions, unchanged since Phase 2).
-- There is therefore nothing to execute in the Supabase SQL Editor for Phase 9;
-- this file exists so the Phase 9 database decision is explicit and auditable.
--
-- If a future phase requires an AI audit/draft-history table (e.g. per-user
-- generation counts or cost tracking without storing prompt content), add it
-- deliberately at that time, for example:
--
-- CREATE TABLE IF NOT EXISTS trigrid.ai_generation_events (
--     id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
--     owner_id    UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
--     kind        VARCHAR(30) NOT NULL
--                 CHECK (kind IN ('GENERATE', 'VALIDATE', 'SUGGEST_CONNECTIONS', 'DEBUG_EXPLAIN')),
--     model       VARCHAR(100),
--     created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
-- );
-- CREATE INDEX IF NOT EXISTS idx_ai_generation_events_owner_created
--     ON trigrid.ai_generation_events (owner_id, created_at DESC);
--
-- (Illustrative only — do NOT run the commented block unless that feature is
-- implemented, since Hibernate runs with ddl-auto=validate.)

-- Verification only: confirms the existing tables Phase 9 relies on are present.
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'trigrid'
  AND table_name IN ('workflows', 'workflow_versions', 'executions', 'integrations', 'connected_accounts')
ORDER BY table_name;
