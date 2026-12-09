package com.backendev.notificationservice.integration;

import com.backendev.notificationservice.consumer.InvalidNotificationEventException;
import com.backendev.notificationservice.dto.NotificationEvent;
import com.backendev.notificationservice.service.EmailService;
import com.backendev.notificationservice.service.NotificationDeliveryWorker;
import com.backendev.notificationservice.service.NotificationService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real PostgreSQL, actual Spring transaction proxies, controlled SMTP transport. */
@SpringJUnitConfig(NotificationInboxIT.Config.class)
class NotificationInboxIT {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("notification_it").withUsername("petrosbank_it")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);
    static { POSTGRES.start(); }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Config {
        @Bean DataSource dataSource() {
            var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
            Flyway.configure().dataSource(ds).locations("classpath:db/migration").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            return ds;
        }
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean PlatformTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean JsonMapper json() { return JsonMapper.builder().build(); }
        @Bean EmailService emailService() { return mock(EmailService.class); }
        @Bean NotificationService notificationService(JdbcTemplate jdbc, JsonMapper json) { return new NotificationService(jdbc, json); }
        @Bean NotificationDeliveryWorker worker(JdbcTemplate jdbc, EmailService email, JsonMapper json) { return new NotificationDeliveryWorker(jdbc, email, json); }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private NotificationService service;
    @Autowired private NotificationDeliveryWorker worker;
    @Autowired private EmailService email;
    @Autowired private PlatformTransactionManager tx;
    @Autowired private DataSource ds;

    @BeforeEach void resetDatabase() {
        jdbc.update("DELETE FROM notification_inbox");
        jdbc.update("DELETE FROM processed_events");
        reset(email);
    }

    private NotificationEvent event(String id) {
        return NotificationEvent.builder().eventId(id).eventType("TRANSACTION_DEPOSITED")
                .userId("42").email("inbox@example.invalid").subject("Deposit").message("Test deposit").build();
    }
    private int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class); }
    private int delivered() { return jdbc.queryForObject("SELECT count(*) FROM notification_inbox WHERE delivered_at IS NOT NULL", Integer.class); }
    private int attempts() { return jdbc.queryForObject("SELECT attempts FROM notification_inbox", Integer.class); }
    private void dueNow() { jdbc.update("UPDATE notification_inbox SET next_attempt_at = CURRENT_TIMESTAMP"); }

    @Test void metricsReflectDurablePendingRetryAndDeliveredState() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            new com.backendev.notificationservice.monitoring.DeliveryQueueMetrics(jdbc).bindTo(registry);
            var pending = registry.get("petrosbank.delivery.pending").tag("queue", "notification_inbox").gauge();
            var retrying = registry.get("petrosbank.delivery.retrying").tag("queue", "notification_inbox").gauge();
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            service.processNotification(event("metrics"));
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
            jdbc.update("UPDATE notification_inbox SET attempts = 1");
            org.junit.jupiter.api.Assertions.assertEquals(1.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(1.0, retrying.value());
            jdbc.update("UPDATE notification_inbox SET delivered_at = clock_timestamp()");
            org.junit.jupiter.api.Assertions.assertEquals(0.0, pending.value());
            org.junit.jupiter.api.Assertions.assertEquals(0.0, retrying.value());
        } finally {
            registry.close();
        }
    }

    @Test void acceptanceIsDurableAndDoesNotCallSmtp() {
        service.processNotification(event("one"));
        assertEquals(1, count("processed_events")); assertEquals(1, count("notification_inbox"));
        assertEquals(0, delivered()); verifyNoInteractions(email);
    }
    @Test void replayAndDistinctEventsAreHandledCorrectly() {
        service.processNotification(event("one")); service.processNotification(event("one"));
        service.processNotification(event("two"));
        assertEquals(2, count("processed_events")); assertEquals(2, count("notification_inbox"));
        verifyNoInteractions(email);
    }
    @Test void sameIdentityWithDifferentContentIsRejected() {
        service.processNotification(event("one")); var changed = event("one"); changed.setMessage("different");
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(changed));
        assertEquals(1, count("notification_inbox"));
        verifyNoInteractions(email);
    }
    @Test void outerRollbackRemovesBothRecordsAndAllowsRetry() {
        new TransactionTemplate(tx).executeWithoutResult(status -> {
            service.processNotification(event("one")); status.setRollbackOnly();
        });
        assertEquals(0, count("processed_events")); assertEquals(0, count("notification_inbox"));
        service.processNotification(event("one")); assertEquals(1, count("notification_inbox"));
    }
    @Test void failedInboxInsertRollsBackReceiptAndAllowsRedelivery() {
        jdbc.execute("ALTER TABLE notification_inbox ADD CONSTRAINT test_reject CHECK (event_id <> 'rejected')");
        try {
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                    () -> service.processNotification(event("rejected")));
            assertEquals(0, count("processed_events")); assertEquals(0, count("notification_inbox"));
        } finally { jdbc.execute("ALTER TABLE notification_inbox DROP CONSTRAINT test_reject"); }
        service.processNotification(event("rejected")); assertEquals(1, count("notification_inbox"));
    }
    @Test void concurrentReceiptsProduceExactlyOneInboxRow() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); service.processNotification(event("one")); return true; });
            var b = pool.submit(() -> { start.await(); service.processNotification(event("one")); return true; });
            start.countDown(); assertTrue(a.get(20, TimeUnit.SECONDS)); assertTrue(b.get(20, TimeUnit.SECONDS));
        }
        assertEquals(1, count("processed_events")); assertEquals(1, count("notification_inbox"));
        verifyNoInteractions(email);
    }
    @Test void smtpFailurePersistsRetryAndLaterAcceptanceMarksDelivered() {
        service.processNotification(event("one"));
        doThrow(new MailSendException("offline")).doNothing().when(email).sendEmail(any());
        assertTrue(worker.deliverNext()); assertEquals(1, attempts()); assertEquals(0, delivered());
        assertTrue(jdbc.queryForObject("SELECT i.next_attempt_at > p.processed_at FROM notification_inbox i JOIN processed_events p USING (event_id)", Boolean.class));
        dueNow(); assertTrue(worker.deliverNext()); assertEquals(1, delivered());
        assertFalse(worker.deliverNext()); verify(email, times(2)).sendEmail(event("one"));
    }
    @Test void repeatedFailuresCapBackoffWithoutDiscardingTheIntent() {
        service.processNotification(event("one"));
        jdbc.update("UPDATE notification_inbox SET attempts = 30");
        doThrow(new MailSendException("offline")).when(email).sendEmail(any());
        assertTrue(worker.deliverNext()); assertEquals(30, attempts()); assertEquals(0, delivered());
        assertTrue(jdbc.queryForObject("SELECT next_attempt_at > CURRENT_TIMESTAMP + INTERVAL '290 seconds' AND next_attempt_at <= CURRENT_TIMESTAMP + INTERVAL '300 seconds' FROM notification_inbox", Boolean.class));
        assertFalse(worker.deliverNext()); assertEquals(1, count("notification_inbox"));
    }
    @Test void completedDeliveryIsNotRepeatedByKafkaReplay() {
        service.processNotification(event("one")); assertTrue(worker.deliverNext());
        service.processNotification(event("one")); assertFalse(worker.deliverNext());
        assertEquals(1, delivered()); verify(email, times(1)).sendEmail(event("one"));
    }
    @Test void concurrentDeliveryWorkersCannotSendSameLockedRow() throws Exception {
        service.processNotification(event("one"));
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        doAnswer(invocation -> { entered.countDown(); assertTrue(release.await(20, TimeUnit.SECONDS)); return null; })
                .when(email).sendEmail(any());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(worker::deliverNext);
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertFalse(pool.submit(worker::deliverNext).get(10, TimeUnit.SECONDS));
            } finally { release.countDown(); }
            assertTrue(first.get(20, TimeUnit.SECONDS));
        }
        assertEquals(1, delivered()); verify(email, times(1)).sendEmail(event("one"));
    }
    @Test void migrationFromV1PreservesLegacyReceiptWithoutInventingEmail() {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("1").load().migrate();
            jdbc.update("INSERT INTO " + schema + ".processed_events(event_id,event_type,processed_at) VALUES ('old','USER_REGISTERED',CURRENT_TIMESTAMP)");
            var upgraded = Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load();
            assertEquals(1, upgraded.migrate().migrationsExecuted); upgraded.validate();
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".processed_events", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".notification_inbox", Integer.class));
            assertEquals(0, upgraded.migrate().migrationsExecuted);
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}
