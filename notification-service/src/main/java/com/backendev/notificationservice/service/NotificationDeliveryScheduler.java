package com.backendev.notificationservice.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "notification.delivery.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class NotificationDeliveryScheduler {
    private final NotificationDeliveryWorker worker;

    @Scheduled(fixedDelayString = "${notification.delivery.poll-delay-ms:1000}")
    public void poll() {
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
            if (!worker.deliverNext()) break;
        }
    }
}
