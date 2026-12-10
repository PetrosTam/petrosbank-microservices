# Notification Service

[Project overview](../README.md) · [Documentation index](../docs/README.md)

Notification Service consumes user, account and transaction events from Kafka and owns durable event receipts and email delivery intents in its PostgreSQL database.

Application port: `8084` (local development).

## Delivery semantics

The consumer atomically reserves event identity and creates one durable inbox intent. Identical replay is deduplicated; conflicting or malformed events are quarantined using the source topic's `.DLT`. Transient processing errors retry. A separate scheduled worker performs SMTP delivery attempts with durable retries; successful SMTP acceptance does not prove recipient delivery and ambiguous outcomes may resend email. Flyway V1–V2 manage the schema.

No customer API is routed to this service. Use [Notification inbox](../docs/NOTIFICATION_INBOX.md), [Transactional outbox](../docs/TRANSACTIONAL_OUTBOX.md) and [Observability](../docs/OBSERVABILITY.md). The verified development setup intentionally uses unavailable SMTP; actual email delivery was not verified.

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl notification-service -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
