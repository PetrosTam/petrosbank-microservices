# Roadmap

[Documentation index](README.md)

This roadmap records existing capabilities and planned work. Planned features are not represented as implemented or verified.

## Modernization priorities

1. Consolidate documentation and licensing without changing runtime behavior.
2. Consolidate the Maven build and migrate to Java 25 / Spring Boot 4.2 / Spring Cloud 2026.0; verify compilation, standard tests and runtime compatibility.
3. Modernize Docker infrastructure, PostgreSQL, Kafka (KRaft) and Redis; preserve existing data using an explicit migration strategy when needed.
4. Adopt versioned Flyway schema and reference-data migrations.
5. Repair integration fixtures, expand isolated infrastructure tests, and fix CI coverage and branch triggers.
6. Harden authentication, authorization, token revocation and secret handling.
7. Improve transaction consistency, concurrency and HTTP request idempotency.
8. Reliable messaging and transactional outbox, consumer inbox and durable balance projection.
9. Expand observability and operational verification.
10. Kubernetes and Helm deployment support.

Exact dependency versions and migration choices must be verified when implementing each phase. Redis-backed active-session revocation was verified in the prior security modernization. Commit 73 completed the local Compose observability milestone. Phase 10 native Kubernetes foundation (74A) passed local deployment verification; Helm packaging (74B) passed local deployment, upgrade, rollback and uninstall verification. The optional Kubernetes observability and resilience profile (74C) is implemented pending full runtime verification.

## Previously documented improvements

This project was extended and improved with the following backend engineering upgrades:

- Added API Gateway with Eureka-based routing
- Added refresh token authentication flow
- Added logout by refresh token revocation
- Fixed transaction history to include both incoming and outgoing transactions
- Improved account limit error handling with proper `409 CONFLICT`
- Added correlation ID propagation through API Gateway and services
- Added correlation ID to structured error responses
- Added timestamp, request path, and correlation ID to error responses
- Added request completion logging with HTTP status and duration
- Added clean production-style logging levels
- Added custom log patterns with service name and correlation ID
- Added Actuator health/info metadata for all services
- Added notification service actuator support
- Disabled mail health check for local development dummy SMTP credentials
- Added build metadata to notification service

## Additional future improvements

Possible future improvements:

- Centralized logging with ELK or OpenSearch
- Durable trace storage and external alert delivery
- More complete API documentation collection
- Integration tests for gateway-based flows
- Password reset flow
- Email verification flow
- CI/CD pipeline hardening
- Multi-node Kubernetes availability, network isolation and production secret management
- Centralized configuration with Spring Cloud Config

Phase 10 progress: 74A native Kubernetes foundation passed local verification (627 Maven, 170 Compose + 51 Kubernetes runtime, 35 Python and 16 Prometheus alert assertions). 74B passed 291 runtime and 47 Python checks in total. 74C implements optional Kubernetes observability and resilience verification; full local verification and publication remain pending.
