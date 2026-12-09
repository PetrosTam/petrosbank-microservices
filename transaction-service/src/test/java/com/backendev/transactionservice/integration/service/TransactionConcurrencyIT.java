package com.backendev.transactionservice.integration.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.entity.AccountBalance;
import com.backendev.transactionservice.enums.TransactionStatus;
import com.backendev.transactionservice.exception.InsufficientFundsException;
import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import com.backendev.transactionservice.repository.TransactionRepository;
import com.backendev.transactionservice.service.AccountService;
import com.backendev.transactionservice.service.SecurityService;
import com.backendev.transactionservice.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** No test transaction: each worker commits/rolls back independently in real PostgreSQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TransactionConcurrencyIT extends PostgresIntegrationSupport {
    private static final long A = 710001L;
    private static final long B = 710002L;
    @Autowired private TransactionService service;
    @Autowired private com.backendev.transactionservice.service.BalanceProjectionRelay projectionRelay;
    @Autowired private TransactionRepository transactions;
    @Autowired private AccountBalanceRepository balances;
    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private AccountService accountService;
    @MockitoBean private SecurityService securityService;

    @BeforeEach
    void setup() {
        transactions.deleteAll();
        balances.deleteAll();
        when(securityService.getCurrentUserId()).thenReturn("123");
        when(securityService.getCurrentUserEmail()).thenReturn("concurrency@example.invalid");
    }

    @Test
    void simultaneousFirstDepositsDoNotLoseMoney() throws Exception {
        var projected = new ConcurrentHashMap<Long, BigDecimal>();
        doAnswer(call -> { projected.put(call.getArgument(0), call.getArgument(1)); return null; })
                .when(accountService).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(race(() -> deposit(A, "10.00"), () -> deposit(A, "20.00")))
                .containsExactlyInAnyOrder(true, true);
        assertBalance(A, "30.00");
        assertThat(projectionRelay.publishNext()).isTrue();
        assertThat(projected.get(A)).isEqualByComparingTo("30.00");
        assertThat(balances.count()).isEqualTo(1);
        assertCompleted(2);
    }

    @Test
    void concurrentWithdrawalsCannotOverspend() throws Exception {
        seed(A, "100.00");
        assertThat(race(() -> withdraw(A, "80.00"), () -> withdraw(A, "80.00")))
                .containsExactlyInAnyOrder(true, false);
        assertBalance(A, "20.00");
        assertCompleted(1);
    }

    @Test
    void transfersFromSameSenderCannotOverspend() throws Exception {
        seed(A, "100.00");
        assertThat(race(() -> transfer(A, B, "80.00"), () -> transfer(A, B + 1, "80.00")))
                .containsExactlyInAnyOrder(true, false);
        assertBalance(A, "20.00");
        BigDecimal recipients = balances.findAll().stream().filter(b -> b.getAccountNumber() != A)
                .map(AccountBalance::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(recipients).isEqualByComparingTo("80.00");
        assertCompleted(1);
    }

    @Test
    void oppositeDirectionTransfersPreserveTotal() throws Exception {
        seed(A, "100.00");
        seed(B, "100.00");
        assertThat(race(() -> transfer(A, B, "30.00"), () -> transfer(B, A, "20.00")))
                .containsExactlyInAnyOrder(true, true);
        assertBalance(A, "90.00");
        assertBalance(B, "110.00");
        assertCompleted(2);
    }

    @Test
    void recipientOverflowRollsBackSenderAndTransactionRecord() {
        seed(A, "100.00");
        String maximum = "9".repeat(36) + ".99";
        seed(B, maximum);
        assertThatThrownBy(() -> transfer(A, B, "0.01"))
                .isInstanceOf(InvalidTransactionRequestException.class);
        assertBalance(A, "100.00");
        assertBalance(B, maximum);
        assertCompleted(0);
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_outbox", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM balance_projection", Long.class)).isZero();
    }

    @Test
    void firstOverdraftRollsBackNewRowAndPendingTransaction() {
        assertThatThrownBy(() -> withdraw(A, "1.00")).isInstanceOf(InsufficientFundsException.class);
        assertThat(balances.findById(A)).isEmpty();
        assertCompleted(0);
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_outbox", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM balance_projection", Long.class)).isZero();
    }

    @Test
    void exactWithdrawalProjectsZeroOnlyAfterCommit() throws Exception {
        seed(A, "10.00");
        var observedCommitted = new AtomicBoolean(false);
        doAnswer(call -> {
            // Independent connection, not the Spring-bound projection transaction.
            try (var connection = dataSource.getConnection();
                 var statement = connection.prepareStatement("SELECT count(*) FROM transactions WHERE status = 'COMPLETED'" );
                 var rows = statement.executeQuery()) {
                rows.next();
                observedCommitted.set(rows.getLong(1) == 1);
            }
            return null;
        }).when(accountService).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        withdraw(A, "10.00");
        assertBalance(A, "0.00");
        assertCompleted(1);
        assertThat(projectionRelay.publishNext()).isTrue();
        assertThat(observedCommitted.get()).isTrue();
        verify(accountService).syncBalanceWithAccountService(A, new BigDecimal("0.00"), 1L);
    }

    @Test
    void mirrorFailureDoesNotRollBackCommittedMoney() {
        doThrow(new IllegalStateException("simulated mirror outage"))
                .when(accountService).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        deposit(A, "10.00");
        assertBalance(A, "10.00");
        assertCompleted(1);
        assertThat(projectionRelay.publishNext()).isTrue();
        assertThat(jdbc.queryForObject("SELECT attempts FROM balance_projection WHERE account_number=?", Integer.class, A)).isEqualTo(1);
    }

    @Test
    void outerRollbackDoesNotProjectOrPublishUncommittedBalance() {
        var template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            deposit(A, "10.00");
            status.setRollbackOnly();
        });
        assertThat(balances.findById(A)).isEmpty();
        assertCompleted(0);
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_outbox", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM balance_projection", Long.class)).isZero();
    }

    @Test
    void databaseRejectsNegativeAndNullBalances() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO account_balances VALUES (?, -1, CURRENT_TIMESTAMP)", A))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO account_balances VALUES (?, NULL, CURRENT_TIMESTAMP)", A))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(balances.count()).isZero();
    }

    @Test
    void postgresUpgradePreservesMoneyAndRejectsNonpositiveAmounts() {
        String schema = "money_upgrade_" + java.util.UUID.randomUUID().toString().replace("-", "");
        try {
            org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("1").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account_balances VALUES (1, 25.50, CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO " + schema + ".transactions (transaction_id, amount, created_at, updated_at) "
                    + "VALUES ('legacy', 25.50, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("2").baselineOnMigrate(false).cleanDisabled(true).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".account_balances WHERE account_number = 1", BigDecimal.class))
                    .isEqualByComparingTo("25.50");
            assertThat(jdbc.queryForObject("SELECT amount FROM " + schema + ".transactions WHERE transaction_id = 'legacy'", BigDecimal.class))
                    .isEqualByComparingTo("25.50");
            assertThatThrownBy(() -> jdbc.update("UPDATE " + schema + ".transactions SET amount = 0"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally {
            // Generated schema only, on the PostgreSQL target verified by the inherited safety guard.
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void postgresUpgradeRefusesInvalidHistoricalBalanceWithoutChangingIt() {
        String schema = "money_invalid_" + java.util.UUID.randomUUID().toString().replace("-", "");
        try {
            org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("1").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account_balances VALUES (1, -1.00, CURRENT_TIMESTAMP)");
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("2").baselineOnMigrate(false).cleanDisabled(true).load();
            assertThatThrownBy(flyway::migrate).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".account_balances WHERE account_number = 1", BigDecimal.class))
                    .isEqualByComparingTo("-1.00");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".flyway_schema_history WHERE success AND version = '2'", Long.class)).isZero();
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private void seed(long account, String value) {
        balances.saveAndFlush(new AccountBalance(account, new BigDecimal(value), Instant.now()));
    }
    private void deposit(long account, String value) {
        service.deposit(new TransactionRequest(account, new BigDecimal(value), "deposit"));
    }
    private void withdraw(long account, String value) {
        service.withdraw(new TransactionRequest(account, new BigDecimal(value), "withdraw"));
    }
    private void transfer(long from, long to, String value) {
        service.transfer(new TransferRequest(from, to, new BigDecimal(value), "transfer"));
    }
    private void assertBalance(long number, String expected) {
        assertThat(balances.findById(number).orElseThrow().getBalance()).isEqualByComparingTo(expected);
    }
    private void assertCompleted(int count) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_outbox", Long.class)).isEqualTo((long) count);
        assertThat(transactions.findAll()).hasSize(count).allSatisfy(row ->
                assertThat(row.getStatus()).isEqualTo(TransactionStatus.COMPLETED));
    }

    // Both workers wait at a barrier before entering independent proxied service calls.
    private static List<Boolean> race(Runnable first, Runnable second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            for (Runnable operation : List.of(first, second)) {
                futures.add(pool.submit((Callable<Boolean>) () -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Race start timed out");
                    try { operation.run(); return true; }
                    catch (InsufficientFundsException expected) { return false; }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(futures.get(0).get(30, TimeUnit.SECONDS), futures.get(1).get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
    }
}
