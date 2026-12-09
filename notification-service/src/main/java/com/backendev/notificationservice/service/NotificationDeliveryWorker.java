package com.backendev.notificationservice.service;

import com.backendev.notificationservice.dto.NotificationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationDeliveryWorker {
    private final JdbcTemplate jdbc;
    private final EmailService emailService;
    private final JsonMapper json;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean deliverNext() {
        var due = jdbc.query("""
                SELECT event_id, payload, attempts FROM notification_inbox
                WHERE delivered_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY next_attempt_at, event_id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Pending(rs.getString(1), rs.getString(2), rs.getInt(3)));
        if (due.isEmpty()) return false;
        var item = due.getFirst();
        try {
            emailService.sendEmail(json.readValue(item.payload(), NotificationEvent.class));
        } catch (MailException failure) {
            int attempts = Math.min(30, item.attempts() + 1);
            long delay = Math.min(300L, 1L << Math.min(attempts - 1, 9));
            requireOne(jdbc.update("""
                    UPDATE notification_inbox SET attempts = ?,
                        next_attempt_at = clock_timestamp() + (? * INTERVAL '1 second')
                    WHERE event_id = ? AND delivered_at IS NULL
                    """, attempts, delay, item.id()));
            log.warn("Notification delivery failed ({}); retry in {} seconds",
                    failure.getClass().getSimpleName(), delay);
            return true;
        }
        // SMTP acceptance is not end-to-end delivery. A crash before commit can resend.
        requireOne(jdbc.update("""
                UPDATE notification_inbox SET delivered_at = clock_timestamp()
                WHERE event_id = ? AND delivered_at IS NULL
                """, item.id()));
        return true;
    }

    private static void requireOne(int count) {
        if (count != 1) throw new IllegalStateException("Notification delivery state update failed");
    }
    private record Pending(String id, String payload, int attempts) {}
}
