# Configuration

[Documentation index](README.md)

## Environment Variables

An example environment file is provided as `.env.example`.

For local setup, copy it to `.env` only when no local file exists, then replace the placeholder values:

```bash
cp .env.example .env
```

On Windows PowerShell:

```powershell
Copy-Item .env.example .env
```

The real `.env` file should not be committed to Git because it may contain secrets such as JWT keys, database passwords, or mail credentials.

| Variable | Description | Example |
|---|---|---|
| `JWT_SECRET` | Secret key used for JWT signing | `<local-generated-secret>` |
| `PETROSBANK_INTERNAL_SECRET` | Independent 32-byte Base64 service credential | `<separate-generated-secret>` |
| `JWT_ACCESS_TOKEN_EXPIRATION_MS` | Access token lifetime in milliseconds | `900000` |
| `DB_USER` | PostgreSQL username | `postgres` |
| `DB_PASS` | PostgreSQL password | `postgres` |
| `MAIL_USERNAME` | SMTP username for notification service | `dummy@gmail.com` |
| `MAIL_PASSWORD` | SMTP password or app password | `dummy` |
| `MAIL_HOST` | SMTP hostname in Compose | `smtp.gmail.com` |
| `MAIL_PORT` | SMTP port in Compose | `587` |
| `REDIS_PASSWORD` | Independent Redis password (required) | `<local-generated-secret>` |
| `REDIS_IMAGE` | Explicit Redis image override (default patched image) | `redis:8.12.2-alpine` |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | Kafka bootstrap server | `kafka:29092` |
| `EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE` | Eureka registry URL | `http://eureka-server:8761/eureka/` |

## Local secret generation

For a disposable development environment, generate a random Base64 value with PowerShell 7:

```powershell
$bytes = [byte[]]::new(64)
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

Set the output as `JWT_SECRET` in `.env`. Never use test or example secrets outside development. Changing the signing secret invalidates tokens signed with the previous secret. Dummy SMTP settings do not demonstrate working email delivery. The host database ports are 5433 through 5436; Compose-internal databases use port 5432.

Compose uses the `petrosbank-v2` project by default and binds all host ports to `127.0.0.1`. Its PostgreSQL 18, Kafka KRaft and Redis volumes are distinct from legacy data. Do not reuse the old Compose project name. DB_USER, DB_PASS, JWT_SECRET, PETROSBANK_INTERNAL_SECRET and REDIS_PASSWORD must be set. Generate an independent 32-byte random Redis password (for example `openssl rand -hex 32`). Do not reuse the JWT or internal service credential.

For the independent Account/Transaction service credential, see [Authorization boundaries](AUTHORIZATION.md). `PETROSBANK_INTERNAL_SECRET` is required for Compose.
