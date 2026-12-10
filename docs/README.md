# PetrosBank documentation

[Back to project overview](../README.md)

These guides describe the Java 25 / Spring Boot 4.2 build configuration and retain historical baseline results. Example responses and historical logs are illustrative; they are not results of a new runtime verification.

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
| [Testing](TESTING.md) | Test baseline, health checks and smoke tests |
| [Troubleshooting](TROUBLESHOOTING.md) | Existing diagnostic playbook |
| [Roadmap](ROADMAP.md) | Implemented features and pending modernization |

The previous MIT license can be found in the repository history at commit `569e4f595ab9c231ac600169fe5a6dd830e4b2d7`. The [current license notice](../LICENSE) does not revoke rights already granted under that license.
