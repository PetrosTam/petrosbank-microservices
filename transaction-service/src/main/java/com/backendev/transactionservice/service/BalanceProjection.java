package com.backendev.transactionservice.service;

import com.backendev.transactionservice.repository.AccountBalanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coalesced, versioned mirror intent, committed atomically with the authoritative balance. */
@Component
@RequiredArgsConstructor
public class BalanceProjection {
    private final AccountBalanceRepository balances;
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(Long number) {
        // TransactionHandler already owns this monetary row lock; the JPA query flushes the balance.
        var balance = balances.findForUpdate(number).orElseThrow().getBalance();
        int changed = jdbc.update("""
                INSERT INTO balance_projection (account_number, balance, projection_version)
                VALUES (?, ?, 1)
                ON CONFLICT (account_number) DO UPDATE SET balance = EXCLUDED.balance,
                    projection_version = balance_projection.projection_version + 1,
                    attempts = 0, next_attempt_at = clock_timestamp(), delivered_at = NULL
                """, number, balance);
        if (changed != 1) throw new IllegalStateException("Balance projection enqueue failed");
    }
}
