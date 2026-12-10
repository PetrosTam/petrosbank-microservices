# PetrosBank Microservices

[![PetrosBank CI](https://github.com/PetrosTam/petrosbank-microservices/actions/workflows/ci-cd.yml/badge.svg?branch=petros-enterprise-upgrade&event=push)](https://github.com/PetrosTam/petrosbank-microservices/actions/workflows/ci-cd.yml)

PetrosBank is a Java and Spring Boot banking backend portfolio project exploring microservice boundaries, authentication, account management, atomic monetary operations, reliable messaging and operational diagnostics. The original modernization roadmap is complete as of Commit 74. This is a local development and learning system, **not a production banking or accounting platform**.

## Architecture

The API Gateway routes customer requests through Eureka service discovery. Four business services own separate PostgreSQL databases. Redis provides authenticated session state; Kafka carries application events. Transaction Service owns the authoritative monetary balances; Account Service maintains a versioned, eventually consistent mirror. An atomic transactional outbox and a durable notification inbox support recovery without claiming exactly-once external delivery.

| Component | Local application port | Responsibility |
|---|---:|---|
| [API Gateway](api-gateway/README.md) | 8080 | HTTP routing and correlation IDs |
| [User Service](user-service/README.md) | 8081 | Registration, authentication and profiles |
| [Account Service](account-service/README.md) | 8082 | Accounts, ownership, status and projected balances |
| [Transaction Service](transaction-service/README.md) | 8083 | Deposits, withdrawals, transfers and authoritative balances |
| [Notification Service](notification-service/README.md) | 8084 | Kafka receipt, durable inbox and SMTP retries |
| [Eureka Server](eureka-server/README.md) | 8761 | Registration and discovery |

```mermaid
flowchart LR
    C[API client] --> G[API Gateway]
    G --> U[User Service]
    G --> A[Account Service]
    G --> T[Transaction Service]
    U --> UD[(User DB)]
    A --> AD[(Account DB)]
    T --> TD[(Transaction DB)]
    U --> R[(Redis sessions)]
    A --> R
    T --> R
    T -->|Feign validation and versioned projection| A
    U -->|Direct events| K[Kafka KRaft]
    A -->|Direct events| K
    T -->|Outbox relay| K
    K --> N[Notification Service]
    N --> ND[(Notification DB)]
    N -->|Inbox worker| S[SMTP]
    G -. discovery .-> E[Eureka]
    T -. discovery .-> E
```

Solid arrows show representative request, persistence and delivery paths; dotted arrows show service discovery (all five Eureka clients register). The outbox and projection intents live in Transaction DB; the notification inbox lives in Notification DB. Monitoring and deployment details, including the historical topology, are in [Architecture](docs/ARCHITECTURE.md).

## Key capabilities

- JWT access tokens, rotating hashed refresh tokens, Redis-backed revocation and ownership checks.
- Atomic monetary mutations, PostgreSQL pessimistic locking, deterministic lock order and HTTP idempotency.
- Transactional outbox, deduplicated notification inbox, Kafka retry/DLT handling and version-fenced balance projections.
- Correlation IDs, private management listeners, Prometheus metrics/alerts, Grafana dashboards and connected OpenTelemetry/Jaeger traces.
- Local Compose, native Kubernetes and Helm deployments, including verified pod recovery and persistent storage reuse.

## Technology stack

| Area | Technologies |
|---|---|
| Backend | Java 25, Spring Boot 4.2.0, Spring Cloud 2026.0.0, Spring Security, Maven 3.10.2 |
| Persistence | PostgreSQL 18.7, Redis 8.12.2-alpine, Spring Data JPA, Hibernate, Flyway |
| Messaging | Apache Kafka 4.4.0 (KRaft), Spring Kafka |
| Service communication | Spring Cloud Gateway, Eureka, OpenFeign, REST |
| Deployment | Docker Compose, kind 0.33.0, Kubernetes 1.37.0, Helm 4.3.2 (chart 0.2.0) |
| Observability | Actuator, Micrometer, Prometheus 3.13.6, Grafana 13.4.0, OpenTelemetry agent 2.33.1, Jaeger 2.23.0 |
| Verification | JUnit, Mockito, H2 test fixtures, PostgreSQL/Redis Testcontainers, JaCoCo, Python, PowerShell, GitHub Actions |

Versions describe the verified development baseline; they are not a claim that every dependency is the latest security-patched release.

## Getting started

Install Git, Docker with Compose, JDK 25 and Maven (3.10.2 recommended). Use PowerShell 7 and Python 3 for the documented verification commands. Clone the project branch; run all commands from the repository root.

```powershell
git clone --branch petros-enterprise-upgrade https://github.com/PetrosTam/petrosbank-microservices.git
Set-Location petrosbank-microservices
```

Follow [Getting started](docs/GETTING_STARTED.md) to create `.env` safely. Set independent `JWT_SECRET`, `PETROSBANK_INTERNAL_SECRET` and `REDIS_PASSWORD`, plus nonempty `DB_USER` and `DB_PASS`. For local synthetic tests set SMTP to `127.0.0.1:1`. See [Configuration](docs/CONFIGURATION.md) for precise formats. Never commit credentials or reuse legacy volumes.

```powershell
mvn clean package "-DskipTests"
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 300
docker compose ps
```

Gateway: `http://localhost:8080`. Eureka: `http://localhost:8761`. These are loopback development interfaces. Start with the [API reference](docs/API_REFERENCE.md) and [authentication flow](docs/AUTHENTICATION.md). For a clean base Compose stack with synthetic data, see the [API smoke script](docs/TESTING.md#api-smoke-test-script).

## Deployment options

- Base Docker Compose: 12 containers. Optional monitoring/tracing overlays add Prometheus, Grafana and Jaeger.
- Native Kubernetes: 12 single-replica workloads, six PVCs, isolated kind cluster.
- Helm: chart 0.2.0 with 31 default namespaced resources or 45 with observability, 15 Ready workloads and eight PVCs in the verified full profile.

See the [local Kubernetes tutorial](docs/LOCAL_KUBERNETES_TUTORIAL.md), [Helm chart guide](helm/petrosbank/README.md), [Kubernetes and Helm](docs/KUBERNETES.md) and [Observability](docs/OBSERVABILITY.md) for setup and limitations. The base Compose project is `petrosbank-v2`; legacy databases and Kafka data are not migrated automatically.

## Testing and verified results

Recorded results for Commit 74 (`da3305282339eed1a0506a11b89ad5019e6b3b5c`), verified on December 10, 2026:

| Verification layer | Passed |
|---|---:|
| Maven standard tests | 346/346 |
| Maven integration tests | 281/281 |
| Compose runtime assertions | 170/170 |
| Native Kubernetes runtime assertions | 51/51 |
| Helm runtime assertions | 70/70 |
| Kubernetes resilience assertions | 90/90 |
| Python tests | 60/60 |
| Prometheus alert fixture assertions | 16/16 |

The local run passed 627 Maven tests and 381 runtime assertions. [GitHub Actions run #6](https://github.com/PetrosTam/petrosbank-microservices/actions/runs/48448968746) separately passed the hosted build, test and configuration gates; it did not deploy a full Kubernetes cluster. These are historical results, not a guarantee of success for later revisions. The full runtime orchestrator was an external development artifact at Commit 74. The documentation modernization now includes a [repository-native full-stack runner](scripts/verify-full-stack.ps1) derived from that suite. Its first independent live run is a separate verification gate.

```powershell
mvn -B -ntp clean verify "-DskipITs=false"
python scripts/check-test-reports.py
python -B -m unittest discover -s scripts -p 'test_check_*.py'
```

Docker must be running for full Maven verification. For the complete disposable Windows AMD64 runtime suite, first read [full-stack verification](docs/TESTING.md#repository-native-full-stack-verification). The [documentation gate](scripts/check_documentation.py) is independently runnable without Docker in structural mode.

## Documentation

| Guide | Purpose |
|---|---|
| [Documentation index](docs/README.md) | All guides and service READMEs |
| [Getting started](docs/GETTING_STARTED.md) | Setup and safe lifecycle |
| [Configuration](docs/CONFIGURATION.md) | Environment and credentials |
| [Architecture](docs/ARCHITECTURE.md) | Responsibilities and data ownership |
| [API reference](docs/API_REFERENCE.md) | Routes, authorization and request contracts |
| [Authentication](docs/AUTHENTICATION.md) and [Authorization](docs/AUTHORIZATION.md) | Security boundaries |
| [Transaction consistency](docs/TRANSACTION_CONSISTENCY.md) | Atomicity, locking and idempotency |
| [Transactional outbox](docs/TRANSACTIONAL_OUTBOX.md), [Notification inbox](docs/NOTIFICATION_INBOX.md) and [Balance projection](docs/BALANCE_PROJECTION.md) | Delivery and recovery semantics |
| [Database migrations](docs/DATABASE_MIGRATIONS.md) | Versioned schemas and adoption |
| [Testing](docs/TESTING.md), [Troubleshooting](docs/TROUBLESHOOTING.md) | Verification and diagnostics |
| [Observability](docs/OBSERVABILITY.md), [Kubernetes](docs/KUBERNETES.md) | Monitoring, tracing and orchestration |
| [Roadmap](docs/ROADMAP.md) and [Changelog](CHANGELOG.md) | Completed milestones and revision history |
| [Architecture decisions](docs/adr/README.md) | Trade-offs and design rationale |
| [Resilience](docs/RESILIENCE.md) | Verified failure scenarios and recovery boundaries |
| [Security policy](SECURITY.md) | Responsible reporting and development-only security scope |

## Known limitations

Single-node/single-replica deployments, no full double-entry ledger, no multi-node failover or disaster recovery certification, no production network isolation/mTLS or managed secret system, no durable Jaeger storage or external Alertmanager, no real SMTP delivery verification and no extensive load/stress testing. The Gateway has runtime routing checks but no dedicated Java test suite. See the relevant guides before changing configuration.

## License

Copyright (c) 2026 Petros Tamboutsiaris. See [LICENSE](LICENSE) for the proprietary software notice, including exceptions for applicable law, third-party materials and previously granted license rights. Earlier versions distributed under MIT retain their previously granted license rights.
