package com.backendev.transactionservice.integration.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransactionResponse;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.entity.AccountBalance;
import com.backendev.transactionservice.exception.IdempotencyConflictException;
import com.backendev.transactionservice.exception.InsufficientFundsException;
import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.messaging.TransactionEventPublisher;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import com.backendev.transactionservice.repository.TransactionRepository;
import com.backendev.transactionservice.service.AccountService;
import com.backendev.transactionservice.service.IdempotentTransactionService;
import com.backendev.transactionservice.service.SecurityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** No test transaction: every worker invokes the real proxied service in PostgreSQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TransactionIdempotencyIT extends PostgresIntegrationSupport {
    private static final long A = 711001L;
    private static final long B = 711002L;
    @Autowired private IdempotentTransactionService service;
    @Autowired private TransactionRepository transactions;
    @Autowired private AccountBalanceRepository balances;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private AccountService accountService;
    @MockitoBean private SecurityService securityService;
    @MockitoBean private TransactionEventPublisher eventPublisher;

    @BeforeEach void setup() {
        transactions.deleteAll();
        balances.deleteAll();
        when(securityService.getCurrentUserId()).thenReturn("123");
        when(securityService.getCurrentUserEmail()).thenReturn("idempotency@example.invalid");
    }

    @Test void depositReplayReturnsOriginalSnapshotEvenAfterBalanceChanges() {
        var first = service.deposit("deposit-1", request(A, "10.00"));
        service.deposit("deposit-2", request(A, "20.00"));
        var replay = service.deposit("deposit-1", request(A, "10"));
        assertThat(replay).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(first);
        assertThat(replay.getAccountBalance()).isEqualByComparingTo("10.00");
        assertBalance(A, "30.00");
        assertRows(2);
        verify(eventPublisher, times(2)).publishTransactionEvent(any());
        verify(accountService, times(2)).syncBalanceWithAccountService(eq(A), any());
    }

    @Test void withdrawalIsAppliedOnce() {
        seed(A, "100.00");
        var first = service.withdraw("withdraw-1", request(A, "25.00"));
        assertThat(service.withdraw("withdraw-1", request(A, "25.0")).getTransactionId()).isEqualTo(first.getTransactionId());
        assertBalance(A, "75.00");
        assertRows(1);
        verify(eventPublisher).publishTransactionEvent(any());
    }

    @Test void transferIsAppliedOnceToBothAccounts() {
        seed(A, "100.00");
        var request = new TransferRequest(A, B, new BigDecimal("25.00"), "transfer");
        var first = service.transfer("transfer-1", request);
        assertThat(service.transfer("transfer-1", request).getTransactionId()).isEqualTo(first.getTransactionId());
        assertBalance(A, "75.00");
        assertBalance(B, "25.00");
        assertRows(1);
        verify(eventPublisher).publishTransactionEvent(any());
        verify(accountService).syncBalanceWithAccountService(eq(A), any());
        verify(accountService).syncBalanceWithAccountService(eq(B), any());
    }

    @Test void sameKeyDifferentAmountOperationAccountOrDescriptionConflicts() {
        service.deposit("conflict", request(A, "10.00"));
        assertThatThrownBy(() -> service.deposit("conflict", request(A, "11.00"))).isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> service.withdraw("conflict", request(A, "10.00"))).isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> service.deposit("conflict", request(B, "10.00"))).isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> service.deposit("conflict", new TransactionRequest(A, BigDecimal.TEN, "other")))
                .isInstanceOf(IdempotencyConflictException.class);
        assertBalance(A, "10.00");
        assertRows(1);
        verify(eventPublisher).publishTransactionEvent(any());
    }

    @Test void concurrentIdenticalRequestsCommitOneMutationAndReturnSameResponse() throws Exception {
        var responses = race(() -> service.deposit("race", request(A, "10.00")),
                () -> service.deposit("race", request(A, "10.00")));
        assertThat(responses.getFirst().getTransactionId()).isEqualTo(responses.getLast().getTransactionId());
        assertThat(responses.getFirst().getAccountBalance()).isEqualByComparingTo("10.00");
        assertThat(responses.getLast().getAccountBalance()).isEqualByComparingTo("10.00");
        assertBalance(A, "10.00");
        assertRows(1);
        verify(eventPublisher).publishTransactionEvent(any());
        verify(accountService).syncBalanceWithAccountService(eq(A), any());
    }

    @Test void concurrentDifferentPayloadsWithSameKeyHaveOneWinner() throws Exception {
        var outcomes = race(() -> attempt("race-conflict", "10.00"), () -> attempt("race-conflict", "20.00"));
        assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        assertThat(balances.findById(A).orElseThrow().getBalance())
                .isIn(new BigDecimal("10.00"), new BigDecimal("20.00"));
        assertRows(1);
        verify(eventPublisher).publishTransactionEvent(any());
    }

    @Test void sameKeyInTwoCustomerNamespacesIsIndependent() {
        var first = service.deposit("shared-key", request(A, "10.00"));
        when(securityService.getCurrentUserId()).thenReturn("456");
        var second = service.deposit("shared-key", request(B, "20.00"));
        assertThat(second.getTransactionId()).isNotEqualTo(first.getTransactionId());
        assertBalance(A, "10.00");
        assertBalance(B, "20.00");
        assertRows(2);
    }

    @Test void insufficientFundsRollsBackReservationAndAllowsRetry() {
        assertThatThrownBy(() -> service.withdraw("retry", request(A, "20.00"))).isInstanceOf(InsufficientFundsException.class);
        assertRows(0);
        assertThat(balances.findById(A)).isEmpty();
        verify(eventPublisher, never()).publishTransactionEvent(any());
        seed(A, "100.00");
        service.withdraw("retry", request(A, "20.00"));
        assertBalance(A, "80.00");
        assertRows(1);
    }

    @Test void enclosingRollbackRemovesMoneyAndReservationAndCallbacks() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            service.deposit("rollback", request(A, "10.00"));
            status.setRollbackOnly();
        });
        assertRows(0);
        assertThat(balances.findById(A)).isEmpty();
        verify(eventPublisher, never()).publishTransactionEvent(any());
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any());
        service.deposit("rollback", request(A, "10.00"));
        assertBalance(A, "10.00");
        assertRows(1);
    }

    @Test void postgresV2UpgradePreservesExistingMoneyAndRejectsDuplicateKeys() {
        String schema = "idempotency_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("2").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account_balances VALUES (1, 25.50, CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO " + schema + ".transactions (transaction_id, amount, created_at, updated_at) VALUES ('legacy', 25.50, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).cleanDisabled(true).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".account_balances WHERE account_number = 1", BigDecimal.class)).isEqualByComparingTo("25.50");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".transactions WHERE transaction_id = 'legacy'", Long.class)).isEqualTo(1L);
            String insert = "INSERT INTO " + schema + ".transaction_idempotency (user_id,idempotency_key,request_fingerprint) VALUES (?,?,?)";
            jdbc.update(insert, 123L, "legacy-key", "a".repeat(64));
            assertThatThrownBy(() -> jdbc.update(insert, 123L, "legacy-key", "b".repeat(64)))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private boolean attempt(String key, String amount) {
        try { service.deposit(key, request(A, amount)); return true; }
        catch (IdempotencyConflictException expected) { return false; }
    }
    private static TransactionRequest request(long account, String amount) {
        return new TransactionRequest(account, new BigDecimal(amount), "payment");
    }
    private void seed(long account, String balance) {
        balances.saveAndFlush(new AccountBalance(account, new BigDecimal(balance), Instant.now()));
    }
    private void assertBalance(long number, String balance) {
        assertThat(balances.findById(number).orElseThrow().getBalance()).isEqualByComparingTo(balance);
    }
    private void assertRows(long count) {
        assertThat(transactions.count()).isEqualTo(count);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_idempotency", Long.class)).isEqualTo(count);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_idempotency WHERE transaction_id IS NOT NULL AND response_json IS NOT NULL", Long.class)).isEqualTo(count);
    }
    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { ready.countDown(); if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("race start timeout"); return first.call(); });
            var b = pool.submit(() -> { ready.countDown(); if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("race start timeout"); return second.call(); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown(); pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
    }
}
