-- LLM Wiki 知识库：全局共享的 LLM/AI 知识条目，与用户私有文档构成双知识库
-- 向量统一存 Qdrant llm_wiki 集合，PG 只存条目与切片正文（供关键词回退）
create table knowledge.wiki_entries (
    id varchar(36) primary key,
    title varchar(200) not null,
    category varchar(64) not null default '',
    tags varchar(500) not null default '',
    content text not null,
    chunk_count integer not null default 0,
    status varchar(16) not null default 'PROCESSING',
    error varchar(500) not null default '',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index idx_wiki_entries_category on knowledge.wiki_entries (category, updated_at desc);
create index idx_wiki_entries_status on knowledge.wiki_entries (status);

create table knowledge.wiki_chunks (
    id bigserial primary key,
    entry_id varchar(36) not null,
    chunk_index integer not null,
    content text not null,
    heading_path varchar(500) not null default '',
    created_at timestamptz not null default now(),
    constraint uq_wiki_chunk_entry_index unique (entry_id, chunk_index)
);

create index idx_wiki_chunks_entry on knowledge.wiki_chunks (entry_id);
