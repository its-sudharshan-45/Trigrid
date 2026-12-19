CREATE TABLE trigrid.workflows (
    id                UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id          UUID         NOT NULL REFERENCES trigrid.users (id),
    name              VARCHAR(150) NOT NULL,
    description       TEXT,
    status            VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    latest_version    INTEGER      NOT NULL DEFAULT 1,
    active_version_id UUID,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ,
    CONSTRAINT ck_workflows_status CHECK (status IN ('DRAFT', 'ACTIVE', 'INACTIVE'))
);

CREATE UNIQUE INDEX uq_workflows_owner_name_active
    ON trigrid.workflows (owner_id, lower(name))
    WHERE deleted_at IS NULL;

CREATE TABLE trigrid.workflow_versions (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id    UUID         NOT NULL REFERENCES trigrid.workflows (id) ON DELETE CASCADE,
    version_number INTEGER      NOT NULL,
    definition     JSONB        NOT NULL,
    schema_version INTEGER      NOT NULL DEFAULT 1,
    change_note    VARCHAR(255),
    created_by     UUID         NOT NULL REFERENCES trigrid.users (id),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflow_versions_wf_num UNIQUE (workflow_id, version_number)
);

ALTER TABLE trigrid.workflows
    ADD CONSTRAINT fk_workflows_active_version
    FOREIGN KEY (active_version_id) REFERENCES trigrid.workflow_versions (id);

CREATE TABLE trigrid.workflow_triggers (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id        UUID         NOT NULL REFERENCES trigrid.workflows (id) ON DELETE CASCADE,
    node_id            VARCHAR(64)  NOT NULL,
    type               VARCHAR(30)  NOT NULL,
    config             JSONB        NOT NULL DEFAULT '{}',
    webhook_token_hash CHAR(64),
    webhook_secret_enc TEXT,
    cron_expression    VARCHAR(100),
    timezone           VARCHAR(50)  DEFAULT 'UTC',
    event_name         VARCHAR(80),
    next_fire_at       TIMESTAMPTZ,
    last_fired_at      TIMESTAMPTZ,
    enabled            BOOLEAN      NOT NULL DEFAULT false,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_workflow_triggers_type CHECK (type IN ('WEBHOOK', 'MANUAL', 'SCHEDULE', 'APP_EVENT')),
    CONSTRAINT ck_workflow_triggers_webhook_token CHECK (type <> 'WEBHOOK' OR webhook_token_hash IS NOT NULL),
    CONSTRAINT uq_workflow_triggers_webhook_hash UNIQUE (webhook_token_hash)
);

