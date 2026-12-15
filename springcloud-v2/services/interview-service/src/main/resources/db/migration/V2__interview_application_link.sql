-- 面试可选关联求职申请与轮次：NULL 表示未关联（旧数据与旧调用方行为完全不变）
alter table interviews add column application_id varchar(36);
alter table interviews add column round_id varchar(36);
create index idx_interviews_application on interviews (application_id);
