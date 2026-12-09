CREATE TABLE user_account (
    id            VARCHAR(36)  NOT NULL PRIMARY KEY,
    email         VARCHAR(160) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    nickname      VARCHAR(60)  NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_user_account_email UNIQUE (email)
);

CREATE INDEX idx_user_account_created_at ON user_account (created_at);
