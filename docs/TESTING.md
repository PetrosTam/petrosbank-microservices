# Testing

[Documentation index](README.md)

## Latest recorded verification — Commit 74

Source revision: `da3305282339eed1a0506a11b89ad5019e6b3b5c`. Final local verification on December 10, 2026 used Java 25, Maven 3.10.2, Docker Desktop Linux containers, kind 0.33.0, Kubernetes 1.37.0 and Helm 4.3.2. All Maven tests completed without failures, errors or skips.

| Module | Standard | Integration | Total |
|---|---:|---:|---:|
| User | 74 | 49 | 123 |
| Account | 107 | 71 | 178 |
| Transaction | 137 | 149 | 286 |
| Notification | 27 | 12 | 39 |
| Eureka | 1 | 0 | 1 |
| Gateway | 0 | 0 | 0 |
| Total | 346 | 281 | 627 |

| Additional verification | Passed |
|---|---:|
| Compose runtime | 170/170 |
| Native Kubernetes runtime | 51/51 |
| Helm runtime | 70/70 |
| Kubernetes resilience/observability runtime | 90/90 |
| Python (23 trace, 12 foundation, 12 Helm, 13 observability) | 60/60 |
| Prometheus alert fixture assertions | 16/16 |

The 381 runtime assertions are distinct from Maven tests and configuration gates. The final scenario verified 15 Ready workloads, eight bound PVCs (six original banking claims and two monitoring claims), twelve pod deletions and three scale-to-zero recoveries, a final authoritative and projected balance of 35.50, and no duplicate monetary transactions (two transactions and two reservations). SMTP was intentionally unavailable; Jaeger trace storage was transient.

