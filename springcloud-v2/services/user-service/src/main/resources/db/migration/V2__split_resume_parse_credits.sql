-- 会员体系升级：简历解析次数独立于复盘次数，不再共用 report_credits。
alter table account.user_profile
    add column resume_parse_credits integer not null default 0;

alter table account.usage_log
    add column resume_credits integer not null default 0,
    add column balance_resume_credits integer not null default 0;

-- 存量用户一次性补齐简历解析次数：有效付费方案按方案权益补齐，其余按免费版 3 次补齐。
-- 不扣减存量用户的复盘次数，避免已购权益受损。
update account.user_profile
set resume_parse_credits = case
        when plan <> 'free' and (plan_expires_at is null or plan_expires_at > now()) then
            case plan
                when 'max' then 100
                when 'team' then 100
                when 'pro' then 30
                when 'pro_monthly' then 30
                when 'pro_yearly' then 30
                else 3
            end
        else 3
    end,
    updated_at = now();

-- 为存量用户补记一条权益获取流水，便于在会员中心查看初始简历解析次数的来源。
insert into account.usage_log
    (id, user_id, kind, minutes, credits, balance_minutes, balance_credits,
     resume_credits, balance_resume_credits, ref_id, note, created_at)
select md5(p.id || clock_timestamp()::text || random()::text), p.id, 'MIGRATION_GRANT', 0, 0,
       p.quota_minutes, p.report_credits, p.resume_parse_credits, p.resume_parse_credits,
       'migration:resume-parse-v2', '会员体系升级：赠送简历解析次数', now()
from account.user_profile p;
