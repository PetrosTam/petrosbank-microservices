# Roadmap

[Documentation index](README.md)

## Completed modernization roadmap

The original eleven milestones (development baseline plus Phases 1–10) were completed and published by December 10, 2026. The final implementation baseline is Commit 74 (`da3305282339eed1a0506a11b89ad5019e6b3b5c`). The local runtime results and [GitHub Actions run #6](https://github.com/PetrosTam/petrosbank-microservices/actions/runs/48448968746) are recorded in [Testing](TESTING.md).

| Phase | Commit | Completed milestone |
|---|---:|---|
| 0 | — | Development environment and reference baseline |
| 1 | 65 | Consolidated documentation and proprietary license notice |
| 2 | 66 | Java 25, Maven reactor, Spring Boot and Spring Cloud modernization |
| 3 | 67 | PostgreSQL, Kafka KRaft, Redis and Docker infrastructure |
| 4 | 68 | Flyway versioned migrations |
| 5 | 69 | CI/CD and isolated PostgreSQL integration tests |
| 6 | 70 | Authentication, authorization and Redis-backed session revocation |
| 7 | 71 | Atomic money mutations, concurrency and idempotency |
| 8 | 72 | Transactional outbox, notification inbox and durable balance projection |
| 9 | 73 | Metrics, dashboards, alert rules and distributed tracing |
| 10 | 74 | Native Kubernetes, Helm, observability and resilience verification |

Phase 10 included native foundation (74A), Helm release lifecycle (74B), Kubernetes observability/resilience (74C), and non-root agent image permission hardening (74C.1). The final run passed 627 Maven tests, 381 runtime assertions, 60 Python tests and 16 Prometheus alert fixture assertions. CI passed independently; it did not run the full live Kubernetes suite.

## Documentation maintenance

The subsequent documentation modernization synchronizes the guides with the verified Commit 74 baseline. Current [architecture diagrams](ARCHITECTURE.md), [decision records](adr/README.md) and the [local deployment tutorial](LOCAL_KUBERNETES_TUTORIAL.md) extend the documentation without changing the banking implementation. Repository-native full runtime verification remains separate work until independently verified.

## Additional future improvements

- Multi-node/multi-replica availability, PostgreSQL replication/backup/restore and multi-broker Kafka.
- Full accounting ledger, account lifecycle reconciliation, capacity and retention policies.
- Production network isolation, TLS/service identity, managed secret rotation and security review.
- Dedicated Gateway Java tests, higher coverage and extensive load/stress testing.
- Centralized logging, durable trace storage and external alert delivery.
- Password reset, email verification, and real SMTP delivery verification.

These are possible future improvements, not completed features or prerequisites for the already completed development roadmap.
