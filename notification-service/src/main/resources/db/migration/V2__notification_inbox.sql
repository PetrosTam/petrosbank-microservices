CREATE TABLE notification_inbox (
    event_id VARCHAR(255) PRIMARY KEY REFERENCES processed_events(event_id),
    payload TEXT NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 30),
    next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMP(6) WITH TIME ZONE
);
CREATE INDEX idx_notification_inbox_due ON notification_inbox (delivered_at, next_attempt_at, event_id);
