# PetrosBank documentation

[Back to project overview](../README.md)

These guides describe the Commit 74 Java 25 / Spring Boot 4.2 development baseline. The original modernization roadmap is complete. Recorded results are identified by revision; examples are illustrative, not new runtime evidence.

| Guide | Contents |
|---|---|
| [Architecture](ARCHITECTURE.md) | Overview, service responsibilities, technology stack |
| [Getting started](GETTING_STARTED.md) | Local setup, starting and stopping the stack |
| [Configuration](CONFIGURATION.md) | Environment variables and local secrets |
| [Database migrations](DATABASE_MIGRATIONS.md) | Flyway schemas, validation and safe adoption |
| [API reference](API_REFERENCE.md) | Routes and example workflow |
| [Authentication](AUTHENTICATION.md) | Registration, login, refresh and logout |
| [Authorization boundaries](AUTHORIZATION.md) | Roles, ownership, internal service credential and management endpoints |
| [Transaction consistency](TRANSACTION_CONSISTENCY.md) | Atomic mutations, locking and projection limitations |
| [Durable balance projection](BALANCE_PROJECTION.md) | Atomic latest-balance intent, version fencing and recovery |
| [Transactional outbox](TRANSACTIONAL_OUTBOX.md) | Atomic notification intents, Kafka relay and recovery limits |
| [Notification inbox](NOTIFICATION_INBOX.md) | Durable receipt, deduplication and SMTP retry |
| [Observability](OBSERVABILITY.md) | Actuator, correlation IDs, structured errors and log search |
| [Kubernetes](KUBERNETES.md) | Local kind foundation, Helm packaging, security and verification |
| [Testing](TESTING.md) | Test baseline, full-stack runner, documentation gate and diagnostic smoke tests |
| [Troubleshooting](TROUBLESHOOTING.md) | Existing diagnostic playbook |
| [Roadmap](ROADMAP.md) and [Changelog](../CHANGELOG.md) | Completed milestones and revision history |
| [Architecture decisions](adr/README.md) | Retrospective design decisions and trade-offs |
| [Local Kubernetes tutorial](LOCAL_KUBERNETES_TUTORIAL.md) | Isolated deployment from a fresh clone |
| [Helm chart guide](../helm/petrosbank/README.md) | Profiles, values and release lifecycle |
| [Resilience](RESILIENCE.md) | Recorded failure scenarios and recovery boundaries |
| [Security policy](../SECURITY.md) | Security scope and responsible reporting |

## Service READMEs

- [API Gateway](../api-gateway/README.md)
- [User Service](../user-service/README.md)
- [Account Service](../account-service/README.md)
- [Transaction Service](../transaction-service/README.md)
- [Notification Service](../notification-service/README.md)
- [Eureka Server](../eureka-server/README.md)

The previous MIT license can be found in the repository history at commit `569e4f595ab9c231ac600169fe5a6dd830e4b2d7`. The [current license notice](../LICENSE) does not revoke rights already granted under that license.
