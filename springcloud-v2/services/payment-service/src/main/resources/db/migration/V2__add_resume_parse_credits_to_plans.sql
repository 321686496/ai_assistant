-- 会员体系升级：套餐增加独立的简历解析次数权益，订单增加套餐权益快照。
alter table payment.plans
    add column resume_parse_credits integer not null default 0;

-- 追加权益说明而不是整体覆盖，保留运营在后台自定义过的卖点文案。
update payment.plans
set resume_parse_credits = case code when 'max' then 100 when 'pro' then 30 else resume_parse_credits end,
    features_json = case
        when features_json like '%简历解析%' then features_json
        else (features_json::jsonb || to_jsonb(concat(case code when 'pro' then 30 else 100 end, ' 次简历解析')))::text
    end
where code in ('pro', 'max');

alter table payment.orders
    add column plan_name varchar(128) not null default '',
    add column duration_days integer,
    add column quota_minutes integer,
    add column report_credits integer,
    add column resume_parse_credits integer;
