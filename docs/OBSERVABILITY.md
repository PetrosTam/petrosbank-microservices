# Observability

[Documentation index](README.md)

Examples are illustrative baseline documentation, not evidence of a new smoke-test run.

## Correlation ID tracing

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

## Request duration logging

Each main service logs when a request starts and when it completes.

Example:

```text
Transaction service request received. correlationId=abc-123, method=GET, path=/api/v1/transactions/balance/9999999999
Transaction service request completed. correlationId=abc-123, method=GET, path=/api/v1/transactions/balance/9999999999, status=404, durationMs=237
```

## Management endpoints

The default local stack exposes only `/actuator/health`; health details are hidden. The opt-in overlay moves health and `/actuator/prometheus` to port 9091 inside each application container without publishing that port. `/actuator/info`, `/actuator/env`, `/actuator/metrics`, and other management endpoints remain unavailable. See [Authorization boundaries](AUTHORIZATION.md).

## Metrics instrumentation (73A)

All six services use the Boot-managed Micrometer Prometheus registry. Standard meters include JVM, process and HTTP observations where available. Application names are common tags. The two delivery services also expose these durable gauges:

| Prometheus metric | Meaning |
|---|---|
| `petrosbank_delivery_pending` | Rows not yet acknowledged (pending, including retries) |
| `petrosbank_delivery_retrying` | Pending rows with `attempts > 0` |

The `queue` label is one of `transaction_outbox`, `balance_projection`, `notification_inbox`. A gauge reads committed database state when scraped; delivered retained rows are excluded. This does not count every attempt, guarantee email delivery, or measure end-to-end lag. Database failures produce NaN (unknown), not a misleading zero. No custom customer identifiers, account numbers, event IDs, balances or payloads are exported. Counts use database queries per scrape; choose a moderate scrape interval and monitor database cost. A production deployment needs query/pool time budgets, restricted monitoring network access and authenticated/encrypted scraping.

Opt in from the repository root (same twelve containers, no Prometheus server yet):

```powershell
docker compose -f docker-compose.yml -f docker-compose.observability.yml up -d --build --wait
docker compose -f docker-compose.yml -f docker-compose.observability.yml exec -T api-gateway curl -fsS http://transaction-service:9091/actuator/prometheus
```

The management listener is reachable to peers on the local Compose network, not published to the host or routed via Gateway. Do not use this configuration on an untrusted network. No production authentication or TLS is introduced in 73A. For this opt-in stack use `docker compose ps` or `docker compose exec` for health checks; the existing host-port health and API smoke scripts are for the default stack. The metrics-only overlay remains available independently of the monitoring stack.

## Monitoring stack (73B)

After building the six application JARs (`mvn -B -ntp clean verify -DskipITs=false` from the root with Docker running, or the equivalent module-wrapper command in [Testing](TESTING.md)), set a unique strong `GRAFANA_ADMIN_PASSWORD` in the ignored `.env` file or process environment. Never commit credentials. Start the optional fourteen-container stack:

```powershell
docker compose -f docker-compose.yml -f docker-compose.observability.yml -f docker-compose.monitoring.yml up -d --build --wait
```

Prometheus is available at http://127.0.0.1:9090 and Grafana at http://127.0.0.1:3000 (login `admin` with the configured initial password). Existing Grafana data volumes retain their credentials; changing the environment variable does not reset an initialized database. Both host ports bind to loopback; the trusted local Compose network is not an authenticated or TLS-protected monitoring boundary. Never expose these ports publicly. Prometheus uses a pinned 3.13.6 distroless image digest; Grafana uses version 13.4.0. Named volumes retain Prometheus history and Grafana state across restarts. Prometheus retention is limited to 7 days or 1 GB of blocks (not a hard total disk quota).

Prometheus scrapes six application endpoints every 15 seconds, with a 10-second timeout, plus itself. Static target labels identify applications even when a scrape fails. Grafana provisions a Prometheus data source and two version-controlled dashboards (service overview, durable delivery). Mean HTTP latency is not p95; missing metrics and NaN must not be interpreted as zero. The dashboard does not claim Kafka broker consumer lag or infrastructure exporter coverage.

Prometheus evaluates five local rules: failed application scrape (30s), delivery retrying (30s), persistent pending backlog (2m), unknown/NaN delivery gauge (30s) and missing expected delivery gauge (1m). Thresholds are development defaults, not production SLOs. Inspect `/alerts` in Prometheus. No Alertmanager or email/Slack/pager notification routing is configured. A Prometheus outage itself requires external monitoring in production.

Validate configuration, fixtures and dashboard manifest before deployment:

```powershell
docker compose -f docker-compose.yml -f docker-compose.observability.yml -f docker-compose.monitoring.yml run --rm --no-deps --entrypoint /bin/promtool prometheus check config /etc/petrosbank/prometheus.yml
docker compose -f docker-compose.yml -f docker-compose.observability.yml -f docker-compose.monitoring.yml run --rm --no-deps --entrypoint /bin/promtool -w /etc/petrosbank prometheus test rules alerts.test.yml
python scripts/check-monitoring-dashboards.py
```

To stop this stack use the same three Compose files with `stop`. Do not remove volumes unless intentional. The base stack and metrics-only overlay do not require Grafana credentials or start the monitoring containers.

## Operational examples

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

In the default stack (without the observability overlay), health endpoints remain available on localhost ports 8080, 8081, 8082, 8083, 8084 and 8761. For example:

```powershell
Invoke-RestMethod -Uri "http://localhost:8084/actuator/health" -Method Get
```

Only health status is exposed in the default stack, not component details or other management endpoints.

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

## Distributed tracing (73C)

