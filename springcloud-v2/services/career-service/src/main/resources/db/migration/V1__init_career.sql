-- 求职管道领域模型（schema: career，由 flyway.create-schemas 自动创建）

create table companies (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    name varchar(255) not null,
    industry varchar(64) not null default '',
    size varchar(32) not null default '',
    website varchar(512) not null default '',
    notes text not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_companies_user_created on companies (user_id, created_at desc);

create table positions (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    company_id varchar(36),
    title varchar(255) not null,
    jd_text text not null default '',
    analysis_json text,
    source_url varchar(512),
    status varchar(16) not null default 'OPEN',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_positions_user_created on positions (user_id, created_at desc);
create index idx_positions_company on positions (company_id);

create table resumes (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    version integer not null default 1,
    filename varchar(255) not null,
    file_type varchar(16) not null,
    file_path varchar(512) not null default '',
    raw_text text,
    profile_json text,
    status varchar(16) not null default 'PROCESSING',
    error varchar(500) not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_resumes_user_version on resumes (user_id, version desc);

create table applications (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    company_id varchar(36) not null,
    position_id varchar(36) not null,
    resume_id varchar(36),
    status varchar(16) not null default 'WISHLIST',
    expected_salary varchar(64),
    notes text not null default '',
    applied_at timestamp with time zone,
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_applications_user_updated on applications (user_id, updated_at desc);
create index idx_applications_company on applications (company_id);
create index idx_applications_position on applications (position_id);
create index idx_applications_resume on applications (resume_id);
create index idx_applications_status on applications (status);

create table interview_rounds (
    id varchar(36) primary key,
    application_id varchar(36) not null,
    round_type varchar(32) not null default 'TECH1',
    scheduled_at timestamp with time zone,
    location_or_link varchar(512) not null default '',
    status varchar(16) not null default 'PLANNED',
    briefing_json text,
    notes text not null default '',
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_rounds_application_sched on interview_rounds (application_id, scheduled_at);

create table offers (
    id varchar(36) primary key,
    application_id varchar(36) not null,
    base_salary varchar(64) not null default '',
    bonus varchar(64) not null default '',
    equity varchar(255) not null default '',
    benefits text not null default '',
    location varchar(128) not null default '',
    received_at timestamp with time zone not null,
    deadline_at timestamp with time zone,
    status varchar(16) not null default 'RECEIVED',
    analysis_json text,
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_offers_application on offers (application_id, received_at desc);

create table onboarding_plans (
    id varchar(36) primary key,
    application_id varchar(36) not null unique,
    checklist_json text not null default '[]',
    goals_json text not null default '{}',
    generated_at timestamp with time zone,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
