# Observability

[Documentation index](README.md)

Examples are illustrative baseline documentation, not evidence of a new smoke-test run.

### Correlation ID Tracing

The system supports request tracing with:

```http
X-Correlation-ID
```

If the client does not provide a correlation ID, the API Gateway or service creates one automatically.

The same correlation ID is included in:

- Request logs
- Response headers
- Error responses
- Service logs through MDC

Example log:

```text
Gateway request completed. correlationId=petros-test-id, method=GET, path=/api/v1/users/accessAll, status=200, durationMs=23
```

### Request Duration Logging

Each main service logs when a request starts and when it completes.

Example:

```text
Transaction service request received. correlationId=abc-123, method=GET, path=/api/v1/transactions/balance/9999999999
Transaction service request completed. correlationId=abc-123, method=GET, path=/api/v1/transactions/balance/9999999999, status=404, durationMs=237
```

### Actuator Metadata

Each service exposes professional metadata through `/actuator/info`.

Example:

```json
{
  "app": {
    "name": "Transaction Service",
    "version": "1.0.0",
    "description": "Service that processes deposits, withdrawals, transfers, balance checks, and transaction history"
  },
  "technology": {
    "java": 17,
    "framework": "Spring Boot",
    "architecture": "Microservices"
  },
  "domain": {
    "bounded-context": "Transaction Processing",
    "main-responsibilities": "Deposits, withdrawals, transfers, balance lookup, transaction history, and account validation"
  },
  "messaging": {
    "kafka-topic": "transaction-events"
  },
  "build": {
    "artifact": "transaction-service",
    "name": "transaction-service",
    "version": "0.0.1-SNAPSHOT",
    "group": "com.backendev"
  }
}
```

## Observability

### Correlation ID

Send a custom correlation ID:

```powershell
$customCorrelationId = "petros-test-correlation-id"

Invoke-RestMethod `
    -Uri "http://localhost:8080/api/v1/users/accessAll" `
    -Method Get `
    -Headers @{ "X-Correlation-ID" = $customCorrelationId }
```

Check logs:

```bash
docker compose logs --tail 100 api-gateway
docker compose logs --tail 100 user-service
docker compose logs --tail 100 account-service
docker compose logs --tail 100 transaction-service
```

### Clean production-style logs

The services are configured to reduce unnecessary Spring DEBUG logs and focus on application-level request tracing.

## Actuator Endpoints

### API Gateway

```text
http://localhost:8080/actuator/health
http://localhost:8080/actuator/info
```

### User Service

```text
http://localhost:8081/actuator/health
http://localhost:8081/actuator/info
```

### Account Service

```text
http://localhost:8082/actuator/health
http://localhost:8082/actuator/info
```

### Transaction Service

```text
http://localhost:8083/actuator/health
http://localhost:8083/actuator/info
```

### Notification Service

```text
http://localhost:8084/actuator/health
http://localhost:8084/actuator/info
```

PowerShell pretty JSON:

```powershell
Invoke-RestMethod -Uri "http://localhost:8084/actuator/info" -Method Get | ConvertTo-Json -Depth 10
```

## Correlation ID Log Search

A PowerShell utility is included for tracing a request across the microservices by using its correlation ID.

Run the script from the project root:

```powershell
powershell -ExecutionPolicy Bypass `
    -File .\scripts\find-correlation-logs.ps1 `
    -CorrelationId "your-complete-correlation-id"
```

The complete correlation ID must be supplied exactly as it appears in the API response or smoke-test output. Ellipses such as `...` are treated as literal characters and are not wildcards.

Example:

```text
petros-api-smoke-test-ab510a4a-4d38-4a69-b4bc-493e34d98517
```

### Important Logs Mode

By default, the script displays only the most relevant application logs, including:

- Request start and completion
- HTTP method, path, status, and duration
- User registration and login activity
- Refresh-token and logout operations
- Account creation
- Deposits, withdrawals, and transfers
- Insufficient-funds events
- Service-discovery failures
- Token revocation and rejection
- Access-denied and authorization failures
- Warnings, errors, exceptions, and HTTP 5xx responses

Example output:

```text
PetrosBank Microservices - Correlation ID Log Search
====================================================

