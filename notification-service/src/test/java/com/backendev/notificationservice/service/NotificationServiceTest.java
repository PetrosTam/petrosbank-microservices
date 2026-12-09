package com.backendev.notificationservice.service;

import com.backendev.notificationservice.consumer.InvalidNotificationEventException;
import com.backendev.notificationservice.dto.NotificationEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {
    @Mock private JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();
    private NotificationService service;
    private NotificationEvent event;

    @BeforeEach void setUp() {
        service = new NotificationService(jdbc, json);
        event = NotificationEvent.builder().eventId("EVT-001").eventType("USER_REGISTERED")
                .userId("USR-001").email("jane@example.invalid").subject("Welcome").message("Created").build();
    }

    private void claimNew() {
        when(jdbc.update(contains("INSERT INTO processed_events"), eq(event.getEventId()), eq(event.getEventType()))).thenReturn(1);
    }
    private void insertSucceeds() {
        when(jdbc.update(contains("INSERT INTO notification_inbox"), eq(event.getEventId()), eq(json.writeValueAsString(event)))).thenReturn(1);
    }
    private void existing(List<String> payloads) {
        when(jdbc.query(eq("SELECT payload FROM notification_inbox WHERE event_id = ?"),
                org.mockito.ArgumentMatchers.<RowMapper<String>>any(), eq(event.getEventId()))).thenReturn(payloads);
    }

    @Test void newEventClaimsIdentityAndPersistsPayload() {
        claimNew(); insertSucceeds();
        service.processNotification(event);
        var order = inOrder(jdbc);
        order.verify(jdbc).update(contains("INSERT INTO processed_events"), eq("EVT-001"), eq("USER_REGISTERED"));
        order.verify(jdbc).update(contains("INSERT INTO notification_inbox"), eq("EVT-001"), eq(json.writeValueAsString(event)));
    }
    @Test void duplicateDoesNotEnqueueAgain() {
        existing(List.of(json.writeValueAsString(event)));
        service.processNotification(event);
        verify(jdbc, never()).update(contains("INSERT INTO notification_inbox"), anyString(), anyString());
    }
    @Test void conflictingPayloadIsRejected() {
        var original = json.writeValueAsString(event);
        event.setMessage("different"); existing(List.of(original));
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(event));
    }
    @Test void legacyReceiptDoesNotRecreateEmail() {
        existing(List.of()); service.processNotification(event);
        verify(jdbc, never()).update(contains("INSERT INTO notification_inbox"), anyString(), anyString());
    }
    @Test void nullEventIsRejected() {
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(null));
        verifyNoInteractions(jdbc);
    }
    @Test void nullIdentityIsRejected() {
        event.setEventId(null);
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(event));
        verifyNoInteractions(jdbc);
    }
    @Test void blankIdentityIsRejected() {
        event.setEventId("  ");
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(event));
        verifyNoInteractions(jdbc);
    }
    @Test void oversizedIdentityIsRejected() {
        event.setEventId("x".repeat(256));
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(event));
        verifyNoInteractions(jdbc);
    }
    @Test void missingRecipientIsRejected() {
        event.setEmail(null);
        assertThrows(InvalidNotificationEventException.class, () -> service.processNotification(event));
        verifyNoInteractions(jdbc);
    }
    @Test void failedInboxInsertionPropagates() {
        claimNew();
        assertThrows(IllegalStateException.class, () -> service.processNotification(event));
    }
    @Test void databaseFailurePropagatesToKafka() {
        when(jdbc.update(contains("INSERT INTO processed_events"), eq(event.getEventId()), eq(event.getEventType())))
                .thenThrow(new IllegalStateException("Database unavailable"));
        assertThrows(IllegalStateException.class, () -> service.processNotification(event));
    }
}
