# PetrosBank Microservices

PetrosBank is a Java and Spring Boot banking backend portfolio project that explores microservice boundaries, authentication, account management, transaction processing, event-driven communication, and operational diagnostics.

It is a development and learning project, not a production banking system. The repository is undergoing a staged modernization; implemented features and planned changes are distinguished throughout the documentation.

## Architecture

![PetrosBank system architecture](docs/assets/banking-app-architecture.png)

The API Gateway routes requests to independently developed services. Eureka provides service discovery, PostgreSQL stores service-owned data, and Kafka transports application events. Redis stores active authentication sessions and supports cross-service access-token revocation.

| Component | Port | Responsibility |
|---|---:|---|
| API Gateway | 8080 | Central HTTP entry point and routing |
| User Service | 8081 | Registration, authentication, profiles and refresh tokens |
| Account Service | 8082 | Accounts, limits, statuses and balances |
| Transaction Service | 8083 | Deposits, withdrawals, transfers and history |
| Notification Service | 8084 | Kafka event consumption and notifications |
| Eureka Server | 8761 | Service registration and discovery |

See the [architecture guide](docs/ARCHITECTURE.md) for additional details.

## Key capabilities

- JWT access tokens, refresh tokens, and role-based endpoint protection.
- Database-per-service architecture with REST communication and Kafka events.
- Account lifecycle operations and transaction processing.
- Correlation IDs, structured error responses, request duration logs, and Actuator endpoints.
- Docker Compose development environment and PowerShell diagnostic scripts.

## Technology stack

| Area | Technologies |
|---|---|
| Backend | Java 25 LTS, Spring Boot 4.2.0, Spring Security, Spring Cloud 2026.0.0, Maven |
| Persistence | PostgreSQL 18.7, Spring Data JPA, Hibernate, Flyway |
| Messaging | Apache Kafka 4.4.0 (KRaft), Spring Kafka |
| Infrastructure | Docker Compose, Eureka, Spring Cloud Gateway, Redis 8.12 |
| Testing | JUnit, Mockito, Spring Boot Test, H2, JaCoCo |
| Diagnostics | Spring Boot Actuator, correlation IDs, application logs |

The Maven reactor targets Java 25 and uses a shared Spring Boot parent and Spring Cloud BOM. Integration testing is automated through Maven Failsafe and Testcontainers; full production validation remains outstanding.

## Getting started

For local development, install Git, Docker with Compose, and JDK 25 with Maven (3.10.2 recommended) to build the service JARs.

```powershell
git clone https://github.com/PetrosTam/petrosbank-microservices.git
Set-Location petrosbank-microservices
Copy-Item .env.example .env
```

Set a new local JWT secret and a separate `PETROSBANK_INTERNAL_SECRET` in `.env` (see [Authorization boundaries](docs/AUTHORIZATION.md)), and review the database and mail settings before starting the services. Never commit `.env`.

```powershell
mvn clean package "-DskipTests"
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 300
docker compose ps
```

Gateway: `http://localhost:8080`

Eureka: `http://localhost:8761`

For complete setup instructions and data-preservation cautions, see [Getting started](docs/GETTING_STARTED.md) and [Configuration](docs/CONFIGURATION.md).

## Testing and project status

Run the standard Maven test suite with JDK 25:

```powershell
mvn clean test
```

Commit 72 passed 619 tests (341 standard and 278 integration) locally and GitHub Actions passed. Patch 73A and its test compatibility correction passed 627 tests (346 standard and 281 integration) and 111 local runtime checks. Patch 73B also passed 147 local runtime checks and 16 Prometheus alert assertions. The optional monitoring and distributed tracing stacks are documented in [Observability](docs/OBSERVABILITY.md). The full integration suite uses isolated PostgreSQL Testcontainers databases and Failsafe:

```powershell
mvn -B -ntp clean verify "-DskipITs=false"
python scripts/check-test-reports.py
```

Docker must be running for full verification. See the [testing guide](docs/TESTING.md) for historical results, current test targets, and limitations; new changes require actual execution.

## Documentation

| Guide | Purpose |
|---|---|
| [Documentation index](docs/README.md) | Navigation and current project status |
| [Architecture](docs/ARCHITECTURE.md) | Service boundaries and technology stack |
| [Getting started](docs/GETTING_STARTED.md) | Local setup and lifecycle commands |
| [Configuration](docs/CONFIGURATION.md) | Environment variables and credentials |
| [Database migrations](docs/DATABASE_MIGRATIONS.md) | Versioned schemas and safe database adoption |
| [API reference](docs/API_REFERENCE.md) | Gateway routes and example requests |
| [Authentication](docs/AUTHENTICATION.md) | JWT and refresh-token lifecycle |
| [Observability](docs/OBSERVABILITY.md) | Actuator, tracing, error responses and logs |
| [Testing](docs/TESTING.md) | Test baseline, readiness and smoke scripts |
| [Troubleshooting](docs/TROUBLESHOOTING.md) | Diagnostic workflows |
| [Roadmap](docs/ROADMAP.md) | Implemented improvements and planned work |

The local Compose project is `petrosbank-v2`, with fresh versioned data volumes. Existing legacy databases and Kafka data are not migrated automatically. See [Getting started](docs/GETTING_STARTED.md) before starting the upgraded stack.

## License

Copyright (c) 2026 Petros Tamboutsiaris. See [LICENSE](LICENSE) for the proprietary software notice, including exceptions for applicable law, third-party materials, and previously granted license rights. Earlier versions distributed under MIT retain their previously granted license rights.
