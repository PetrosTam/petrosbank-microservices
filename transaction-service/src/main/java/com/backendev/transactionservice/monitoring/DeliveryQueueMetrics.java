package com.backendev.transactionservice.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Durable, low-cardinality snapshots. No customer or event identifiers are labels. */
@Component
public class DeliveryQueueMetrics implements MeterBinder {
    private final JdbcTemplate jdbc;

    public DeliveryQueueMetrics(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public void bindTo(MeterRegistry registry) {
        register(registry, "transaction_outbox", "SELECT count(*) FROM transaction_outbox WHERE published_at IS NULL",
                "SELECT count(*) FROM transaction_outbox WHERE published_at IS NULL AND attempts > 0");
        register(registry, "balance_projection", "SELECT count(*) FROM balance_projection WHERE delivered_at IS NULL",
                "SELECT count(*) FROM balance_projection WHERE delivered_at IS NULL AND attempts > 0");
    }

    private void register(MeterRegistry registry, String queue, String pendingSql, String retrySql) {
        Gauge.builder("petrosbank.delivery.pending", jdbc, db -> count(db, pendingSql))
                .description("Durable intents not yet acknowledged")
                .tag("queue", queue).register(registry);
        Gauge.builder("petrosbank.delivery.retrying", jdbc, db -> count(db, retrySql))
                .description("Pending durable intents with at least one recorded failed attempt")
                .tag("queue", queue).register(registry);
    }

    private static double count(JdbcTemplate jdbc, String sql) {
        try {
            Long value = jdbc.queryForObject(sql, Long.class);
            return value == null ? Double.NaN : value.doubleValue();
        } catch (DataAccessException failure) {
            // Unknown is not an empty queue. Do not expose SQL errors or payload data in metrics.
            return Double.NaN;
        }
    }
}
