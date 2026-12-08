package com.backendev.transactionservice.integration.repository;

import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.entity.Transaction;
import com.backendev.transactionservice.enums.TransactionStatus;
import com.backendev.transactionservice.enums.TransactionType;
import com.backendev.transactionservice.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;

import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
class TransactionRepositoryIT extends PostgresIntegrationSupport {

    @Autowired
    private TransactionRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private static final Long ACC_NUM_1 = 1234567890L;
    private static final Long ACC_NUM_2 = 9876543210L;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
    }

    @Test
    void testSaveDeposit() {
        Transaction txn = new Transaction("TXN-001", ACC_NUM_1, null, BigDecimal.valueOf(500),
                TransactionType.DEPOSIT, TransactionStatus.SUCCESS, "Deposit salary", Instant.now(), null);
        repository.save(txn);

        Optional<Transaction> found = repository.findById("TXN-001");
        assertTrue(found.isPresent());
        assertEquals(TransactionType.DEPOSIT, found.get().getType());
    }

    @Test
    void testSaveTransfer() {
        Transaction txn = new Transaction("TXN-002", ACC_NUM_1, ACC_NUM_2, BigDecimal.valueOf(1000),
                TransactionType.TRANSFER, TransactionStatus.SUCCESS, "Transfer", Instant.now(), null);
        repository.save(txn);

        Transaction found = repository.findById("TXN-002").orElseThrow();
        assertEquals(ACC_NUM_2, found.getToAccountNumber());
    }

    @Test
    void testFindByAccountNumberOrderByCreatedDesc() {
        repository.save(new Transaction("TXN-001", ACC_NUM_1, null, BigDecimal.valueOf(100),
                TransactionType.DEPOSIT, TransactionStatus.SUCCESS, "T1", Instant.now().minusSeconds(20), null));
        repository.save(new Transaction("TXN-002", ACC_NUM_1, null, BigDecimal.valueOf(200),
                TransactionType.DEPOSIT, TransactionStatus.SUCCESS, "T2", Instant.now(), null));

        repository.flush();
        // The entity's @CreationTimestamp controls INSERT timestamps. Set distinct, deterministic
        // database values after INSERT, then clear the persistence context before querying.
        assertEquals(1, jdbcTemplate.update("UPDATE transactions SET created_at = CAST(? AS TIMESTAMP WITH TIME ZONE) WHERE transaction_id = ?",
                "2026-01-01T10:00:00Z", "TXN-001"));
        assertEquals(1, jdbcTemplate.update("UPDATE transactions SET created_at = CAST(? AS TIMESTAMP WITH TIME ZONE) WHERE transaction_id = ?",
                "2026-01-01T10:01:00Z", "TXN-002"));
        entityManager.clear();

        List<Transaction> txns = repository.findAllByFromAccountNumberOrderByCreatedAtDesc(ACC_NUM_1);
        assertEquals(2, txns.size());
        assertEquals("TXN-002", txns.get(0).getTransactionId());
        assertEquals("TXN-001", txns.get(1).getTransactionId());
        assertTrue(txns.get(0).getCreatedAt().isAfter(txns.get(1).getCreatedAt()));
    }

    @Test
    void testFindByAccountNumberEmpty() {
        List<Transaction> txns = repository.findAllByFromAccountNumberOrderByCreatedAtDesc(ACC_NUM_1);
        assertTrue(txns.isEmpty());
    }

    @Test
    void testUpdateTransactionStatus() {
        repository.save(new Transaction("TXN-001", ACC_NUM_1, null, BigDecimal.valueOf(500),
                TransactionType.DEPOSIT, TransactionStatus.PENDING, "Test", Instant.now(), null));

        Transaction txn = repository.findById("TXN-001").orElseThrow();
        txn.setStatus(TransactionStatus.COMPLETED);
        repository.save(txn);

        assertEquals(TransactionStatus.COMPLETED, repository.findById("TXN-001").orElseThrow().getStatus());
    }

    @Test
    void testDeleteTransaction() {
        repository.save(new Transaction("TXN-001", ACC_NUM_1, null, BigDecimal.valueOf(500),
                TransactionType.DEPOSIT, TransactionStatus.SUCCESS, "Test", Instant.now(), null));
        repository.deleteById("TXN-001");

        assertTrue(repository.findById("TXN-001").isEmpty());
    }

    @Test
    void testMultipleAccountsTransactions() {
        repository.save(new Transaction("TXN-001", ACC_NUM_1, null, BigDecimal.valueOf(100),
                TransactionType.DEPOSIT, TransactionStatus.SUCCESS, "T1", Instant.now(), null));
        repository.save(new Transaction("TXN-002", ACC_NUM_2, null, BigDecimal.valueOf(200),
                TransactionType.WITHDRAWAL, TransactionStatus.SUCCESS, "T2", Instant.now(), null));

        List<Transaction> acc1 = repository.findAllByFromAccountNumberOrderByCreatedAtDesc(ACC_NUM_1);
        List<Transaction> acc2 = repository.findAllByFromAccountNumberOrderByCreatedAtDesc(ACC_NUM_2);

        assertEquals(1, acc1.size());
        assertEquals(1, acc2.size());
    }
}
