-- Phase 8: OAuth 2.0 & application connectors (additive, idempotent).
-- Run manually in the Supabase SQL Editor BEFORE starting the Phase 8 backend
-- (Hibernate runs with ddl-auto=validate). Identical to Flyway
-- V11__phase8_oauth_connectors.sql used locally / in tests.

CREATE TABLE IF NOT EXISTS trigrid.connected_accounts (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id                UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    provider                VARCHAR(30) NOT NULL
                            CHECK (provider IN ('GOOGLE', 'SLACK', 'GITHUB')),
    external_account_id     VARCHAR(255) NOT NULL,
    external_team_id        VARCHAR(255),
    display_name            VARCHAR(255),
    email                   VARCHAR(255),
    access_token_encrypted  TEXT NOT NULL,
    refresh_token_encrypted TEXT,
    token_type              VARCHAR(30),
    granted_scopes          TEXT,
    access_expires_at       TIMESTAMPTZ,
    status                  VARCHAR(20) NOT NULL DEFAULT 'CONNECTED'
                            CHECK (status IN ('CONNECTED', 'EXPIRED', 'REVOKED')),
    last_refreshed_at       TIMESTAMPTZ,
    version                 BIGINT NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_connected_accounts_owner_provider_external
        UNIQUE (owner_id, provider, external_account_id)
);

CREATE INDEX IF NOT EXISTS idx_connected_accounts_owner_provider
    ON trigrid.connected_accounts (owner_id, provider);

CREATE TABLE IF NOT EXISTS trigrid.oauth_authorization_states (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id                UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    provider                VARCHAR(30) NOT NULL
                            CHECK (provider IN ('GOOGLE', 'SLACK', 'GITHUB')),
    state_hash              VARCHAR(64) NOT NULL UNIQUE,
    code_verifier_encrypted TEXT,
    redirect_uri            VARCHAR(500) NOT NULL,
    scopes                  TEXT,
    expires_at              TIMESTAMPTZ NOT NULL,
    consumed_at             TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_oauth_states_owner_expires
    ON trigrid.oauth_authorization_states (owner_id, expires_at);

ALTER TABLE trigrid.integration_requests
    ADD COLUMN IF NOT EXISTS connected_account_id UUID
        REFERENCES trigrid.connected_accounts (id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_integration_requests_account_created
    ON trigrid.integration_requests (connected_account_id, created_at DESC)
    WHERE connected_account_id IS NOT NULL;
