-- 知识库文档与切片；embedding 以 JSON 文本保存，避免依赖 pgvector
create table knowledge.documents (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    filename varchar(255) not null,
    file_type varchar(16) not null default '',
    size_bytes bigint not null default 0,
    chunk_count integer not null default 0,
    status varchar(16) not null default 'PROCESSING',
    error varchar(500) not null default '',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index idx_documents_user on knowledge.documents (user_id, created_at desc);
create index idx_documents_status on knowledge.documents (status);

create table knowledge.chunks (
    id bigserial primary key,
    document_id varchar(36) not null,
    chunk_index integer not null,
    content text not null,
    heading_path varchar(500) not null default '',
    embedding text not null default '',
    dim integer not null default 0,
    embed_model varchar(64) not null default '',
    created_at timestamptz not null default now(),
    constraint uq_chunk_doc_index unique (document_id, chunk_index)
);

create index idx_chunks_document on knowledge.chunks (document_id);
