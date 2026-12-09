package com.backendev.transactionservice.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransactionResponse;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.enums.TransactionStatus;
import com.backendev.transactionservice.enums.TransactionType;
import com.backendev.transactionservice.exception.IdempotencyConflictException;
import com.backendev.transactionservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.function.Supplier;

/** All public monetary HTTP mutations enter through this transaction boundary. */
@Service
@RequiredArgsConstructor
public class IdempotentTransactionService {
    private final TransactionService transactions;
    private final SecurityService security;
    private final JdbcTemplate jdbc;
    private final TransactionRepository transactionRepository;
    private final JsonMapper json;

    @Transactional(rollbackFor = Exception.class)
    public TransactionResponse deposit(String key, TransactionRequest request) {
        return execute(key, TransactionFingerprint.of(TransactionType.DEPOSIT, request.getAccountNumber(),
                request.getAccountNumber(), request.getAmount(), request.getDescription()),
                () -> transactions.deposit(request));
    }

    @Transactional(rollbackFor = Exception.class)
    public TransactionResponse withdraw(String key, TransactionRequest request) {
        return execute(key, TransactionFingerprint.of(TransactionType.WITHDRAWAL, request.getAccountNumber(),
                request.getAccountNumber(), request.getAmount(), request.getDescription()),
                () -> transactions.withdraw(request));
    }

    @Transactional(rollbackFor = Exception.class)
    public TransactionResponse transfer(String key, TransferRequest request) {
        return execute(key, TransactionFingerprint.of(TransactionType.TRANSFER, request.getFromAccountNumber(),
                request.getToAccountNumber(), request.getAmount(), request.getDescription()),
                () -> transactions.transfer(request));
    }

    private TransactionResponse execute(String key, String fingerprint, Supplier<TransactionResponse> operation) {
        IdempotencyKey.require(key);
        long userId = Long.parseLong(security.getCurrentUserId());
        if (userId <= 0) throw new SecurityException("Invalid authenticated user");
        // Require the actual isolation level, including when joining an enclosing transaction.
        if (!"read committed".equals(jdbc.queryForObject("SHOW transaction_isolation", String.class))) {
            throw new IllegalStateException("Monetary idempotency requires READ COMMITTED isolation");
        }
        // PostgreSQL waits on the unique index for a concurrent uncommitted reservation.
        // The next READ COMMITTED statement sees the winner's committed response.
        int inserted = jdbc.update("""
                INSERT INTO transaction_idempotency (user_id, idempotency_key, request_fingerprint)
                VALUES (?, ?, ?) ON CONFLICT (user_id, idempotency_key) DO NOTHING
                """, userId, key, fingerprint);
        if (inserted == 0) {
            Stored stored = jdbc.queryForObject("""
                    SELECT request_fingerprint, transaction_id, response_json
                    FROM transaction_idempotency WHERE user_id = ? AND idempotency_key = ?
                    """, (rs, row) -> new Stored(rs.getString(1), rs.getString(2), rs.getString(3)), userId, key);
            if (stored == null) throw new IllegalStateException("Missing idempotency record");
            if (!fingerprint.equals(stored.fingerprint())) throw new IdempotencyConflictException();
            if (stored.transactionId() == null || stored.response() == null) {
                throw new IllegalStateException("Incomplete idempotency record");
            }
            // Return the original historical result for this authenticated customer.
            // Never rerun the money operation, account projection or event callback.
            TransactionResponse replay = json.readValue(stored.response(), TransactionResponse.class);
            if (replay == null || !stored.transactionId().equals(replay.getTransactionId())
                    || replay.getStatus() != TransactionStatus.COMPLETED) {
                throw new IllegalStateException("Invalid stored transaction response");
            }
            return replay;
        }
        TransactionResponse response = operation.get();
        if (response == null || response.getStatus() != TransactionStatus.COMPLETED
                || response.getTransactionId() == null) throw new IllegalStateException("Money operation did not complete");
        // Flush the JPA transaction row before the JDBC foreign-key reference.
        // JdbcTemplate and JPA share the same DataSource/transaction manager.
        transactionRepository.flush();
        int updated = jdbc.update("""
                UPDATE transaction_idempotency SET transaction_id = ?, response_json = ?
                WHERE user_id = ? AND idempotency_key = ? AND transaction_id IS NULL
                """, response.getTransactionId(), json.writeValueAsString(response), userId, key);
        if (updated != 1) throw new IllegalStateException("Idempotency completion failed");
        return response;
    }

    private record Stored(String fingerprint, String transactionId, String response) {}
}
