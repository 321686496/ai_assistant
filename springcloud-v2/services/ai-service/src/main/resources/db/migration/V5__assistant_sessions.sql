-- 全局 AI 智能体：持久化会话/消息/高危确认动作（区别于 prepare 包的 JdbcTemplate 内存态模式）
CREATE TABLE ai.assistant_sessions (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL,
    title VARCHAR(160) NOT NULL,
    tool_protocol VARCHAR(16) NOT NULL DEFAULT 'NATIVE' CHECK (tool_protocol IN ('NATIVE', 'PROMPT')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_assistant_sessions_user_updated
    ON ai.assistant_sessions (user_id, updated_at DESC);

CREATE TABLE ai.assistant_messages (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES ai.assistant_sessions(id) ON DELETE CASCADE,
    request_id VARCHAR(36),
    reply_to_id VARCHAR(36),
    role VARCHAR(16) NOT NULL CHECK (role IN ('user', 'assistant')),
    content TEXT NOT NULL,
    tool_calls_json TEXT NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_assistant_request_user_only CHECK (role = 'user' OR request_id IS NULL)
);
CREATE UNIQUE INDEX uk_assistant_messages_request
    ON ai.assistant_messages (session_id, request_id) WHERE request_id IS NOT NULL;
CREATE UNIQUE INDEX uk_assistant_messages_reply
    ON ai.assistant_messages (reply_to_id) WHERE reply_to_id IS NOT NULL;
CREATE INDEX ix_assistant_messages_session_created
    ON ai.assistant_messages (session_id, created_at, id);

CREATE TABLE ai.assistant_pending_actions (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES ai.assistant_sessions(id) ON DELETE CASCADE,
    user_id VARCHAR(36) NOT NULL,
    tool_name VARCHAR(64) NOT NULL,
    arguments_json TEXT NOT NULL,
    preview_json TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'EXECUTED', 'FAILED')),
    result_json TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    executed_at TIMESTAMPTZ
);
CREATE INDEX ix_assistant_pending_actions_session
    ON ai.assistant_pending_actions (session_id, created_at);
