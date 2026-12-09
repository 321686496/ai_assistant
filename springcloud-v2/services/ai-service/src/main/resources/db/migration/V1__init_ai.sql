-- AI 服务：模型与供应商配置（运行期可被管理后台覆盖，未覆盖时回退到环境变量）
CREATE TABLE IF NOT EXISTS ai_settings (
    setting_key   VARCHAR(64) PRIMARY KEY,
    setting_value TEXT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO ai_settings (setting_key, setting_value)
VALUES ('provider', 'openai-compatible')
ON CONFLICT (setting_key) DO NOTHING;
