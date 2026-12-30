-- 智能体工具后台配置：内置工具启停/描述覆盖 + 自定义 HTTP/Webhook 工具
CREATE TABLE IF NOT EXISTS ai.agent_tool_setting (
    name VARCHAR(64) PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    description_override TEXT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS ai.custom_agent_tool (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(64) NOT NULL UNIQUE,
    scope VARCHAR(16) NOT NULL DEFAULT 'ASSISTANT' CHECK (scope IN ('ASSISTANT', 'PREPARATION', 'BOTH')),
    description TEXT NOT NULL,
    parameters_schema JSONB NOT NULL DEFAULT '{"type":"object","properties":{}}'::jsonb,
    http_method VARCHAR(8) NOT NULL DEFAULT 'POST' CHECK (http_method IN ('GET', 'POST', 'PUT', 'PATCH', 'DELETE')),
    url VARCHAR(512) NOT NULL,
    headers_enc TEXT NOT NULL DEFAULT '',
    body_template TEXT,
    timeout_ms INT NOT NULL DEFAULT 5000,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    high_risk BOOLEAN NOT NULL DEFAULT FALSE,
    remark VARCHAR(255) NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_custom_agent_tool_enabled ON ai.custom_agent_tool (enabled);
