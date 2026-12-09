package com.backendev.transactionservice.service;

import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import java.math.BigDecimal;

/** Matches NUMERIC(38,2) without rounding client amounts. */
final class Money {
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(36);

    private Money() {}

    static boolean fits(BigDecimal value) {
        return value != null && value.scale() <= 2 && value.abs().compareTo(LIMIT) < 0;
    }

    static void requireAmount(BigDecimal amount) {
        if (!fits(amount) || amount.signum() <= 0) {
            throw new InvalidTransactionRequestException("Amount must be positive with at most 36 integer and 2 fractional digits");
        }
    }
}
