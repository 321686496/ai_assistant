ALTER TABLE ai.ai_config_group
    ADD COLUMN platforms JSONB NOT NULL DEFAULT '{}'::jsonb;