[GitHub Actions run #6](https://github.com/PetrosTam/petrosbank-microservices/actions/runs/48448968746) completed successfully (15/15 steps). CI ran Maven, report checks, Compose/image build, monitoring, tracing, Kubernetes structure and Helm configuration gates, not the full local runtime suite. The 381-assertion PowerShell orchestrator was external at Commit 74. A repository-native version is now included below. New revisions require their own live verification; the historical results above remain unchanged.

## Repository-native full-stack verification

The [full-stack runner](../scripts/verify-full-stack.ps1) is derived from the successful Commit 74 local verifier, without external patch files, a fixed commit SHA, branch name or commit count. It preserves the Compose (170), native Kubernetes (51), Helm (70) and resilience (90) scenarios. The [runtime assertion inventory](../scripts/runtime-assertions.json) is derived from the successful transcripts; a separate [result checker](../scripts/check_runtime_results.py) requires exactly the expected unique labels and order. A source SHA-256 fingerprint detects changed tracked and non-ignored files during the run, without staging them. This is a reproducibility check, not a signature, a complete security audit or proof that a transcript has not been forged.

### Prerequisites and safety

Use a trusted fresh clone on Windows AMD64, PowerShell 7, Git, Python 3, JDK 25, Docker Desktop Linux containers with cgroup v2 and at least 7 GiB of Docker Engine memory, sufficient disk and network access to Maven repositories, container registries and official tool downloads. The module wrapper resolves Maven 3.10.2; kind 0.33.0, kubectl 1.37.0 and Helm 4.3.2 are obtained in a private versioned cache under `%LOCALAPPDATA%/PetrosBank/tools/verification` with checksum checks. No system PATH or existing kubeconfig is modified. The runner is not a Linux/macOS full-runtime implementation; CI and the Python gates remain usable separately on Linux.

Stop other containers and local services occupying the required loopback ports (3000, 5433–5436, 6379, 8080–8084, 8761, 9090, 9092, 16686). Do not use remote Docker, change context during the run, set datasource/Testcontainers/JVM overrides, point at retained data, run concurrently, or use real credentials. Review local Maven/Testcontainers configuration before starting. The runner uses a new Compose project, random synthetic secrets, then a new isolated kind cluster. It stops its own Compose containers (retaining their volumes for inspection) and deletes its own temporary kind cluster and data; it does not prune existing projects. The local fixed application/agent image tags are refreshed from the verified builds, so do not run concurrently with another workflow using them. Logs can contain synthetic identifiers; inspect and sanitize before sharing. A preflight failure is not a skipped test.

### Run the complete suite

Run from the root of the repository, using a separate PowerShell process. The explicit switch acknowledges the creation and deletion of disposable test resources:

```powershell
pwsh -NoProfile -File ./scripts/verify-full-stack.ps1 -ConfirmDisposableRun
```

The default log directory is a new random subdirectory under `%LOCALAPPDATA%/PetrosBank/runs/`. To store results elsewhere, pass `-LogDirectory` with a path outside the repository that does not yet exist. Keeping logs outside the repository avoids deletion by Maven clean. Use the same command after a failure (new run directory); do not reuse a failed cluster or manually bypass a gate. Review the printed build, Docker, Compose runtime and Kubernetes log paths. The final success message is emitted only after all functional gates, cleanup, source fingerprint and exact 381-label verification pass. The original 627 Maven tests and 16 Prometheus assertions remain required; the new offline tooling tests are additional. See [Resilience](RESILIENCE.md) for recorded failure scenarios. The separate manual Kubernetes tutorial is not itself executed by this suite.

### Documentation and inventory gates

These deterministic checks require Python and Git only (no Docker for structural mode):

```powershell
python -B -m unittest discover -s scripts -p 'test_check_*.py' -v
python -B scripts/check_documentation.py
```

The [documentation gate](../scripts/check_documentation.py) checks the repository's inline Markdown link/image and ATX heading conventions, explicit fence closure, local anchors, six service license references, controller mapping parity and selected README versions against the POM, wrapper and chart. It is not a general Markdown parser, external link checker, secret scanner or semantic API verifier. The checked-in tests include negative fixtures for missing links, wrong anchors, malformed fences, stale routes, inconsistent licensing, invalid inventories and source changes.

For actual Mermaid rendering, use the official versioned, digest-pinned Mermaid CLI container (11.17.0); only diagram source is passed via stdin and no repository mount or container network is provided. Docker may pull the image from the registry. CI and the full runner require this rendering gate:

```powershell
python -B scripts/check_documentation.py --render-mermaid
```

This validates rendering with the selected CLI, not GitHub's exact renderer or visual layout. For offline use, structural mode only inventories the diagrams. CI executes the new documentation and inventory tests plus the renderer, then all existing build/configuration gates. It does not execute the full Windows runtime suite. External links and the standalone tutorial remain separate manual checks.

## Standard tests

Use JDK 25 for the upgraded build. Historical Java 17 results below are retained for comparison:

```powershell
java -version
mvn -version
mvn clean test
```

Close the IDE or disable its concurrent build if generated mapper classes conflict with Maven. Read per-module reports under `target/surefire-reports` and retain logs for comparison.

## Flyway migration tests

Four `FlywayMigrationTest` classes run actual migration resources against isolated H2 databases. They check initial migration, validation, repeat migration (zero pending), required tables and role data, and refusal to baseline a non-empty unmanaged schema. Run the standard reactor with JDK 25. Verify the four PostgreSQL migration histories and Hibernate validation in a fresh Compose project, then restart on the same volumes and rerun API smoke tests. See [Database migrations](DATABASE_MIGRATIONS.md). H2 is not a PostgreSQL compatibility guarantee.

## Integration test safety

Run from the root with Java 25, Maven 3.10.2 (or the existing wrapper), Python 3 and a running Docker Engine:

```powershell
mvn -B -ntp --fail-at-end clean verify "-DskipITs=false"
python scripts/check-test-reports.py
```

If using the existing module Maven Wrapper from the repository root, use `bash user-service/mvnw -B -ntp --fail-at-end clean verify -DskipITs=false` on Linux or `.\user-service\mvnw.cmd -B -ntp --fail-at-end clean verify "-DskipITs=false"` on Windows. There is no root wrapper.

`mvn clean test` runs only the standard suite; `mvn clean verify -DskipITs=true` deliberately omits integration tests. A full verify uses Failsafe for the `*IT` classes. The test report gate requires at least 346 standard tests and 281 integration tests, with no failures, errors or skips. JaCoCo emits separate standard and integration reports; initial coverage percentages are measured, not arbitrary pass thresholds.

User, account and transaction database-backed integration tests inherit `PostgresIntegrationSupport`. Each of those modules' test JVMs creates a unique non-reusable PostgreSQL 18.7 Testcontainers database and password-protected Redis 8.12.2 container, supplies both datasource and Flyway settings dynamically, and verifies the actual database, server version, and Flyway history before test setup deletes rows. JPA slices explicitly retain the PostgreSQL datasource and import Flyway auto-configuration. No Compose database volumes are mounted or reused. Do not disable Testcontainers cleanup or point the tests at retained data. Run without external datasource or Testcontainers image-substitution overrides. Missing Docker is a test failure, not a skipped suite.

The existing Spring-context/database classes and TokenLifecycleIT exercise PostgreSQL and Redis; six mock-only or security-context classes retain their existing Failsafe classification. Kafka publishers and the transaction controller's Feign client are mocked at the outbound boundary, so these tests do not establish live Kafka or cross-service delivery. Account and transaction MockMvc tests send signed JWTs through the application filters with an ephemeral test key. The account suite now uses production method security. The signed JWT fixtures establish temporary active session markers in the isolated Redis container. User-controller login exercises the real authentication and refresh-token path.

GitHub Actions runs on the project branch and pull requests, verifies the full reactor, gates test reports, builds all six application images, and uploads test/coverage reports. It does not publish images or deploy. A green local run does not establish that the GitHub-hosted run has passed. Reports may contain synthetic test data; never upload development or production secrets.

## Runtime diagnostic scripts

The commands in this section target the base Compose stack and synthetic data. Use the dedicated cluster context for Kubernetes and the internal management listeners for observability overlays.

The following instructions were moved from the earlier project README. Example output is illustrative. Run these commands from the repository root against an intentional local development environment, not production. API smoke tests can create or modify application data; use disposable accounts and databases. Commit 67 passed seven API smoke tests on the upgraded local stack; rerun after schema changes.

## Local Health Check Script

A PowerShell health-check script checks the six application health endpoints of the base Compose stack. It does not verify end-to-end banking behavior. The optional observability overlays move management to internal port 9091; the host-port script is not suitable for those overlays or Kubernetes.

Run the script from the project root:

```powershell
pwsh -NoProfile `
    -File .\scripts\health-check.ps1
```

The script checks the following Spring Boot Actuator health endpoints:

| Service | Health Endpoint |
|---|---|
| API Gateway | `http://localhost:8080/actuator/health` |
| User Service | `http://localhost:8081/actuator/health` |
| Account Service | `http://localhost:8082/actuator/health` |
| Transaction Service | `http://localhost:8083/actuator/health` |
| Notification Service | `http://localhost:8084/actuator/health` |
| Eureka Server | `http://localhost:8761/actuator/health` |

### Round-Based Retry Handling

The script uses round-based retries.

During each attempt, it checks all services that are still unavailable. Services that become healthy are removed from subsequent retry rounds.

This is more efficient than exhausting all retries for one service before checking the next service, and it gives the complete microservices environment enough time to recover during a Docker cold start.

Default retry policy:

```text
6 total attempts per service
1 initial attempt and 5 retries
Retry delays: 5s, 10s, 15s, 15s, 15s
Maximum retry delay: 15s
```

A live countdown spinner is displayed while the script waits for the next retry round.

Example cold-start recovery output (abbreviated):

```text
PetrosBank Microservices - Local Health Check
=============================================

Retry policy: 6 total attempts per service (1 initial attempt + 5 retries; delays: 5s, 10s, 15s, 15s, 15s).

Attempt 5/6
-----------

[UP]     API Gateway
[FAILED] User Service
[FAILED] Account Service
[FAILED] Transaction Service
[UP]     Notification Service
[UP]     Eureka Server

3/6 services recovered; retrying 3 unhealthy services...
```

Example successful output:

```text
PetrosBank Microservices - Local Health Check
=============================================

Retry policy: 6 total attempts per service (1 initial attempt + 5 retries; delays: 5s, 10s, 15s, 15s, 15s).

Attempt 1/6
-----------

[UP]     API Gateway
[UP]     User Service
[UP]     Account Service
[UP]     Transaction Service
[UP]     Notification Service
[UP]     Eureka Server

All services are healthy.
```

### Health check exit codes

```text
0 = All services are healthy
1 = One or more services remain unhealthy
```

The exit codes allow the script to be used in local automation and future CI/CD pipelines.

### Health check configuration

The default retry and timeout values can be overridden through command-line parameters:

```powershell
pwsh -NoProfile `
    -File .\scripts\health-check.ps1 `
    -MaxAttempts 4 `
    -InitialDelaySeconds 3 `
    -MaxDelaySeconds 10 `
    -RequestTimeoutSeconds 5
```

This script is useful after starting Docker Desktop or Docker Compose to confirm that the complete local microservices environment is available.

## API Smoke Test Script

A PowerShell API smoke-test script is included to verify that the main application flow works end-to-end through the API Gateway.

Run the script from the project root:

```powershell
pwsh -NoProfile `
    -File .\scripts\api-smoke-test.ps1
```

The script generates a unique test user and uses one correlation ID throughout the complete execution. Its seven checks do not include monetary transactions or the full 381-assertion suite.

### Component Readiness Check

Before running the API flow, the script verifies that the following required components respond with an `UP` health status:

| Component | Health Endpoint |
|---|---|
| API Gateway | `http://localhost:8080/actuator/health` |
| User Service | `http://localhost:8081/actuator/health` |
| Account Service | `http://localhost:8082/actuator/health` |
| Eureka Server | `http://localhost:8761/actuator/health` |

The component checks use round-based retries. Components that become ready are removed from later retry attempts.

Default component-readiness policy:

```text
6 total attempts
1 initial attempt and 5 retries
Retry delays: 5s, 10s, 15s, 15s, 15s
Maximum retry delay: 15s
```

### Gateway Route Readiness Check

A healthy API Gateway does not necessarily mean that Eureka service discovery and downstream routing are already ready.

After the component checks pass, the script verifies that the API Gateway can successfully route a real request to the User Service:

```http
GET /api/v1/users/accessAll
```

Default Gateway route-readiness policy:

```text
5 total attempts
1 initial attempt and 4 retries
Retry delays: 3s, 6s, 10s, 10s
Maximum retry delay: 10s
```

This prevents temporary Eureka registration or API Gateway discovery delays from causing an immediate HTTP `503 Service Unavailable` failure.

### End-to-End API Flow

After component and route readiness are confirmed, the script tests the following flow:

| Step | What It Tests |
|---|---|
| 1 | Public endpoint through the API Gateway |
| 2 | User registration |
| 3 | Login and access-token and refresh-token issuance |
| 4 | Access-token refresh |
| 5 | Account creation through the API Gateway |
| 6 | Logout and refresh-token revocation |
| 7 | Rejection of the revoked refresh token with HTTP 401 |

### Transient Request Handling

Temporary failures are retried only for requests that are safe to repeat.

The script recognises the following failures as transient:

```text
HTTP 502 Bad Gateway
HTTP 503 Service Unavailable
HTTP 504 Gateway Timeout
Connection or transport failures
```

Default transient-request policy:

```text
3 total attempts
1 initial attempt and 2 retries
Retry delays: 2s, 4s
```

Non-idempotent resource-creation operations, specifically user registration and account creation, are not automatically retried. This avoids duplicate resources if a request succeeds but its response is lost.

Refresh is also not automatically retried: successful rotation consumes the old credential, and replay revokes the family. Logout is not automatically retried.

### Correlation ID

A unique correlation ID is generated for every smoke-test execution and sent with the Gateway route-readiness request and all end-to-end API requests.

Example:

```text
Correlation ID: petros-api-smoke-test-4327316d-7b71-463c-8cbd-3ae97c4585bf
```

The correlation ID can be used with the log-search script to locate the related request flow across the API Gateway and downstream services.

### Example Successful Output (Abbreviated)

```text
PetrosBank Microservices - API Smoke Test
=========================================

Component readiness check
-------------------------

Attempt 1/6
-----------

[UP]     API Gateway
[UP]     User Service
[UP]     Account Service
[UP]     Eureka Server

All required components are ready.

Gateway route readiness check
-----------------------------

Attempt 1/5
-----------

[UP]     API Gateway -> User Service route

Gateway routing is ready.

[1/7] Testing public gateway endpoint...
[OK] Public endpoint response: This endpoint can be accessed by all the users!

[2/7] Registering test user...
[OK] Registered user: smoke-test-example@test.com

[3/7] Logging in...
[OK] Login successful. Access token and refresh token received.

[4/7] Refreshing access token...
[OK] Refresh token flow works.

[5/7] Creating account through API Gateway...
[OK] Account created successfully.
Account Number: 1508912413

[6/7] Logging out and revoking refresh token...
[OK] Logout successful. Refresh token revoked.

[7/7] Verifying revoked refresh token is rejected...
[OK] Revoked refresh token correctly rejected with HTTP 401.

API smoke test completed successfully.
```

### API smoke exit codes

```text
0 = Complete smoke test passed
1 = Readiness check or API test failed
```

The exit codes allow the script to be used in local automation and future CI/CD pipelines.

### API smoke configuration

The API Gateway base URL, retry policies, and request timeout can be overridden through command-line parameters:

```powershell
pwsh -NoProfile `
    -File .\scripts\api-smoke-test.ps1 `
    -BaseUrl "http://localhost:8080" `
    -ReadinessMaxAttempts 6 `
    -RouteReadinessMaxAttempts 5 `
    -TransientRequestMaxAttempts 3 `
    -RequestTimeoutSeconds 10
```

This script is useful after starting the Docker Compose environment to confirm that component readiness, Eureka service discovery, API Gateway routing, authentication, token refresh, account creation, logout, and refresh-token revocation work end-to-end.

Authorization regression checks cover server-controlled registration roles, actual production method security, trusted-service credential checks, account number consistency, owner-only transaction reads and restricted Actuator access. See [Authorization boundaries](AUTHORIZATION.md).

Idempotency regression tests cover required/invalid/duplicate headers, replay of the original response, conflicting payloads, per-customer isolation, concurrent duplicate requests, rollback and retry, and PostgreSQL V2 to V3 migration. The full-stack verification must use distinct keys for distinct requests, the original key for a replay, and check the number of committed transaction and idempotency rows.

### Transaction notification outbox

`TransactionOutboxIT` uses the isolated PostgreSQL database and controlled Kafka transport to verify atomic persistence, rollback, duplicate protection, retry with stable event identity, capped backoff, competing relay workers and V3-to-V4 migration. The scheduling loop is disabled in integration fixtures; the real relay is invoked explicitly. `TransactionEventPublisherTest` verifies Kafka key and failure propagation. A separate disposable full-stack outage/restart test is needed to verify the real Kafka transport and scheduler.

### Notification inbox

`NotificationInboxIT` uses real PostgreSQL and Spring transaction proxies with controlled SMTP to verify atomic receipt, rollback, concurrent duplicate handling, conflicting payload rejection, SMTP retries, competing delivery workers and V1-to-V2 migration. The disposable full-stack verifier checks actual Kafka replay, restart, durable pending email and malformed-event dead-letter publication with SMTP intentionally unavailable.

### Durable balance projection

`BalanceProjectionIT` uses real PostgreSQL and the Spring transaction boundary to verify coalescing, idempotent replay, rollback, retry, capped backoff, stale success/failure fencing, nonblocking monetary progress during a remote call, and V4-to-V5 migration. `BalanceProjectionReceiverIT` tests real competing Account Service transactions, version ordering, conflicting payload rejection, frozen account reconciliation and V1-to-V2 migration. Additional MockMvc cases verify the exact service-only endpoint and ensure the legacy endpoint cannot bypass versioning. The disposable full-stack verifier also repeats the 72B Kafka/SMTP failure tests, accumulates pending balance snapshots with the projection scheduler intentionally disabled, then enables it during a real Account Service outage and verifies convergence after restarting the services. No retained development volumes are used.


### Monitoring configuration checks (73B)

CI checks the optional three-file Compose configuration, runs `promtool check config` and `promtool test rules` with the pinned Prometheus image, and validates both Grafana dashboard manifests. The six rule fixture scenarios are separate from the 627 Maven tests. The local monitoring smoke verifier retains the 73A.1 regressions and checks live scrape targets, provisioned dashboards and firing/resolved alerts during disposable failure simulations. See [Observability](OBSERVABILITY.md).

### Distributed tracing checks (73C)

The Java test-count gate remains 627 (346 standard and 281 integration), since this patch changes configuration and external verification only. The six Prometheus fixtures (16 assertions) and dashboard gate remain in place. Twenty-three offline Python tests validate trace identity, parent ancestry, Kafka topic selection, the Jaeger v3 query contract, OTLP JSON normalization and rejection of invalid fixtures; they are counted separately from Maven. CI validates the agent and tracing overlay but does not execute the full local tracing smoke. The full disposable verifier extends the 147 existing runtime checks with Jaeger readiness, private OTLP ports, read-only agent mounts, trace relationships across Gateway/Feign and Kafka, log correlation, and continued business availability during a trace-backend interruption. See [Observability](OBSERVABILITY.md).


## Kubernetes foundation (74A)

The Commit 73 baseline passed 627 Maven tests, 170 Compose runtime checks, 23 Python trace tests and 16 Prometheus alert assertions. The Kubernetes foundation does not change Java source or existing Compose configurations. CI adds a standard-library structural manifest gate and 12 offline regression tests. The local 74A verifier passed all 170 Commit 73 Compose checks and 51 isolated native Kubernetes assertions, with strict API-server validation and fresh deployment smoke tests. That historical 74A run alone did not verify Helm or pod recovery; the later 74B and 74C.1 runs did. None establishes production resilience. See [Kubernetes](KUBERNETES.md).

## Helm chart validation (74B)

The 12 new `test_check_helm.py` offline reference/comparator tests supplement the 12 native Kubernetes and 23 trace tests (47 Python tests total). `check_helm.py --helm <verified executable>` performs bundle parity, strict lint, six profile renders, a multi-parameter override render, five negative schema cases, and package/render parity. These are separate from Maven's 627 tests and the 16 Prometheus alert fixture assertions. CI executes the chart gate using a publisher-checksummed Helm 4.3.2 binary. Local full-stack verification preserves the 170 Compose and 51 native Kubernetes assertions and adds a fresh Helm deployment, financial smoke, upgrade/rollback and uninstall checks (70 new Helm assertions, 291 runtime checks passed in total). See [Kubernetes](KUBERNETES.md).

## Kubernetes observability and resilience (74C)

The 74B local run passed all 291 runtime assertions (170 Compose, 51 native Kubernetes, 70 Helm), 627 Maven tests, 47 Python tests and 16 Prometheus alert fixture assertions. The optional 74C profile adds 13 standard-library Python tests (60 total), real Helm lint/render/package parity for the enabled profile and additional invalid-values cases. CI validates configuration, not the live cluster. The local verifier retains the prior checks and exercises actual pod UID replacement, retained claims and financial records after Helm reinstall, database and Redis session recovery, Kafka outage and durable recovery, Account Service scrape alert/recovery, monitoring PVC recovery and connected OTLP traces. See [Kubernetes](KUBERNETES.md#observability-and-resilience-74c). The corrected 74C.1 run passed all 90 new checks (381 total) before Commit 74 was published. The original 74C failed the agent-image non-root read/hash gate; 74C.1 explicitly hardened permissions and passed that gate and all runtime checks.

## Historical baseline (Java 17)

The reference source revision is `569e4f595ab9c231ac600169fe5a6dd830e4b2d7`. On December 8, 2026, a clean standard test run using Java 17 passed 276 tests. The later collected Surefire XML reports contained 268 passing standard tests; the eight-test count discrepancy remains to be reconciled with a fresh clean run.

The separate H2 integration run using Java 17 and Maven 3.10.2 reported:

| Module | Total | Passed | Failures | Errors |
|---|---:|---:|---:|---:|
| User Service | 39 | 22 | 1 | 16 |
| Account Service | 56 | 53 | 3 | 0 |
| Transaction Service | 100 | 92 | 8 | 0 |
| Total | 195 | 167 | 12 | 16 |

No integration tests were reported skipped. This is a failing baseline, not a passing integration build. The run deliberately used in-memory H2 databases, a temporary JWT secret, and an unavailable Kafka endpoint; it did not validate real PostgreSQL, Kafka, Redis or end-to-end Docker behavior. Known findings include missing role fixtures, authentication claim setup, event naming, timestamp ordering, and exception-message expectations. These findings belonged to the historical failing baseline; later migration and integration remediation superseded it. The old CI workflow was not evidence of a passing build on the current default branch.

## Historical Java 25 migration validation

The migration changes the dependency platform and JSON implementation. Run the entire reactor from the root with JDK 25 and retain fresh Surefire reports. Standard test counts, executable JAR packaging, and dependency resolution must be verified before treating the migration as successful. The integration baseline above is historical; it does not establish compatibility of the new stack. Commit 68 subsequently passed 287 standard tests and two seven-check smoke runs against fresh PostgreSQL 18.7 databases, including restart validation. Commit 69 subsequently passed 287 standard and 195 integration tests on Windows and GitHub Actions (Linux).
