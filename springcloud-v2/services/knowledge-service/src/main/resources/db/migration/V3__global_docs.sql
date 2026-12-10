-- 全局知识库：documents 增加 scope；全局文档 user_id 存空串，检索对全员可见
ALTER TABLE knowledge.documents ADD COLUMN IF NOT EXISTS scope VARCHAR(16) NOT NULL DEFAULT 'PERSONAL';
