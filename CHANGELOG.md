# Changelog

This milestone history describes changes in the development branch, not semantic-versioned releases. The original modernization is complete at Commit 74. See [Roadmap](docs/ROADMAP.md) and [Testing](docs/TESTING.md) for verification scope.

## Unreleased documentation maintenance

- Synchronized root and six service READMEs, API routes, configuration, licensing references and recorded verification results (75A).
- Added current diagrams, architecture decision records, security reporting guidance, Helm documentation and local deployment tutorials (75B).
- Add the repository-native full runtime runner, exact ordered assertion inventory, permanent documentation quality gate, Mermaid rendering and CI tooling tests (75C). Local full-stack execution and publication remain separate verification gates.

## Commit 74 - December 10, 2026

- Native Kubernetes foundation, Helm chart 0.2.0, staged install, upgrade, rollback and uninstall/reinstall with retained claims.
- Optional Prometheus, Grafana and OpenTelemetry/Jaeger profile; non-root agent image permission hardening and real workload replacement scenarios.
- Local verification: 627 Maven tests, 381 runtime assertions, 60 Python tests and 16 Prometheus alert fixture assertions. [CI run 6](https://github.com/PetrosTam/petrosbank-microservices/actions/runs/48448968746) passed separately.

## Commits 65-73 - earlier modernization

| Commit | Milestone |
|---|---|
| 73 | Metrics, monitoring, dashboards, alert rules and distributed tracing |
| 72 | Transactional outbox, durable notification inbox and versioned balance projection |
| 71 | Atomic money operations, pessimistic locking and HTTP idempotency |
| 70 | Authentication, authorization, refresh rotation and Redis active sessions |
| 69 | CI/CD and isolated PostgreSQL integration testing |
| 68 | Flyway migrations |
| 67 | PostgreSQL, Kafka KRaft, Redis and Docker modernization |
| 66 | Java 25, Maven reactor, Spring Boot and Spring Cloud modernization |
| 65 | Documentation and proprietary license notice, preserving previously granted rights |

See the [repository license](LICENSE).
