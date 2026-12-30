-- small settings changed while the app runs
CREATE TABLE settings (
    name  VARCHAR(30) PRIMARY KEY,
    value VARCHAR(30) NOT NULL
);

-- a repeated request with the same key returns the first transfer instead of paying again
CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(100) PRIMARY KEY,
    transaction_id  BIGINT NOT NULL
);
