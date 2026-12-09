-- 套餐：运营可在后台修改价格/额度，active 为下架开关
create table payment.plans (
    code varchar(32) primary key,
    name varchar(128) not null,
    description varchar(255) not null default '',
    price_cents integer not null,
    duration_days integer not null,
    quota_minutes integer not null,
    report_credits integer not null,
    features_json text not null default '[]',
    sort integer not null default 0,
    active boolean not null default true,
    created_at timestamptz not null default now()
);

-- 订单：金额按下单时套餐价格快照，回调只认这个金额
create table payment.orders (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    plan_code varchar(32) not null,
    amount_cents integer not null,
    status varchar(16) not null,
    channel varchar(32) not null,
    created_at timestamptz not null default now(),
    paid_at timestamptz,
    grant_ref varchar(64),
    constraint uq_orders_channel_grant_ref unique (channel, grant_ref)
);

create index idx_orders_user on payment.orders (user_id, created_at desc);
create index idx_orders_status on payment.orders (status, created_at desc);

-- 回调事件：event_id 主键即幂等锁，未处理成功的事务会整体回滚，渠道可安全重试
create table payment.callback_events (
    event_id varchar(128) primary key,
    order_id varchar(36) not null,
    channel varchar(32) not null,
    payload text not null default '',
    processed_at timestamptz
);

insert into payment.plans (code, name, description, price_cents, duration_days, quota_minutes, report_credits, features_json, sort, active)
values
    ('pro', '专业版', '适合密集面试季', 3900, 30, 600, 30,
     $json$["600 分钟面试时长","30 次复盘分析","知识库无限文档","实时参考回答"]$json$, 1, true),
    ('max', '旗舰版', '高频求职 / 团队共用', 9900, 30, 1800, 100,
     $json$["1800 分钟面试时长","100 次复盘分析","知识库无限文档","实时参考回答","优先支持"]$json$, 2, true);
