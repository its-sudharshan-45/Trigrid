CREATE TABLE trigrid.notifications (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    execution_id UUID         REFERENCES trigrid.executions (id) ON DELETE SET NULL,
    node_id      VARCHAR(64),
    title        VARCHAR(150) NOT NULL,
    message      TEXT         NOT NULL,
    read         BOOLEAN      NOT NULL DEFAULT false,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

