package com.backendev.transactionservice.service;

import com.backendev.transactionservice.enums.TransactionType;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Versioned, length-prefixed canonical fields; null and empty are distinct. */
final class TransactionFingerprint {
    private TransactionFingerprint() {}

    static String of(TransactionType type, Long from, Long to, BigDecimal amount, String description) {
        Money.requireAmount(amount);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            add(digest, "petrosbank-money-v1");
            add(digest, type.name());
            add(digest, from == null ? null : from.toString());
            add(digest, to == null ? null : to.toString());
            add(digest, amount.setScale(2).toPlainString());
            add(digest, description);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static void add(MessageDigest digest, String value) {
        if (value != null && !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new com.backendev.transactionservice.exception.InvalidTransactionRequestException("Invalid Unicode in transaction request");
        }
        byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes == null ? -1 : bytes.length).array());
        if (bytes != null) digest.update(bytes);
    }
}