The fourth, opt-in `docker-compose.tracing.yml` overlay attaches the OpenTelemetry Java agent (2.33.1) to the six existing JVMs at startup. It does not modify payment logic, Spring transaction boundaries, Kafka payloads, or database migrations. W3C `traceparent`/`tracestate` propagation is enabled; baggage is not propagated by the configured propagator. Jaeger 2.23.0 receives OTLP HTTP/protobuf directly from the agent. Micrometer/Prometheus continues to own metrics; agent metrics and log export are disabled. The six console log patterns retain the correlation ID and include active `traceId` and `spanId`, or `N/A` without an active agent context. Correlation IDs and trace IDs serve different purposes and are not assumed equal.

### Start the local stack

From the repository root, after building the application jars (`bash user-service/mvnw -B -ntp clean verify -DskipITs=false` on Linux, `.\user-service\mvnw.cmd -B -ntp clean verify "-DskipITs=false"` on Windows), resolve the agent **after** Maven clean. Use Maven's strict repository checksum option; the JAR is not committed to Git. The agent checker validates the archive and entry point and prints its SHA-256 for audit. This is version pinning, not independent publisher signature or digest pinning. Jaeger is version-pinned as well.

```bash
bash user-service/mvnw -N -B -ntp -C org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy -Dartifact=io.opentelemetry.javaagent:opentelemetry-javaagent:2.33.1:jar -DoutputDirectory="$PWD/target/tracing"
python3 scripts/check-tracing-agent.py
export GRAFANA_ADMIN_PASSWORD='<strong-local-password>'
# Other required application variables must already be configured as in .env.example.
docker compose -f docker-compose.yml -f docker-compose.observability.yml -f docker-compose.monitoring.yml -f docker-compose.tracing.yml up -d --build --wait
```

On Windows PowerShell, run the same Maven goal using `.\user-service\mvnw.cmd` and quote `"-DoutputDirectory=$($PWD.Path)/target/tracing"`. The read-only bind mount deliberately fails if the JAR is absent; download it again after `clean`. Do not replace the file while instrumented JVMs are running. Stop the stack with the same four Compose files and `stop`. Use `http://127.0.0.1:16686` to inspect traces. The OTLP port is internal to the Compose network. The Jaeger image has no Docker healthcheck in this overlay; confirm its query API readiness separately with `python scripts/check_traces.py ready`.

### Trace semantics and limitations

- HTTP: a read-only balance request can traverse Gateway -> Transaction Service -> Account Service. A sampled W3C trace should include the related client/server spans, with actual parent ancestry. The smoke verifier requires these relationships for the exact injected test trace ID, not only service names.
- Kafka: a synchronous account creation publishes an account event; the single-record Notification Service consumer should share its producer's trace under the configured non-experimental receive-telemetry behavior. The smoke verifier also checks producer-to-consumer ancestry for the transaction outbox relay's first delivered event after Kafka recovery. Both check Kafka topic and span kind.
- Durable boundaries: the transaction outbox persists a business event, not an OpenTelemetry context. Its scheduled relay runs in a separate trace from the original HTTP request. The SMTP delivery worker and balance projection scheduler likewise start separate operations; there is no claim of one uninterrupted transaction-to-email trace. Persisted context or explicit span links across those boundaries would require a separately designed change.
- The local sampler records all roots and respects upstream sampling decisions. Bounded exporter buffers and a finite timeout make tracing best effort, not a financial audit trail. The application must continue to serve a read-only request during a Jaeger outage; spans may be dropped and are not transactionally durable. Jaeger all-in-one has transient memory storage and may lose traces on restart; unlike Prometheus and Grafana, no persistent Jaeger volume is configured.
- The loopback UI/query port is unauthenticated, and peer containers can reach the OTLP receiver. Keep this stack local and trusted. Headers are not opted into HTTP capture; JDBC and Redis instrumentation are disabled to limit data exposure. Automatically generated spans and exception text may still include sensitive URL paths, query values, identifiers or other attributes. Use synthetic data only. Do not expose Jaeger publicly or use it for production banking/customer data. Production needs authenticated and encrypted transport, attribute allowlists/redaction, access controls, retention limits, sampling and resource budgets, and durable storage. Incoming trace IDs are untrusted metadata, never authorization or idempotency credentials.
- The smoke checker uses the stable Jaeger v3 HTTP query API (`/api/v3/services`, `/api/v3/traces/{traceId}`, `/api/v3/traces`). The former service-list and trace-search endpoints were removed upstream (Jaeger PR #9260). v3 returns OTLP JSON; the checker groups resource/scope spans by trace ID, preserves parent references and same-trace Kafka links, and queries with explicit UTC time bounds. No-match trace searches return HTTP 404; readiness requires a successful services response. Revalidate when upgrading Jaeger.

### Validation

Run `python -B -m unittest discover -s scripts -p 'test_check_traces.py'` for offline trace-checker fixtures. CI downloads and inspects the agent, runs these fixtures, validates the four-file Compose model and pulls the version-pinned Jaeger image. The disposable Windows verifier separately exercises real OTLP delivery, HTTP/Feign ancestry, Kafka ancestry, trace/log correlation and Jaeger outage/recovery, while preserving the previous monitoring and banking checks. These are development smoke checks, not load or production certification.

## Kubernetes deployment

The optional Helm observability profile reuses the Compose alert rules, dashboards and tracing settings with Kubernetes-local service DNS, separate monitoring claims and a locally imported versioned agent image. See [Kubernetes observability and resilience](KUBERNETES.md#observability-and-resilience-74c) for installation, recovery tests and security limitations. Compose remains independently supported. The 74C.1 local run verified all six application scrape targets, live alert activation/clearance, actual monitoring pod replacement with retained data, connected HTTP/Kafka traces and Jaeger recovery. Jaeger remains in-memory. See [Testing](TESTING.md); this is a recorded development result, not production certification.
