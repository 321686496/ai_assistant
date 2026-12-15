-- 题库与刷题领域模型（schema: questions，由 flyway.create-schemas 自动创建）

create table questions (
    id varchar(36) primary key,
    title varchar(255) not null,
    content text not null default '',
    type varchar(32) not null default 'CONCEPT',
    category varchar(64) not null default '',
    difficulty varchar(16) not null default 'MEDIUM',
    tags text not null default '[]',
    reference_answer text not null default '',
    source varchar(16) not null default 'MANUAL',
    status varchar(16) not null default 'DRAFT',
    published_at timestamp with time zone,
    created_by varchar(36) not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    version bigint not null default 0
);
create index idx_questions_status_created on questions (status, created_at desc);
create index idx_questions_category on questions (category);
create index idx_questions_type on questions (type);

create table practice_sessions (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    source varchar(16) not null default 'BANK_RECOMMEND',
    context_json text,
    question_ids text not null default '[]',
    status varchar(16) not null default 'ONGOING',
    created_at timestamp with time zone not null,
    finished_at timestamp with time zone,
    version bigint not null default 0
);
create index idx_practice_sessions_user_created on practice_sessions (user_id, created_at desc);

create table practice_records (
    id varchar(36) primary key,
    session_id varchar(36) not null,
    question_id varchar(36),
    generated_question_json text,
    user_answer text not null default '',
    self_rating varchar(16),
    ai_feedback_json text,
    answered_at timestamp with time zone,
    version bigint not null default 0
);
create index idx_practice_records_session on practice_records (session_id, answered_at);
create index idx_practice_records_question on practice_records (question_id);
