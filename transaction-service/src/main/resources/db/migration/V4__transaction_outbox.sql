-- The money mutation and its notification intent commit together.
CREATE TABLE transaction_outbox (
    event_id VARCHAR(36) PRIMARY KEY,
    transaction_id VARCHAR(255) NOT NULL UNIQUE REFERENCES transactions(transaction_id),
    topic VARCHAR(255) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 30),
    published_at TIMESTAMP(6) WITH TIME ZONE
);
CREATE INDEX idx_transaction_outbox_due ON transaction_outbox (published_at, next_attempt_at, created_at, event_id);
