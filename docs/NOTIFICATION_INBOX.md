# Reliable notification consumption

[Documentation index](README.md) | [Transaction outbox](TRANSACTIONAL_OUTBOX.md)

Notification V2 adds `notification_inbox`. The Kafka listener validates the payload and requires a stable nonblank event ID. The service uses PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` to reserve the receipt in `processed_events` and inserts the serialized email intent in the same transaction. The listener returns only after commit; auto-commit is disabled and record acknowledgement is explicit. Concurrent deliveries of the same identity share one receipt and one intent. Identical replay returns without enqueuing; reuse of a new-format identity with different content is rejected. Historical V1 receipts are preserved as deduplication markers, but their missing payload and delivery outcome cannot be reconstructed; no retrospective mail is generated.

Malformed or permanently invalid input is forwarded to the source topic's `.DLT` (same partition where available) with broker acknowledgement required. Transient processing errors retry with a two-second fixed backoff without a finite retry cap. A DLT failure must not silently acknowledge the source record. This intentionally prioritizes durability over partition progress during a database outage. The development broker auto-creates topics; production must provision matching DLTs, restrict access, monitor backlog and define redrive/retention. DLT payloads may contain personal data. Kafka/framework logging and access policies require production review.

A separate scheduled worker claims one due inbox row with `FOR UPDATE SKIP LOCKED`, sends email, and marks SMTP acceptance only after the send returns normally. Mail exceptions propagate from the mail adapter and are persisted as retry state; capped exponential backoff runs from 1 to 300 seconds with a saturating counter of 30 and continued retries. The worker holds a database connection and a row lock during SMTP; configured connection/read/write timeouts reduce ordinary blocking. A batch processes at most ten rows. Scheduling can be disabled with `notification.delivery.enabled=false`, retaining pending intents.

The guarantee is unique durable receipt and delivery intent per event identity, with at-least-once SMTP attempts conditional on eventual recovery. SMTP acceptance does not prove recipient delivery. A crash or uncertain SMTP outcome before the database commit may resend an email; exactly-once external delivery is not guaranteed. There is no strict ordering guarantee or automatic poison-email retirement. Payload retention, encryption/access control, retry monitoring, alerting and remediation must be addressed before production use. User/account producers still lack transactional outboxes.

Read-only diagnostics:

```sql
SELECT count(*) FROM notification_inbox WHERE delivered_at IS NULL;
SELECT count(*) FROM notification_inbox WHERE delivered_at IS NOT NULL;
SELECT event_id, attempts, next_attempt_at, delivered_at FROM notification_inbox;
```
