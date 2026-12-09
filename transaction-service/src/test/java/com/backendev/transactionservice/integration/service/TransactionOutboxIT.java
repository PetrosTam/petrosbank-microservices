package com.backendev.transactionservice.integration.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.messaging.TransactionEventPublisher;
import com.backendev.transactionservice.messaging.TransactionOutbox;
import com.backendev.transactionservice.messaging.TransactionOutboxRelay;
import com.backendev.transactionservice.dto.NotificationEvent;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real PostgreSQL transactions; the transport is controlled to exercise failure windows. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TransactionOutboxIT extends PostgresIntegrationSupport {
    private static final long ACCOUNT = 720001L;
    @Autowired private IdempotentTransactionService money;
    @Autowired private TransactionOutbox outbox;
    @Autowired private TransactionOutboxRelay relay;
    @Autowired private TransactionRepository transactions;
    @Autowired private AccountBalanceRepository balances;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private AccountService accountService;
    @MockitoBean private SecurityService securityService;
    @MockitoBean private TransactionEventPublisher publisher;

    @BeforeEach void setup() {
        transactions.deleteAll();
        balances.deleteAll();
        when(securityService.getCurrentUserId()).thenReturn("123");
        when(securityService.getCurrentUserEmail()).thenReturn("outbox@example.invalid");
    }

    @Test void metricsReflectDurablePendingRetryAndDeliveredState() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            new com.backendev.transactionservice.monitoring.DeliveryQueueMetrics(jdbc).bindTo(registry);
            var pending = registry.get("petrosbank.delivery.pending").tag("queue", "transaction_outbox").gauge();
            var retrying = registry.get("petrosbank.delivery.retrying").tag("queue", "transaction_outbox").gauge();
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            money.deposit("metrics", request());
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            jdbc.update("UPDATE transaction_outbox SET attempts = 1");
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(1.0, retrying.value());
            jdbc.update("UPDATE transaction_outbox SET published_at = clock_timestamp()");
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
        } finally {
            registry.close();
        }
    }

    @Test void moneyCommitsOneStableEventAndReplayDoesNotEnqueueAgain() {
        var response = money.deposit("same", request());
        assertThat(money.deposit("same", request()).getTransactionId()).isEqualTo(response.getTransactionId());
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT transaction_id FROM transaction_outbox", String.class)).isEqualTo(response.getTransactionId());
        var payload = json.readValue(payload(), NotificationEvent.class);
        assertThat(payload.getEventId()).isEqualTo(eventId());
        assertThat(payload.getEventType()).isEqualTo("TRANSACTION_DEPOSITED");
        assertThat(payload.getStatus()).isEqualTo("COMPLETED");
        assertThat(published()).isZero();
        assertThat(balances.findById(ACCOUNT).orElseThrow().getBalance()).isEqualByComparingTo("10.00");
        verifyNoInteractions(publisher);
    }

    @Test void uncommittedEventIsInvisibleToIndependentRelayAndRollbackRemovesIt() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            money.deposit("rollback", request());
            assertThat(count()).isEqualTo(1);
            assertThat(relay.publishNext()).isFalse();
            status.setRollbackOnly();
        });
        assertThat(count()).isZero();
        assertThat(transactions.count()).isZero();
        assertThat(balances.findById(ACCOUNT)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_idempotency", Long.class)).isZero();
        verifyNoInteractions(publisher);
        verify(accountService, never()).syncBalanceWithAccountService(anyLong(), any(), anyLong());
    }

    @Test void outboxCannotBeWrittenOutsideMoneyTransaction() {
        assertThatThrownBy(() -> outbox.enqueue("missing", NotificationEvent.builder().build()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count()).isZero();
    }

    @Test void duplicateOutboxForSameTransactionRollsBackMoneyAndReservation() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var response = money.deposit("duplicate", request());
            outbox.enqueue(response.getTransactionId(), NotificationEvent.builder().eventId(UUID.randomUUID().toString()).build());
        })).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(count()).isZero();
        assertThat(transactions.count()).isZero();
        assertThat(balances.findById(ACCOUNT)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction_idempotency", Long.class)).isZero();
        verifyNoInteractions(publisher);
    }

    @Test void timeoutRetainsEventAndRetryUsesSameKeyAndPayload() throws Exception {
        money.deposit("retry", request());
        String id = eventId();
        String body = payload();
        doThrow(new TimeoutException("simulated acknowledgement uncertainty")).doNothing()
                .when(publisher).publish("transaction-events", id, body);
        assertThat(relay.publishNext()).isTrue();
        assertThat(published()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempts FROM transaction_outbox", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > created_at FROM transaction_outbox", Boolean.class)).isTrue();
        assertThat(eventId()).isEqualTo(id);
        assertThat(payload()).isEqualTo(body);
        jdbc.update("UPDATE transaction_outbox SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second'");
        assertThat(relay.publishNext()).isTrue();
        assertThat(published()).isEqualTo(1);
        assertThat(relay.publishNext()).isFalse();
        verify(publisher, times(2)).publish("transaction-events", id, body);
        assertThat(transactions.count()).isEqualTo(1);
    }

    @Test void repeatedFailuresCapBackoffWithoutDiscardingEvent() throws Exception {
        money.deposit("cap", request());
        jdbc.update("UPDATE transaction_outbox SET attempts = 30");
        doThrow(new TimeoutException()).when(publisher).publish(anyString(), anyString(), anyString());
        assertThat(relay.publishNext()).isTrue();
        assertThat(published()).isZero();
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempts FROM transaction_outbox", Integer.class)).isEqualTo(30);
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > clock_timestamp() + INTERVAL '280 seconds' FROM transaction_outbox", Boolean.class)).isTrue();
    }

    @Test void competingRelaysSkipLockedRowInsteadOfPublishingItTwice() throws Exception {
        money.deposit("race", request());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("relay test timeout");
            return null;
        }).when(publisher).publish(anyString(), anyString(), anyString());
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(relay::publishNext);
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(relay::publishNext);
            assertThat(second.get(5, TimeUnit.SECONDS)).isFalse();
            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(published()).isEqualTo(1);
            verify(publisher, times(1)).publish(anyString(), anyString(), anyString());
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void postgresV3UpgradePreservesMoneyAndIdempotencyWithoutInventingEvents() {
        String schema = "outbox_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("3").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account_balances VALUES (1, 25.50, CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO " + schema + ".transactions (transaction_id, amount, created_at, updated_at) VALUES ('legacy', 25.50, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO " + schema + ".transaction_idempotency (user_id,idempotency_key,request_fingerprint,transaction_id,response_json) VALUES (?,?,?,?,?)",
                    123L, "legacy-key", "a".repeat(64), "legacy", "{}");
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("4").baselineOnMigrate(false).cleanDisabled(true).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".account_balances", BigDecimal.class)).isEqualByComparingTo("25.50");
            assertThat(jdbc.queryForObject("SELECT transaction_id FROM " + schema + ".transaction_idempotency", String.class)).isEqualTo("legacy");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".transaction_outbox", Long.class)).isZero();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private static TransactionRequest request() { return new TransactionRequest(ACCOUNT, new BigDecimal("10.00"), "outbox"); }
    private long count() { return jdbc.queryForObject("SELECT count(*) FROM transaction_outbox", Long.class); }
    private long published() { return jdbc.queryForObject("SELECT count(*) FROM transaction_outbox WHERE published_at IS NOT NULL", Long.class); }
    private String eventId() { return jdbc.queryForObject("SELECT event_id FROM transaction_outbox", String.class); }
    private String payload() { return jdbc.queryForObject("SELECT payload FROM transaction_outbox", String.class); }
}
