CREATE TABLE processed_events (
    event_id VARCHAR(255) PRIMARY KEY,
    event_type VARCHAR(255),
    processed_at TIMESTAMP(6) WITH TIME ZONE
);
