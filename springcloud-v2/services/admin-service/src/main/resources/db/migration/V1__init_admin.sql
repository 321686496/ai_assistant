create table system_config (
    config_key varchar(64) primary key,
    config_value text,
    updated_at timestamptz not null default now()
);

insert into system_config (config_key, config_value) values
('environment', 'development'),
('storage', 'postgres'),
('kb_retrieval_mode', 'auto');
