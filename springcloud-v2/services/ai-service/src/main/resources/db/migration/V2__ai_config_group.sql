-- AI 配置组：多组配置，启用一组全局生效；partial unique index 保证仅一组 enabled
CREATE TABLE IF NOT EXISTS ai.ai_config_group (
  id VARCHAR(36) PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  base_url VARCHAR(255) NOT NULL DEFAULT '',
  api_key_enc TEXT NOT NULL DEFAULT '',
  chat_model VARCHAR(128) NOT NULL DEFAULT '',
  answer_model VARCHAR(128) NOT NULL DEFAULT '',
  judge_model VARCHAR(128) NOT NULL DEFAULT '',
  asr_model VARCHAR(128) NOT NULL DEFAULT '',
  embedding_model VARCHAR(128) NOT NULL DEFAULT '',
  embed_dim INT NOT NULL DEFAULT 1536,
  enabled BOOLEAN NOT NULL DEFAULT FALSE,
  remark VARCHAR(255) NOT NULL DEFAULT '',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_config_group_enabled
  ON ai.ai_config_group (enabled) WHERE enabled;
