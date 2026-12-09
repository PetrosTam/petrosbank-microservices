-- Fail on invalid existing data rather than silently changing financial records.
ALTER TABLE account_balances ALTER COLUMN balance SET NOT NULL;
ALTER TABLE account_balances ADD CONSTRAINT ck_account_balances_nonnegative CHECK (balance >= 0);
ALTER TABLE transactions ALTER COLUMN amount SET NOT NULL;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_positive_amount CHECK (amount > 0);
