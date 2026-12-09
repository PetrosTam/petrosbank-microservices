package com.backendev.transactionservice.messaging;

import com.backendev.transactionservice.dto.NotificationEvent;
import com.backendev.transactionservice.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** A durable intent, never a network call, in the same transaction as the money. */
@Component
public class TransactionOutbox {
    private final JdbcTemplate jdbc;
    private final TransactionRepository transactions;
    private final JsonMapper json;
    private final String topic;

    public TransactionOutbox(JdbcTemplate jdbc, TransactionRepository transactions, JsonMapper json,
                             @Value("${transaction.topic}") String topic) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.topic = topic;
    }

    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void enqueue(String transactionId, NotificationEvent event) {
        // Flush the referenced JPA row before inserting through the shared JDBC connection.
        transactions.flush();
        int inserted = jdbc.update("""
                INSERT INTO transaction_outbox (event_id, transaction_id, topic, payload)
                VALUES (?, ?, ?, ?)
                """, event.getEventId(), transactionId, topic, json.writeValueAsString(event));
        if (inserted != 1) throw new IllegalStateException("Outbox insertion failed");
    }
}
