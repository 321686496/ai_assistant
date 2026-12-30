-- 公共公司字典：管理端预置，用户端可一键选用（自动复制为个人公司）
-- 使用普通索引而非唯一索引，避免历史重复公司名导致 Flyway 迁移失败；去重由 CompanyService 保证
alter table companies add column if not exists is_global boolean not null default false;
create index if not exists idx_companies_global_name on companies (is_global, name);
