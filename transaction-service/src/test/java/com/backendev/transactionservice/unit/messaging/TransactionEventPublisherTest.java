package com.backendev.transactionservice.unit.messaging;

import com.backendev.transactionservice.messaging.TransactionEventPublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionEventPublisherTest {
    @Mock private KafkaTemplate<String, String> kafka;

    @Test void sendsStableEventIdAsKafkaKeyAndWaitsForAcknowledgement() throws Exception {
        when(kafka.send("topic", "id", "payload")).thenReturn(CompletableFuture.completedFuture(null));
        new TransactionEventPublisher(kafka).publish("topic", "id", "payload");
        verify(kafka).send("topic", "id", "payload");
    }

    @Test void asynchronousFailurePropagatesToRelay() {
        when(kafka.send("topic", "id", "payload")).thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new IllegalStateException("broker unavailable")));
        assertThatThrownBy(() -> new TransactionEventPublisher(kafka).publish("topic", "id", "payload"))
                .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test void synchronousFailurePropagatesToRelay() {
        when(kafka.send("topic", "id", "payload")).thenThrow(new IllegalStateException("metadata unavailable"));
        assertThatThrownBy(() -> new TransactionEventPublisher(kafka).publish("topic", "id", "payload"))
                .isInstanceOf(IllegalStateException.class);
    }
}
