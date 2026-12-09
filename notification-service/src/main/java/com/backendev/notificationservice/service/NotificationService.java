package com.backendev.notificationservice.service;

import com.backendev.notificationservice.consumer.InvalidNotificationEventException;
import com.backendev.notificationservice.dto.NotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Atomically accept a Kafka event and persist its email delivery intent. */
@Service
@RequiredArgsConstructor
public class NotificationService {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    @Transactional(rollbackFor = Exception.class)
    public void processNotification(NotificationEvent event) {
        validate(event);
        String payload = json.writeValueAsString(event);
        if (payload.length() > 65536) throw new InvalidNotificationEventException("Event payload too large");
        int claimed = jdbc.update("""
                INSERT INTO processed_events (event_id, event_type, processed_at)
                VALUES (?, ?, CURRENT_TIMESTAMP) ON CONFLICT (event_id) DO NOTHING
                """, event.getEventId(), event.getEventType());
        if (claimed == 0) {
            var existing = jdbc.query("SELECT payload FROM notification_inbox WHERE event_id = ?",
                    (rs, row) -> rs.getString(1), event.getEventId());
            // V1 receipts have no recoverable payload. Preserve their historical deduplication.
            if (!existing.isEmpty() && !event.equals(json.readValue(existing.getFirst(), NotificationEvent.class))) {
                throw new InvalidNotificationEventException("Event identity reused with different content");
            }
            return;
        }
        if (claimed != 1 || jdbc.update("""
                INSERT INTO notification_inbox (event_id, payload) VALUES (?, ?)
                """, event.getEventId(), payload) != 1) {
            throw new IllegalStateException("Notification inbox insertion failed");
        }
    }

    private static void validate(NotificationEvent event) {
        if (event == null || missing(event.getEventId()) || event.getEventId().length() > 255
                || missing(event.getEventType()) || event.getEventType().length() > 255
                || missing(event.getEmail()) || missing(event.getSubject()) || missing(event.getMessage())) {
            throw new InvalidNotificationEventException("Missing or invalid notification fields");
        }
    }

    private static boolean missing(String value) { return value == null || value.isBlank(); }
}
