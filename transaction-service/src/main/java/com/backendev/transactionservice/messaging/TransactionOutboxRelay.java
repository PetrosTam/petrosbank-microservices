package com.backendev.transactionservice.messaging;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One independently committed attempt; never locks monetary/account rows. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionOutboxRelay {
    private final JdbcTemplate jdbc;
    private final TransactionEventPublisher publisher;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean publishNext() {
        var due = jdbc.query("""
                SELECT event_id, topic, payload, attempts FROM transaction_outbox
                WHERE published_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY next_attempt_at, created_at, event_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Pending(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)));
        if (due.isEmpty()) return false;
        var event = due.getFirst();
        try {
            publisher.publish(event.topic(), event.id(), event.payload());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Outbox relay interrupted", interrupted);
        } catch (Exception failure) {
            int attempts = Math.min(30, event.attempts() + 1);
            long delay = Math.min(300L, 1L << Math.min(attempts - 1, 9));
            requireOne(jdbc.update("""
                    UPDATE transaction_outbox SET attempts = ?,
                        next_attempt_at = clock_timestamp() + (? * INTERVAL '1 second')
                    WHERE event_id = ? AND published_at IS NULL
                    """, attempts, delay, event.id()));
            log.warn("Outbox publication failed for event {} ({}); retry in {} seconds",
                    event.id(), failure.getClass().getSimpleName(), delay);
            return true;
        }
        // An acknowledgement followed by a database failure can lead to redelivery.
        requireOne(jdbc.update("""
                UPDATE transaction_outbox SET published_at = clock_timestamp()
                WHERE event_id = ? AND published_at IS NULL
                """, event.id()));
        return true;
    }

    private static void requireOne(int count) {
        if (count != 1) throw new IllegalStateException("Outbox state update failed");
    }

    private record Pending(String id, String topic, String payload, int attempts) {}
}