Correlation ID: petros-api-smoke-test-example
Log tail size: 2000
Mode: Important logs only

[api-gateway]
  Gateway request received. method=POST, path=/api/v1/users/register
  Gateway request completed. method=POST, path=/api/v1/users/register, status=201, durationMs=130

[user-service]
  User service request received. method=POST, path=/api/v1/users/register
  Registration request received for email=smoke-test-example@test.com
  User service request completed. method=POST, path=/api/v1/users/register, status=201, durationMs=124

[account-service]
  Account service request received. method=POST, path=/api/v1/accounts
  Account created for user with user Id 6
  Account service request completed. method=POST, path=/api/v1/accounts, status=201, durationMs=60

[transaction-service]
  No relevant logs found.

[notification-service]
  No relevant logs found.

Search completed. Relevant logs found.
```

A service may display `No relevant logs found` when the traced request flow did not call that service.

### Show All Matching Logs

To display every matching log line, including framework, Kafka, and diagnostic logs, use the `-ShowAll` option:

```powershell
powershell -ExecutionPolicy Bypass `
    -File .\scripts\find-correlation-logs.ps1 `
    -CorrelationId "your-complete-correlation-id" `
    -ShowAll
```

### Log Tail Size

The optional `-Tail` parameter controls how many recent lines are searched in each container.

The default value is `500`:

```powershell
powershell -ExecutionPolicy Bypass `
    -File .\scripts\find-correlation-logs.ps1 `
    -CorrelationId "your-complete-correlation-id" `
    -Tail 2000
```

A larger value can be useful when many logs have been generated since the traced request was executed.

### Docker Validation

Before searching the logs, the script verifies that:

- The Docker CLI is installed and available in `PATH`
- The Docker Engine is running
- The configured containers can be accessed

If Docker Desktop is not running, the script returns a clean error:

```text
Log search failed.
Docker Engine is not available. Start Docker Desktop and try again.
```

If logs cannot be read from one or more containers, the script reports that the displayed results may be incomplete.

### Searched Containers

The script searches the following containers:

- API Gateway
- User Service
- Account Service
- Transaction Service
- Notification Service

### Exit Codes

```text
0 = Matching logs were found
1 = The search completed successfully, but no matching logs were found
2 = Docker or one or more containers could not be accessed
```

These exit codes allow the script to distinguish between an empty search result and a technical failure.

Docker container logs remain available for deeper debugging. The script only provides a filtered view and does not modify or delete the original logs.

### Deeper Debugging

The correlation log-search script provides a filtered view of the request flow. When additional context is required, the complete Docker container logs remain available.

View the latest logs for a specific service:

```powershell
docker compose logs --tail 500 user-service
```

Follow logs in real time while executing a request from another terminal:

```powershell
docker compose logs --follow --tail 100 user-service
```

Search for a correlation ID together with the surrounding log lines:

```powershell
$correlationId = "your-complete-correlation-id"

docker compose logs --tail 2000 user-service 2>&1 |
    Select-String `
        -Pattern ([regex]::Escape($correlationId)) `
        -Context 10,20
```

View warnings, errors, exceptions, and server failures:

```powershell
docker compose logs --tail 2000 user-service 2>&1 |
    Select-String `
        -Pattern "ERROR|WARN|Exception|Caused by|failed|status=5\d{2}"
```

Check the current state of all containers:

```powershell
docker compose ps
```

The log-search script does not modify or delete the original Docker logs.

For a complete diagnostic workflow covering Docker, Spring Boot, Eureka, PostgreSQL, Kafka, and authentication failures, see the [Troubleshooting Guide](TROUBLESHOOTING.md).
