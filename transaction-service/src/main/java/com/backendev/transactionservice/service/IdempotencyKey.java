package com.backendev.transactionservice.service;

import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import java.util.List;
import java.util.regex.Pattern;

public final class IdempotencyKey {
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private IdempotencyKey() {}

    public static String require(String key) {
        if (key == null || !VALID.matcher(key).matches()) {
            throw new InvalidTransactionRequestException("Idempotency-Key must contain 1-128 ASCII letters, digits or ._:-");
        }
        return key;
    }

    public static String requireSingle(List<String> values) {
        if (values.size() != 1) {
            throw new InvalidTransactionRequestException("Exactly one Idempotency-Key header is required");
        }
        return require(values.getFirst());
    }
}
