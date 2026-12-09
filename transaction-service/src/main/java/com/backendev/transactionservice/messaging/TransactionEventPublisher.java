package com.backendev.transactionservice.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/** Broker acknowledgement is required before the relay may mark an event published. */
@Component
@RequiredArgsConstructor
public class TransactionEventPublisher {
    private final KafkaTemplate<String, String> kafkaTemplate;

    public void publish(String topic, String eventId, String payload)
            throws InterruptedException, ExecutionException, TimeoutException {
        kafkaTemplate.send(topic, eventId, payload).get(10, TimeUnit.SECONDS);
    }
}
