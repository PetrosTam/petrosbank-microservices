-- Version zero denotes an existing or newly created mirror not yet reconciled by the authoritative service.
ALTER TABLE account ADD COLUMN balance_projection_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE account ADD CONSTRAINT ck_account_projection_version CHECK (balance_projection_version >= 0);
