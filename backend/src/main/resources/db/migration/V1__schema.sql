CREATE TABLE accounts (
    id          BIGINT PRIMARY KEY,
    holder_name VARCHAR(100)  NOT NULL,
    balance     DECIMAL(15,2) NOT NULL,
    held_amount DECIMAL(15,2) NOT NULL DEFAULT 0,
    status      VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',
    created_at  DATETIME(3)   NOT NULL DEFAULT (UTC_TIMESTAMP(3))
);

CREATE TABLE transactions (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    from_account_id BIGINT        NOT NULL,
    to_account_id   BIGINT        NULL,
    amount          DECIMAL(15,2) NOT NULL,
    type            VARCHAR(12)   NOT NULL,
    status          VARCHAR(10)   NOT NULL,
    risk_score      DOUBLE        NULL,
    created_at      DATETIME(3)   NOT NULL,
    FOREIGN KEY (from_account_id) REFERENCES accounts (id),
    FOREIGN KEY (to_account_id) REFERENCES accounts (id),
    INDEX idx_tx_from (from_account_id, created_at),
    INDEX idx_tx_to (to_account_id, created_at)
);

CREATE TABLE fraud_cases (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY,
    trigger_transaction_id BIGINT        NOT NULL,
    suspect_account_id     BIGINT        NOT NULL,
    risk_score             DOUBLE        NOT NULL,
    reasons                JSON          NOT NULL,
    source_amount          DECIMAL(15,2) NOT NULL,
    held_amount            DECIMAL(15,2) NOT NULL,
    withdrawn_amount       DECIMAL(15,2) NOT NULL,
    status                 VARCHAR(10)   NOT NULL,
    report                 TEXT          NULL,
    created_at             DATETIME(3)   NOT NULL,
    FOREIGN KEY (trigger_transaction_id) REFERENCES transactions (id),
    FOREIGN KEY (suspect_account_id) REFERENCES accounts (id)
);

CREATE TABLE case_accounts (
    case_id        BIGINT        NOT NULL,
    account_id     BIGINT        NOT NULL,
    role           VARCHAR(10)   NOT NULL,
    tainted_amount DECIMAL(15,2) NOT NULL,
    held_amount    DECIMAL(15,2) NOT NULL,
    PRIMARY KEY (case_id, account_id),
    FOREIGN KEY (case_id) REFERENCES fraud_cases (id),
    FOREIGN KEY (account_id) REFERENCES accounts (id)
);
