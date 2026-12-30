-- Widen status to support SHADOW_ALERT and PENDING_APPROVAL rollout states
ALTER TABLE fraud_cases MODIFY COLUMN status VARCHAR(24) NOT NULL;

CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    transaction_id  BIGINT      NOT NULL,
    created_at      DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    FOREIGN KEY (transaction_id) REFERENCES transactions (id)
);

CREATE TABLE allowlisted_accounts (
    account_id BIGINT       PRIMARY KEY,
    reason     VARCHAR(255) NOT NULL,
    added_by   VARCHAR(64)  NOT NULL,
    created_at DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    FOREIGN KEY (account_id) REFERENCES accounts (id)
);

CREATE TABLE release_requests (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    case_id      BIGINT       NOT NULL,
    account_id   BIGINT       NOT NULL,
    requested_by VARCHAR(64)  NOT NULL,
    approved_by  VARCHAR(64)  NULL,
    status       VARCHAR(16)  NOT NULL,
    reason       VARCHAR(255) NULL,
    created_at   DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    decided_at   DATETIME(3)  NULL,
    FOREIGN KEY (case_id) REFERENCES fraud_cases (id),
    FOREIGN KEY (account_id) REFERENCES accounts (id),
    INDEX idx_release_req_status (status, id)
);

CREATE TABLE audit_logs (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_type VARCHAR(40)  NOT NULL,
    actor      VARCHAR(64)  NOT NULL,
    case_id    BIGINT       NULL,
    account_id BIGINT       NULL,
    details    VARCHAR(500) NOT NULL,
    created_at DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    INDEX idx_audit_created (id)
);

-- Enforce true append-only immutability at the database engine level
DELIMITER //

CREATE TRIGGER trg_audit_logs_no_update
BEFORE UPDATE ON audit_logs
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_logs is immutable: updates are forbidden';
END//

CREATE TRIGGER trg_audit_logs_no_delete
BEFORE DELETE ON audit_logs
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_logs is immutable: deletes are forbidden';
END//

DELIMITER ;

CREATE TABLE system_settings (
    setting_key   VARCHAR(64) PRIMARY KEY,
    setting_value VARCHAR(64) NOT NULL,
    updated_by    VARCHAR(64) NOT NULL,
    updated_at    DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3))
);

INSERT INTO system_settings (setting_key, setting_value, updated_by, updated_at)
VALUES ('rollout_mode', 'AUTO_HOLD', 'system', UTC_TIMESTAMP(3));
