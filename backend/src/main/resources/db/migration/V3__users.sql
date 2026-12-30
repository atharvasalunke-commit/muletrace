CREATE TABLE users (
    username      VARCHAR(50) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(10)  NOT NULL
);

-- who released a hold, and when (UTC)
ALTER TABLE case_accounts
    ADD COLUMN released_by VARCHAR(50) NULL,
    ADD COLUMN released_at DATETIME(3) NULL;
