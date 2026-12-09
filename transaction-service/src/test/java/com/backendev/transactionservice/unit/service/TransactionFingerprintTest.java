package com.backendev.transactionservice.service;

import com.backendev.transactionservice.enums.TransactionType;
import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TransactionFingerprintTest {
    private static String hash(TransactionType type, Long from, Long to, String amount, String description) {
        return TransactionFingerprint.of(type, from, to, new BigDecimal(amount), description);
    }

    @Test void equivalentMoneyRepresentationsHaveSameFingerprint() {
        String first = hash(TransactionType.TRANSFER, 1L, 2L, "10", "note");
        assertThat(first).matches("[0-9a-f]{64}")
                .isEqualTo(hash(TransactionType.TRANSFER, 1L, 2L, "10.00", "note"));
    }

    @Test void operationAccountsAmountAndDescriptionAreBound() {
        String first = hash(TransactionType.TRANSFER, 1L, 2L, "10", "note");
        assertThat(first).isNotEqualTo(hash(TransactionType.DEPOSIT, 1L, 2L, "10", "note"))
                .isNotEqualTo(hash(TransactionType.TRANSFER, 2L, 1L, "10", "note"))
                .isNotEqualTo(hash(TransactionType.TRANSFER, 1L, 3L, "10", "note"))
                .isNotEqualTo(hash(TransactionType.TRANSFER, 1L, 2L, "10.01", "note"))
                .isNotEqualTo(hash(TransactionType.TRANSFER, 1L, 2L, "10", "note "));
    }

    @Test void nullEmptyAndUnicodeAreDistinct() {
        assertThat(hash(TransactionType.DEPOSIT, 1L, 1L, "1", null))
                .isNotEqualTo(hash(TransactionType.DEPOSIT, 1L, 1L, "1", ""));
        assertThat(hash(TransactionType.DEPOSIT, 1L, 1L, "1", "α"))
                .isNotEqualTo(hash(TransactionType.DEPOSIT, 1L, 1L, "1", "β"));
    }

    @Test void invalidAmountsAndUnpairedSurrogatesAreRejected() {
        for (String amount : new String[]{"0", "-1", "1.001"}) {
            assertThatThrownBy(() -> hash(TransactionType.DEPOSIT, 1L, 1L, amount, "note"))
                    .isInstanceOf(InvalidTransactionRequestException.class);
        }
        assertThatThrownBy(() -> hash(TransactionType.DEPOSIT, 1L, 1L, "1", String.valueOf((char) 0xD800)))
                .isInstanceOf(InvalidTransactionRequestException.class);
    }
}
