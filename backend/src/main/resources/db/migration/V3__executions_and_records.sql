CREATE TABLE trigrid.executions (
    id                    UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id           UUID         NOT NULL REFERENCES trigrid.workflows (id),
    workflow_version_id   UUID         NOT NULL REFERENCES trigrid.workflow_versions (id),
    trigger_type          VARCHAR(30)  NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    idempotency_key       VARCHAR(255),
    trigger_payload       JSONB,
    retry_of_execution_id UUID         REFERENCES trigrid.executions (id) ON DELETE SET NULL,
    failed_node_id        VARCHAR(64),
    error_code            VARCHAR(60),
    error_message         TEXT,
    locked_by             VARCHAR(100),
    lease_expires_at      TIMESTAMPTZ,
    started_at            TIMESTAMPTZ,
    finished_at           TIMESTAMPTZ,
    duration_ms           BIGINT,
    row_version           BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_executions_status CHECK (
        status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'RETRYING', 'CANCELLED')
    )
);

CREATE UNIQUE INDEX uq_executions_workflow_idem
    ON trigrid.executions (workflow_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE trigrid.execution_steps (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    execution_id UUID         NOT NULL REFERENCES trigrid.executions (id) ON DELETE CASCADE,
    node_id      VARCHAR(64)  NOT NULL,
    node_type    VARCHAR(40)  NOT NULL,
    node_name    VARCHAR(150),
    sequence_no  INTEGER      NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    attempt      INTEGER      NOT NULL DEFAULT 0,
    max_attempts INTEGER      NOT NULL DEFAULT 1,
    input        JSONB,
    output       JSONB,
    error_code   VARCHAR(60),
    error_message TEXT,
    resume_at    TIMESTAMPTZ,
    started_at   TIMESTAMPTZ,
    finished_at  TIMESTAMPTZ,
    duration_ms  BIGINT,
    CONSTRAINT ck_execution_steps_status CHECK (
        status IN ('PENDING', 'RUNNING', 'WAITING', 'RETRYING', 'SUCCESS', 'FAILED', 'SKIPPED')
    ),
    CONSTRAINT uq_execution_steps_exec_node UNIQUE (execution_id, node_id)
);

CREATE TABLE trigrid.execution_logs (
    id           BIGSERIAL   PRIMARY KEY,
    execution_id UUID        NOT NULL REFERENCES trigrid.executions (id) ON DELETE CASCADE,
    step_id      UUID        REFERENCES trigrid.execution_steps (id) ON DELETE CASCADE,
    level        VARCHAR(10) NOT NULL,
    message      TEXT        NOT NULL,
    metadata     JSONB,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_execution_logs_level CHECK (level IN ('DEBUG', 'INFO', 'WARN', 'ERROR'))
);

CREATE TABLE trigrid.records (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id   UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    collection VARCHAR(80)  NOT NULL,
    record_key VARCHAR(255) NOT NULL,
    data       JSONB        NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_records_collection CHECK (collection ~ '^[a-z0-9_-]{1,80}$'),
    CONSTRAINT uq_records_owner_collection_key UNIQUE (owner_id, collection, record_key)
);

