-- Each registered user has their own data (see Space.java). Accounts and cases carry it in their
-- number; these tables need it written down.
ALTER TABLE audit_log ADD COLUMN space_start BIGINT NOT NULL DEFAULT 0, ADD INDEX (space_start, id);
UPDATE audit_log l JOIN dashboards d ON d.username = l.actor
SET l.space_start = d.id * 10000 WHERE d.username NOT IN ('staff', 'security');

UPDATE settings SET name = 'mode:0' WHERE name = 'mode';

ALTER TABLE idempotency_keys MODIFY idempotency_key VARCHAR(130);
UPDATE idempotency_keys SET idempotency_key = CONCAT('0:', idempotency_key);
