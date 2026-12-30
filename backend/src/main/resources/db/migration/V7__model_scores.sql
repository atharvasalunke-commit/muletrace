-- what the ML model said about a transfer. It is shown, but the rule decides.
CREATE TABLE model_scores (
    transaction_id BIGINT PRIMARY KEY,
    score          DOUBLE      NOT NULL,
    model_version  VARCHAR(50) NOT NULL
);
