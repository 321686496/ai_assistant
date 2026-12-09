-- 复盘报告：以 interview_id 为主键，重生成时覆盖同一条记录
create table report.reports (
    interview_id varchar(36) primary key,
    user_id varchar(36) not null,
    status varchar(16) not null default 'PENDING',
    total_score integer,
    report_json text not null default '',
    model varchar(64) not null default '',
    error varchar(500) not null default '',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index idx_reports_user on report.reports (user_id, created_at desc);
create index idx_reports_status on report.reports (status, created_at desc);
