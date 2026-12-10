# Transaction notification outbox

[Documentation index](README.md) | [Transaction consistency](TRANSACTION_CONSISTENCY.md)

Flyway V4 introduces `transaction_outbox`. The monetary service transaction stores the notification intent, money mutation, transaction record and (for public POSTs) idempotency response atomically. The outbox uses a stable UUID string as both event ID and Kafka record key; a unique transaction reference prevents a second notification intent for the same transaction. The payload is serialized once using the existing notification JSON contract. V4 does not synthesize events for historical transactions.

A scheduled worker processes up to ten rows per pass, one independently committed attempt per row, using PostgreSQL `FOR UPDATE SKIP LOCKED` to avoid concurrent relay ownership of a row. It does not lock account balances. The worker waits for the Kafka send acknowledgement before marking a row published. Producer idempotence and `acks=all` are enabled; the development single broker is not highly available. Failed/ambiguous attempts remain pending with capped exponential backoff (1 to 300 seconds; failure counter saturates at 30, retries continue). A crashed worker releases its database row lock; another attempt can resume after the process returns. There is no strict ordering guarantee across events. Each attempt holds an outbox row lock and a database connection while waiting for the broker; the producer's configured metadata and delivery timeouts bound the normal wait.

The guarantee is **at-least-once publication**, conditional on eventual broker/database availability and relay operation. A broker acknowledgement followed by a crash, lost acknowledgement or failed database commit can cause the same event to be published again. Stable event identity supports downstream deduplication but does not guarantee exactly-once email delivery. [Notification inbox](NOTIFICATION_INBOX.md) now deduplicates consumer receipts and persists delivery intents. [Durable account balance projection](BALANCE_PROJECTION.md) uses an independent versioned HTTP relay. Broader user/account notification producer reliability remains separate work. SMTP remains outside the monetary transaction boundary.

`transaction.outbox.enabled` (default true) controls background scheduling; disabling it retains pending events. `transaction.outbox.poll-delay-ms` defaults to 1000. Published rows are retained; retention, access controls for payloads containing customer information, capacity management, poison-event remediation and production alert delivery need a policy before production use. Local backlog/retry gauges and Prometheus alerts are implemented; see [Observability](OBSERVABILITY.md). Avoid logging payloads or credentials when inspecting the outbox.

Disposable-environment diagnostics (read-only):

```sql
SELECT count(*) FROM transaction_outbox WHERE published_at IS NULL;
SELECT count(*) FROM transaction_outbox WHERE published_at IS NOT NULL;
SELECT event_id, attempts, next_attempt_at, published_at FROM transaction_outbox ORDER BY created_at;
```
