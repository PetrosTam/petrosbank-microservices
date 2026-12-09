package com.backendev.transactionservice.integration.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import com.backendev.transactionservice.repository.TransactionRepository;
import com.backendev.transactionservice.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BalanceProjectionIT extends PostgresIntegrationSupport {
    private static final long A = 720301L;
    @Autowired private IdempotentTransactionService money;
    @Autowired private BalanceProjection projection;
    @Autowired private BalanceProjectionRelay relay;
    @Autowired private AccountBalanceRepository balances;
    @Autowired private TransactionRepository transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager tx;
    @Autowired private DataSource dataSource;
    @MockitoBean private AccountService accountService;
    @MockitoBean private SecurityService security;

    @BeforeEach void setup() {
        transactions.deleteAll();
        balances.deleteAll();
        when(security.getCurrentUserId()).thenReturn("123");
        when(security.getCurrentUserEmail()).thenReturn("projection@example.invalid");
    }

    @Test void metricsReflectDurablePendingRetryAndDeliveredState() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            new com.backendev.transactionservice.monitoring.DeliveryQueueMetrics(jdbc).bindTo(registry);
            var pending = registry.get("petrosbank.delivery.pending").tag("queue", "balance_projection").gauge();
            var retrying = registry.get("petrosbank.delivery.retrying").tag("queue", "balance_projection").gauge();
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            money.deposit("metrics", request("10.00"));
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            jdbc.update("UPDATE balance_projection SET attempts = 1");
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(1.0, retrying.value());
            jdbc.update("UPDATE balance_projection SET delivered_at = clock_timestamp()");
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
        } finally {
            registry.close();
        }
    }

    @Test void enqueueRequiresMoneyTransaction() {
        assertThatThrownBy(() -> projection.schedule(A)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(rows()).isZero();
    }

    @Test void coalescesCommittedUpdatesAndDoesNotAdvanceOnReplay() {
        var first = money.deposit("first", request("10.00"));
        money.deposit("second", request("20.00"));
        assertThat(money.deposit("first", request("10.00")).getTransactionId()).isEqualTo(first.getTransactionId());
        assertThat(rows()).isEqualTo(1);
        assertThat(version()).isEqualTo(2);
        assertThat(snapshot()).isEqualByComparingTo("30.00");
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(relay.publishNext()).isTrue();
        verify(accountService).syncBalanceWithAccountService(A, new BigDecimal("30.00"), 2L);
        assertThat(delivered()).isTrue();
        assertThat(relay.publishNext()).isFalse();
    }

    @Test void rollbackRemovesIntentAndIndependentRelayCannotSeeUncommittedMoney() {
        new TransactionTemplate(tx).executeWithoutResult(status -> {
            money.deposit("rollback", request("10.00"));
            assertThat(rows()).isEqualTo(1);
            assertThat(relay.publishNext()).isFalse();
            status.setRollbackOnly();
        });
        assertThat(rows()).isZero();
        assertThat(balances.findById(A)).isEmpty();
        assertThat(transactions.count()).isZero();
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
    }

    @Test void failedHttpAttemptRemainsPendingAndRetriesSameVersion() {
        money.deposit("retry", request("10.00"));
        doThrow(new IllegalStateException("outage")).doNothing().when(accountService)
                .syncBalanceWithAccountService(A, new BigDecimal("10.00"), 1L);
        assertThat(relay.publishNext()).isTrue();
        assertThat(delivered()).isFalse();
        assertThat(attempts()).isEqualTo(1);
        jdbc.update("UPDATE balance_projection SET next_attempt_at = clock_timestamp() - INTERVAL '1 second'");
        assertThat(relay.publishNext()).isTrue();
        assertThat(delivered()).isTrue();
        assertThat(version()).isEqualTo(1);
        verify(accountService, times(2)).syncBalanceWithAccountService(A, new BigDecimal("10.00"), 1L);
    }

    @Test void lateSuccessCannotAcknowledgeNewerIntentOrBlockMoney() throws Exception {
        money.deposit("old", request("10.00"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return null;
        }).when(accountService).syncBalanceWithAccountService(A, new BigDecimal("10.00"), 1L);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var old = pool.submit(relay::publishNext);
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            // Commit a new money request while the old HTTP call is still blocked.
            pool.submit(() -> money.deposit("new", request("5.00"))).get(10, TimeUnit.SECONDS);
            assertThat(version()).isEqualTo(2);
            release.countDown();
            assertThat(old.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(delivered()).isFalse();
            assertThat(relay.publishNext()).isTrue();
            verify(accountService).syncBalanceWithAccountService(A, new BigDecimal("15.00"), 2L);
            assertThat(delivered()).isTrue();
        } finally {
            release.countDown(); pool.shutdownNow();
            assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void lateFailureCannotDelayNewVersion() {
        money.deposit("old", request("10.00"));
        doAnswer(call -> {
            money.deposit("new", request("5.00"));
            throw new IllegalStateException("old response lost");
        }).when(accountService).syncBalanceWithAccountService(A, new BigDecimal("10.00"), 1L);
        assertThat(relay.publishNext()).isTrue();
        assertThat(version()).isEqualTo(2);
        assertThat(attempts()).isZero();
        assertThat(delivered()).isFalse();
        assertThat(relay.publishNext()).isTrue();
        assertThat(delivered()).isTrue();
    }

    @Test void backoffIsCappedWithoutDroppingPendingIntent() {
        money.deposit("cap", request("10.00"));
        jdbc.update("UPDATE balance_projection SET attempts=30");
        doThrow(new IllegalStateException("outage")).when(accountService)
                .syncBalanceWithAccountService(anyLong(), any(), anyLong());
        assertThat(relay.publishNext()).isTrue();
        assertThat(attempts()).isEqualTo(30);
        assertThat(delivered()).isFalse();
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > clock_timestamp() + INTERVAL '280 seconds' FROM balance_projection", Boolean.class)).isTrue();
    }

    @Test void postgresV4UpgradeSeedsLatestAuthoritativeBalanceWithoutInventingTransactions() {
        String schema = "projection_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).target("4")
                    .baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account_balances VALUES (1, 25.50, CURRENT_TIMESTAMP)");
            var flyway = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).cleanDisabled(true).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".balance_projection", BigDecimal.class)).isEqualByComparingTo("25.50");
            assertThat(jdbc.queryForObject("SELECT projection_version FROM " + schema + ".balance_projection", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".balance_projection WHERE delivered_at IS NULL", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".transactions", Long.class)).isZero();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    private static TransactionRequest request(String amount) { return new TransactionRequest(A, new BigDecimal(amount), "projection"); }
    private long rows() { return jdbc.queryForObject("SELECT count(*) FROM balance_projection", Long.class); }
    private long version() { return jdbc.queryForObject("SELECT projection_version FROM balance_projection WHERE account_number=?", Long.class, A); }
    private BigDecimal snapshot() { return jdbc.queryForObject("SELECT balance FROM balance_projection WHERE account_number=?", BigDecimal.class, A); }
    private int attempts() { return jdbc.queryForObject("SELECT attempts FROM balance_projection WHERE account_number=?", Integer.class, A); }
    private boolean delivered() { return jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM balance_projection WHERE account_number=?", Boolean.class, A); }
}
