package com.backendev.notificationservice.consumer;

/** Permanent input error: quarantine in the Kafka dead-letter topic. */
public class InvalidNotificationEventException extends RuntimeException {
    public InvalidNotificationEventException(String message) {
        super(message);
    }
}
