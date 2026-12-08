-- Cross-service account references are intentionally not foreign keys.
CREATE TABLE account_balances (
    account_number BIGINT PRIMARY KEY,
    balance NUMERIC(38,2),
    last_updated TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE TABLE transactions (
    transaction_id VARCHAR(255) PRIMARY KEY,
    amount NUMERIC(38,2),
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    description VARCHAR(255),
    from_account_number BIGINT,
    status VARCHAR(255) CHECK (status IN ('PENDING','COMPLETED','SUCCESS','FAILED')),
    to_account_number BIGINT,
    type VARCHAR(255) CHECK (type IN ('DEPOSIT','WITHDRAWAL','TRANSFER')),
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_transactions_from_created ON transactions (from_account_number, created_at DESC);
CREATE INDEX idx_transactions_to_created ON transactions (to_account_number, created_at DESC);
