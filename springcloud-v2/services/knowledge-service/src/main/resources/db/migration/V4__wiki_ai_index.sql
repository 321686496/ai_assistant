-- LLM Wiki 转向 AI 整理 + 索引文件模式：
-- 条目由 LLM 深度整理成规范 md，index 索引（标题/分类/关键词/摘要）供 LLM 检索定位
alter table knowledge.wiki_entries add column summary varchar(1000) not null default '';
alter table knowledge.wiki_entries add column keywords varchar(500) not null default '';
