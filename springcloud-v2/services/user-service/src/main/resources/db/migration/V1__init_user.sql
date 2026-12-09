create table account.user_profile (
    id varchar(36) primary key,
    email varchar(255) not null default '',
    nickname varchar(64) not null default '',
    plan varchar(32) not null default 'free',
    plan_expires_at timestamptz,
    quota_minutes integer not null default 30,
    report_credits integer not null default 3,
    is_active boolean not null default true,
    is_admin boolean not null default false,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 0
);

create index idx_user_profile_email on account.user_profile (lower(email));
create index idx_user_profile_created_at on account.user_profile (created_at desc);

create table account.quota_operation (
    operation_id varchar(96) primary key,
    user_id varchar(36) not null,
    kind varchar(16) not null,
    minutes integer not null,
    credits integer not null,
    balance_minutes integer not null,
    balance_credits integer not null,
    created_at timestamptz not null default now()
);

create index idx_quota_operation_user on account.quota_operation (user_id, created_at desc);

create table account.usage_log (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    kind varchar(24) not null,
    minutes integer not null,
    credits integer not null,
    balance_minutes integer not null,
    balance_credits integer not null,
    ref_id varchar(96),
    note varchar(255),
    created_at timestamptz not null default now()
);

create index idx_usage_log_user on account.usage_log (user_id, created_at desc);
create index idx_usage_log_kind on account.usage_log (kind, created_at desc);
