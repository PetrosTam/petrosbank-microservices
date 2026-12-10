# Account Service

[Project overview](../README.md) · [Documentation index](../docs/README.md)

Account Service owns account metadata, customer ownership, statuses, account limits and versioned projected balances in its PostgreSQL database. Transaction Service, not Account Service, owns authoritative monetary balances.

Application port: `8082` (local development).

## Security and API

- Customer account reads are owner-scoped; account freezing and deletion require ADMIN.
- Transfer validation and the legacy balance update use a customer JWT and separate internal service credential. The exact internal projection PUT uses the service credential alone, is not routed by Gateway and requires a positive projectionVersion.
- The versioned projection ignores older snapshots, accepts equal-version identical values, and rejects conflicting equal versions. This is an eventually consistent mirror.
- Account notification producers still publish directly; account deletion/reuse and independently restored balances require separate reconciliation policy.

Customer namespace: `/api/v1/accounts`. See [all account routes](../docs/API_REFERENCE.md#account-routes), [internal projection route](../docs/API_REFERENCE.md#internal-projection-route), [Authorization](../docs/AUTHORIZATION.md) and [Balance projection](../docs/BALANCE_PROJECTION.md). Direct Swagger UI: `http://localhost:8082/swagger-ui/index.html`. Flyway V1–V2 manage the account schema.

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl account-service -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
