-- accounts a security officer has verified, such as an employer: never flagged as a suspect
CREATE TABLE allowlist (
    account_id BIGINT PRIMARY KEY,
    reason     VARCHAR(200) NOT NULL,
    added_by   VARCHAR(50)  NOT NULL,
    added_at   DATETIME(3)  NOT NULL,
    FOREIGN KEY (account_id) REFERENCES accounts (id)
);

-- who did what; the app only ever adds rows
CREATE TABLE audit_log (
    id     BIGINT AUTO_INCREMENT PRIMARY KEY,
    at     DATETIME(3)  NOT NULL,
    actor  VARCHAR(50)  NOT NULL,
    action VARCHAR(30)  NOT NULL,
    detail VARCHAR(300) NOT NULL
);
