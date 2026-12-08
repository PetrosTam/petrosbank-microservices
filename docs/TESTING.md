# Testing

[Documentation index](README.md)

## Recorded baseline

The reference source revision is `569e4f595ab9c231ac600169fe5a6dd830e4b2d7`. On December 8, 2026, a clean standard test run using Java 17 passed 276 tests. The later collected Surefire XML reports contained 268 passing standard tests; the eight-test count discrepancy remains to be reconciled with a fresh clean run.

The separate H2 integration run using Java 17 and Maven 3.10.2 reported:

| Module | Total | Passed | Failures | Errors |
|---|---:|---:|---:|---:|
| User Service | 39 | 22 | 1 | 16 |
| Account Service | 56 | 53 | 3 | 0 |
| Transaction Service | 100 | 92 | 8 | 0 |
| Total | 195 | 167 | 12 | 16 |

No integration tests were reported skipped. This is a failing baseline, not a passing integration build. The run deliberately used in-memory H2 databases, a temporary JWT secret, and an unavailable Kafka endpoint; it did not validate real PostgreSQL, Kafka, Redis or end-to-end Docker behavior. Known findings include missing role fixtures, authentication claim setup, event naming, timestamp ordering, and exception-message expectations. These findings require further investigation and remediation. The CI workflow is not evidence of a passing build on the current default branch.

## Java 25 migration validation

The migration changes the dependency platform and JSON implementation. Run the entire reactor from the root with JDK 25 and retain fresh Surefire reports. Standard test counts, executable JAR packaging, and dependency resolution must be verified before treating the migration as successful. The integration baseline above is historical; it does not establish compatibility of the new stack. CI branch coverage and isolated integration testing remain separate work.

## Standard tests

Use JDK 25 for the upgraded build. Historical Java 17 results above are retained for comparison:

```powershell
java -version
mvn -version
mvn clean test
```

Close the IDE or disable its concurrent build if generated mapper classes conflict with Maven. Read per-module reports under `target/surefire-reports` and retain logs for comparison.

## Flyway migration tests

Four `FlywayMigrationTest` classes run actual migration resources against isolated H2 databases. They check initial migration, validation, repeat migration (zero pending), required tables and role data, and refusal to baseline a non-empty unmanaged schema. Run the standard reactor with JDK 25. Verify the four PostgreSQL migration histories and Hibernate validation in a fresh Compose project, then restart on the same volumes and rerun API smoke tests. See [Database migrations](DATABASE_MIGRATIONS.md). H2 is not a PostgreSQL compatibility guarantee.

## Integration test safety

Some existing tests clear database tables during setup. Do not run them against a database containing data you want to keep. A disposable test environment with explicitly isolated databases, controlled credentials and messaging dependencies is required. H2 is useful for a preliminary baseline but does not replace PostgreSQL integration tests. A repeatable Testcontainers-based setup and reliable test fixtures are planned.

## Runtime diagnostic scripts

The following instructions were moved from the earlier project README. Example output is illustrative. Run these commands from the repository root against an intentional local development environment, not production. API smoke tests can create or modify application data; use disposable accounts and databases. Commit 67 passed seven API smoke tests on the upgraded local stack; rerun after schema changes.

## Local Health Check Script

A PowerShell health-check script is included to verify that all core services are running locally and ready to receive requests.

Run the script from the project root:

```powershell
powershell -ExecutionPolicy Bypass `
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

### Exit Codes

```text
0 = All services are healthy
1 = One or more services remain unhealthy
```

The exit codes allow the script to be used in local automation and future CI/CD pipelines.

### Custom Configuration

The default retry and timeout values can be overridden through command-line parameters:

```powershell
powershell -ExecutionPolicy Bypass `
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
powershell -ExecutionPolicy Bypass `
    -File .\scripts\api-smoke-test.ps1
```

The script generates a unique test user and uses one correlation ID throughout the complete execution.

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

Logout is also not automatically retried because the first request may already have revoked the refresh token even if its response was not received.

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

### Exit Codes

```text
0 = Complete smoke test passed
1 = Readiness check or API test failed
```

The exit codes allow the script to be used in local automation and future CI/CD pipelines.

### Custom Configuration

The API Gateway base URL, retry policies, and request timeout can be overridden through command-line parameters:

```powershell
powershell -ExecutionPolicy Bypass `
    -File .\scripts\api-smoke-test.ps1 `
    -BaseUrl "http://localhost:8080" `
    -ReadinessMaxAttempts 6 `
    -RouteReadinessMaxAttempts 5 `
    -TransientRequestMaxAttempts 3 `
    -RequestTimeoutSeconds 10
```

This script is useful after starting the Docker Compose environment to confirm that component readiness, Eureka service discovery, API Gateway routing, authentication, token refresh, account creation, logout, and refresh-token revocation work end-to-end.
