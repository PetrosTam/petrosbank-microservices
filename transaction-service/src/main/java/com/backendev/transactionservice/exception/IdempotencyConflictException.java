package com.backendev.transactionservice.exception;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException() {
        super("Idempotency key already used for a different transaction request");
    }
}
