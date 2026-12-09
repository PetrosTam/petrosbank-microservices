package com.backendev.transactionservice.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "transaction.outbox.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class TransactionOutboxScheduler {
    private final TransactionOutboxRelay relay;

    @Scheduled(fixedDelayString = "${transaction.outbox.poll-delay-ms:1000}")
    public void poll() {
        // Bound each pass; a failed event is rescheduled instead of spinning.
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
            if (!relay.publishNext()) break;
        }
    }
}
