package com.backendev.transactionservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** No database lock or transaction is held across the network call. Receiver versions fence stale writes. */
@Component
@RequiredArgsConstructor
@Slf4j
public class BalanceProjectionRelay {
    private final JdbcTemplate jdbc;
    private final TransactionProcessor processor;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean publishNext() {
        var due = jdbc.query("""
                SELECT account_number, balance, projection_version, attempts FROM balance_projection
                WHERE delivered_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY next_attempt_at, account_number LIMIT 1
                """, (rs, row) -> new Pending(rs.getLong(1), rs.getBigDecimal(2), rs.getLong(3), rs.getInt(4)));
        if (due.isEmpty()) return false;
        var item = due.getFirst();
        try {
            processor.syncBalanceToAccountService(item.number(), item.balance(), item.version());
        } catch (RuntimeException failure) {
            int attempts = Math.min(30, item.attempts() + 1);
            long delay = Math.min(300L, 1L << Math.min(attempts - 1, 9));
            // A superseding version or another successful relay wins over this stale failure.
            jdbc.update("""
                    UPDATE balance_projection SET attempts = ?,
                        next_attempt_at = clock_timestamp() + (? * INTERVAL '1 second')
                    WHERE account_number = ? AND projection_version = ? AND delivered_at IS NULL AND attempts = ?
                    """, attempts, delay, item.number(), item.version(), item.attempts());
            log.warn("Balance projection failed for account {} version {} ({})", item.number(), item.version(),
                    failure.getClass().getSimpleName());
            return true;
        }
        // A newer intent must never be acknowledged by an older HTTP response.
        jdbc.update("""
                UPDATE balance_projection SET delivered_at = clock_timestamp()
                WHERE account_number = ? AND projection_version = ? AND delivered_at IS NULL
                """, item.number(), item.version());
        return true;
    }

    private record Pending(long number, BigDecimal balance, long version, int attempts) {}
}
