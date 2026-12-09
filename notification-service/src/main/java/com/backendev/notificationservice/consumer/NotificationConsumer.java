package com.backendev.notificationservice.consumer;

import com.backendev.notificationservice.dto.NotificationEvent;
import com.backendev.notificationservice.service.NotificationService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class NotificationConsumer {
    private final NotificationService notificationService;
    private final JsonMapper objectMapper;

    @KafkaListener(topics = "${notification.topics.user-events}", groupId = "${spring.kafka.consumer.group-id}")
    public void consumeUserEvent(String message) { processEvent(message); }

    @KafkaListener(topics = "${notification.topics.account-events}", groupId = "${spring.kafka.consumer.group-id}")
    public void consumeAccountEvent(String message) { processEvent(message); }

    @KafkaListener(topics = "${notification.topics.transaction-events}", groupId = "${spring.kafka.consumer.group-id}")
    public void consumeTransactionEvent(String message) { processEvent(message); }

    private void processEvent(String message) {
        if (message == null || message.length() > 65536) {
            throw new InvalidNotificationEventException("Missing or oversized notification payload");
        }
        NotificationEvent event;
        try {
            event = objectMapper.readValue(message, NotificationEvent.class);
        } catch (JacksonException invalid) {
            // Do not log raw customer data or include it in the exception message.
            throw new InvalidNotificationEventException("Invalid notification JSON");
        }
        notificationService.processNotification(event);
    }
}
