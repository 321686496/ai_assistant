-- 面试题目来源 metadata：JSON 字符串 {"sources":[{"type","count","detail"}]}；NULL=未记录（旧数据与旧调用方行为完全不变）
alter table interviews add column metadata text;
