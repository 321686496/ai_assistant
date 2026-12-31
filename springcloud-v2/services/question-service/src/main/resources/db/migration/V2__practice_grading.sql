alter table practice_sessions add column grading_mode varchar(16) not null default 'IMMEDIATE';
alter table practice_records add column grading_status varchar(16);
alter table practice_records add column grading_lease_until timestamp with time zone;
alter table practice_records add column question_order integer;
alter table practice_records add column question_snapshot_json text;

create index idx_practice_records_grading on practice_records (grading_status, grading_lease_until, answered_at);
