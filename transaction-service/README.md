# Transaction Service

[Project overview](../README.md) · [Documentation index](../docs/README.md)

Transaction Service owns authoritative balances, transaction history, idempotency reservations, durable monetary notification intents and balance projection intent in its PostgreSQL database. Feign uses Account Service to validate ownership and account status, not to read the authoritative balance.

Application port: `8083` (local development).

## Monetary operations and reliability

- Deposits, withdrawals and transfers commit money and associated records atomically. PostgreSQL pessimistic locks and deterministic account-number ordering serialize mutations.
- Every monetary POST requires exactly one `Idempotency-Key`. Matching replay returns the original response with 201; a conflicting request returns 409. A failed operation does not consume a completed key.
- Transactional Outbox publication and versioned balance projection occur asynchronously; Kafka or projection failures leave durable work to retry.
- Customer reads validate ownership and account status. The account mirror can lag; no full double-entry ledger or production settlement guarantee is claimed.

Customer namespace: `/api/v1/transactions`. See [all transaction routes](../docs/API_REFERENCE.md#transaction-routes), [Transaction consistency](../docs/TRANSACTION_CONSISTENCY.md), [Transactional outbox](../docs/TRANSACTIONAL_OUTBOX.md) and [Balance projection](../docs/BALANCE_PROJECTION.md). Direct Swagger UI: `http://localhost:8083/swagger-ui/index.html`. Flyway V1–V5 manage the transaction schema.

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl transaction-service -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
