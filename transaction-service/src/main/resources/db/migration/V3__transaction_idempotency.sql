-- A reservation and its completed response are committed with the money mutation.
CREATE TABLE transaction_idempotency (
    user_id BIGINT NOT NULL CHECK (user_id > 0),
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    transaction_id VARCHAR(255) UNIQUE REFERENCES transactions(transaction_id),
    response_json TEXT,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT ck_transaction_idempotency_response CHECK (
        (transaction_id IS NULL AND response_json IS NULL) OR
        (transaction_id IS NOT NULL AND response_json IS NOT NULL)
    )
);
