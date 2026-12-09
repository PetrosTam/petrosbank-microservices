package com.backendev.notificationservice.monitoring;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DeliveryQueueMetricsTest {
    @Test void databaseFailureIsUnknownRatherThanZero() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class)))
                .thenThrow(new DataAccessResourceFailureException("offline"));
        var registry = new SimpleMeterRegistry();
        try {
            new DeliveryQueueMetrics(jdbc).bindTo(registry);
            assertEquals(2, registry.getMeters().size());
            registry.getMeters().forEach(meter -> {
                assertTrue(Double.isNaN(registry.get(meter.getId().getName())
                        .tags(meter.getId().getTags()).gauge().value()));
                assertEquals(1, meter.getId().getTags().size());
            });
        } finally {
            registry.close();
        }
    }
}
