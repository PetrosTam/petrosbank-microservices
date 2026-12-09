-- One retained latest snapshot per account; existing authoritative balances need reconciliation too.
CREATE TABLE balance_projection (
    account_number BIGINT PRIMARY KEY REFERENCES account_balances(account_number) ON DELETE CASCADE,
    balance NUMERIC(38,2) NOT NULL CHECK (balance >= 0),
    projection_version BIGINT NOT NULL CHECK (projection_version > 0),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 30),
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_balance_projection_due ON balance_projection (delivered_at, next_attempt_at, account_number);
INSERT INTO balance_projection (account_number, balance, projection_version)
SELECT account_number, balance, 1 FROM account_balances;
