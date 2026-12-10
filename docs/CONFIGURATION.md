# Configuration

[Documentation index](README.md)

## Compose input variables

Copy `.env.example` to `.env` only if no local file exists. Compose interpolates the following inputs; application environment variables are a different layer. Never commit `.env` or print resolved configuration containing secrets. Use `docker compose config --quiet` to validate without printing it.

| Input | Requirement or default |
|---|---|
| `JWT_SECRET` | Required; Base64 of at least 32 independent random bytes |
| `PETROSBANK_INTERNAL_SECRET` | Required; Base64 of exactly 32 independent random bytes (44 characters) |
| `REDIS_PASSWORD` | Required; independent strong random password |
| `DB_USER` / `DB_PASS` | Required nonempty values; example defaults are development-only |
| `JWT_ACCESS_TOKEN_EXPIRATION_MS` | Default 900000 (valid range 1000–900000) |
| `REDIS_IMAGE` | Default `redis:8.12.2-alpine` |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | Development dummy defaults; real SMTP needs separate configuration |
| `MAIL_HOST` / `MAIL_PORT` | Defaults `smtp.gmail.com` / `587`; use `127.0.0.1` / `1` for isolated tests |
| `TRANSACTION_PROJECTION_ENABLED` | Default `true`; disable only for controlled tests/maintenance |
| `GRAFANA_ADMIN_PASSWORD` | Required only when monitoring overlay is enabled |

## Local secret generation

Use PowerShell 7 and a fresh file. The following example writes synthetic credentials directly to a new `.env` instead of displaying them. It refuses to overwrite an existing file. Run from the repository root; the example is for a fresh development database only.

```powershell
if (Test-Path -LiteralPath .env) { throw 'Existing .env: inspect and edit manually.' }
$jwt = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(64))
$internal = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$redis = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$db = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
@"
JWT_SECRET=$jwt
PETROSBANK_INTERNAL_SECRET=$internal
REDIS_PASSWORD=$redis
DB_USER=postgres
DB_PASS=$db
JWT_ACCESS_TOKEN_EXPIRATION_MS=900000
MAIL_USERNAME=dummy@example.invalid
MAIL_PASSWORD=dummy
MAIL_HOST=127.0.0.1
MAIL_PORT=1
"@ | Set-Content -LiteralPath .env -Encoding utf8
Remove-Variable jwt,internal,redis,db
```

This creates a development-only file with intentionally unavailable SMTP. If using the monitoring overlay, add an independently generated `GRAFANA_ADMIN_PASSWORD` to the file. Changing the database password in `.env` does not rotate credentials in an already initialized volume. Changing JWT keys invalidates existing tokens; coordinate internal service credential rotation across Account and Transaction. See [Authentication](AUTHENTICATION.md) and [Authorization](AUTHORIZATION.md).

## Application properties versus Compose inputs

| Application environment variable | Base Compose behavior |
|---|---|
| `SPRING_DATASOURCE_URL` | Explicit service-specific PostgreSQL JDBC URL |
| `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | Values supplied via `DB_USER` / `DB_PASS` |
| `SPRING_DATA_REDIS_HOST` / `SPRING_DATA_REDIS_PASSWORD` | Redis host and the required `REDIS_PASSWORD` for resource services |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | Explicit `kafka:29092` for Kafka clients |
| `EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE` | Explicit `http://eureka-server:8761/eureka/` for clients |
| `SPRING_MAIL_HOST` / `SPRING_MAIL_PORT` | Values supplied via `MAIL_HOST` / `MAIL_PORT` |
| `MANAGEMENT_SERVER_PORT` / `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` | Set by the optional observability overlay to 9091 and `health,prometheus` |

The Kafka and Eureka entries in `.env.example` are not interpolated by the base Compose service definitions. Changing them in `.env` alone does not override the fixed container environment. For a direct application launch use the actual Spring properties; for a deliberate Compose change use a reviewed override file. PostgreSQL is the runtime database; H2 is used only in test fixtures. MySQL is not a supported runtime profile.

## Kubernetes and Helm

Native manifests and Helm use a separate external `petrosbank-runtime` Secret and ConfigMap. The optional monitoring profile requires another external Secret for Grafana. Do not copy secret values into Helm values or commit manifests containing credentials. See [Kubernetes](KUBERNETES.md) for exact Secret keys, profile values, isolated context and local storage restrictions.

## Data and network boundaries

The default Compose project is `petrosbank-v2`; all published ports bind to IPv4 loopback. PostgreSQL host ports are 5433–5436, internal port 5432. The upgraded PostgreSQL/Kafka/Redis volumes are distinct from legacy data. Never attach old volumes to a different major version or reuse the legacy project name. Use the [migration guide](DATABASE_MIGRATIONS.md) for adoption and backup requirements.
