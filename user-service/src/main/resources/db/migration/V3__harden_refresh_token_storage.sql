-- Existing plaintext tokens are invalidated; clients must authenticate again.
ALTER TABLE refresh_tokens RENAME COLUMN token TO token_hash;
ALTER TABLE refresh_tokens ADD COLUMN session_id VARCHAR(36);
UPDATE refresh_tokens SET revoked = TRUE, token_hash = CONCAT('legacy-invalid-', id);
ALTER TABLE refresh_tokens ADD CONSTRAINT chk_refresh_active_session CHECK (revoked OR (session_id IS NOT NULL AND CHAR_LENGTH(token_hash) = 64));
CREATE INDEX idx_refresh_tokens_session_id ON refresh_tokens (session_id);
