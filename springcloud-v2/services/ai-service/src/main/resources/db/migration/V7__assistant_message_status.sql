-- 流式助手消息增量落库：标记生成中状态，刷新页面时可见正在进行中的回答
ALTER TABLE ai.assistant_messages
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'COMPLETE'
        CHECK (status IN ('STREAMING', 'COMPLETE'));
