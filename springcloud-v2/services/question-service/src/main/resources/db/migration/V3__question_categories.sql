create table question_categories (
    id varchar(36) primary key,
    parent_id varchar(36) references question_categories(id),
    name varchar(64) not null
);
create unique index uq_question_category_root on question_categories (lower(name)) where parent_id is null;
create unique index uq_question_category_child on question_categories (parent_id, lower(name)) where parent_id is not null;

alter table questions add column category_id varchar(36) references question_categories(id);
create index idx_questions_category_id on questions (category_id);

insert into question_categories (id, name)
select md5(lower(trim(category))), min(trim(category))
from questions where trim(category) <> '' group by lower(trim(category));

update questions set category_id = md5(lower(trim(category))) where trim(category) <> '';
