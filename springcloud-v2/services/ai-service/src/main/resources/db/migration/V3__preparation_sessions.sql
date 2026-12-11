CREATE TABLE ai.preparation_sessions (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(128) NOT NULL,
    title VARCHAR(160) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_preparation_sessions_user_updated
    ON ai.preparation_sessions (user_id, updated_at DESC);

CREATE TABLE ai.preparation_messages (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES ai.preparation_sessions(id) ON DELETE CASCADE,
    request_id VARCHAR(36),
    role VARCHAR(16) NOT NULL CHECK (role IN ('user', 'assistant')),
    content TEXT NOT NULL,
    artifacts TEXT NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_preparation_request_user_only CHECK (role = 'user' OR request_id IS NULL)
);
CREATE UNIQUE INDEX uk_preparation_messages_request
    ON ai.preparation_messages (session_id, request_id) WHERE request_id IS NOT NULL;
CREATE INDEX ix_preparation_messages_session_created
    ON ai.preparation_messages (session_id, created_at, id);
