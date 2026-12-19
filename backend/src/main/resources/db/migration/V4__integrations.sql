CREATE TABLE trigrid.credentials (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id         UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    name             VARCHAR(120) NOT NULL,
    type             VARCHAR(30)  NOT NULL,
    secret_encrypted TEXT         NOT NULL,
    key_version      SMALLINT     NOT NULL DEFAULT 1,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_credentials_type CHECK (
        type IN ('SMTP_PASSWORD', 'API_KEY', 'BEARER_TOKEN', 'BASIC_AUTH')
    )
);

CREATE UNIQUE INDEX uq_credentials_owner_name_lower
    ON trigrid.credentials (owner_id, lower(name));

CREATE TABLE trigrid.integrations (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id       UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    name           VARCHAR(120) NOT NULL,
    type           VARCHAR(30)  NOT NULL,
    config         JSONB        NOT NULL,
    credential_id  UUID         REFERENCES trigrid.credentials (id) ON DELETE RESTRICT,
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    last_tested_at TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_integrations_type CHECK (type IN ('SMTP', 'HTTP_API')),
    CONSTRAINT ck_integrations_status CHECK (status IN ('ACTIVE', 'ERROR', 'DISABLED'))
);

CREATE UNIQUE INDEX uq_integrations_owner_name_lower
    ON trigrid.integrations (owner_id, lower(name));

