package com.backendev.transactionservice.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "transaction.projection.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class BalanceProjectionScheduler {
    private final BalanceProjectionRelay relay;

    @Scheduled(fixedDelayString = "${transaction.projection.poll-delay-ms:1000}")
    public void poll() {
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
            if (!relay.publishNext()) break;
        }
    }
}
