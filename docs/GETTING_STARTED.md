# Getting started

[Documentation index](README.md)

## Prerequisites

- Git and Docker with the Compose plugin.
- Java 25 LTS and Maven (3.10.2 recommended) for host-side compilation and tests. The Docker images use Java 25 and copy the packaged JARs.
- Available local ports and sufficient memory for the multi-container stack.

## Clone and configure

```powershell
git clone https://github.com/PetrosTam/petrosbank-microservices.git
Set-Location petrosbank-microservices
Copy-Item .env.example .env
```

Review [Configuration](CONFIGURATION.md) before starting containers. Generate a local-only JWT secret and independent `PETROSBANK_INTERNAL_SECRET` and `REDIS_PASSWORD` values as described in [Authorization boundaries](AUTHORIZATION.md); do not use the example placeholder or actual production credentials. Avoid overwriting an existing `.env`.

## Start and inspect

For the Flyway-managed stack, start with a fresh project and empty database volumes. Do not reuse Hibernate-initialized databases without the explicit adoption procedure described in [Database migrations](DATABASE_MIGRATIONS.md).

```powershell
mvn clean package "-DskipTests"
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 300
docker compose ps
```

Use the [health check](TESTING.md#local-health-check-script) to inspect readiness. The Gateway is exposed on port 8080; Eureka on 8761. Application and database ports are intended for local development. Do not expose this setup to untrusted networks.

## Infrastructure notes

All published ports bind to IPv4 loopback; Docker service names remain the internal DNS names. This is a local, single-node, plaintext development stack, not a production deployment. PostgreSQL 18 uses a volume at `/var/lib/postgresql`, and the KRaft broker persists its logs and metadata at `/var/lib/kafka/data`. The default Redis image is `redis:8.12.2-alpine`; if it is not published yet, do not treat an older image as security-equivalent. A separately verified 8.12.2 image variant can be selected via `REDIS_IMAGE`. Use the 8.12.1 image only for an explicitly isolated, temporary compatibility check while waiting for the patched image, never for a deployed environment. The Kafka JVM uses the upstream mitigation for CVE-2026-114938 pending verification of an updated image runtime.

For smoke testing, use a unique Compose project name (e.g. `docker compose -p petrosbank-smoke-unique --env-file <test-env> ...`) and disposable credentials. Set `MAIL_HOST=127.0.0.1` and `MAIL_PORT=1` to avoid external SMTP traffic. Never run the existing destructive integration tests against retained data. All 12 services have health checks; startup readiness is not proof of correct end-to-end banking behavior.

## Stop services

```powershell
docker compose stop
```

To remove the project's containers and network while retaining named volumes:

```powershell
docker compose down
```

Do not use `docker compose down -v`, volume pruning, or an in-place PostgreSQL major-version image swap on data you want to retain. The upgraded development setup uses PostgreSQL 18.7, Kafka 4.4.0 in KRaft mode, and Redis 8.12. It defaults to the new Compose project `petrosbank-v2` with fresh versioned volumes. Do not select the old `banking-app-main` project with `-p` or `COMPOSE_PROJECT_NAME`. Existing PostgreSQL 15, ZooKeeper/Kafka and Redis 7 data are not migrated or attached. Keep the legacy project stopped; do not prune or remove its containers or volumes. Any data migration requires separate backups and a tested migration plan.

See [Troubleshooting](TROUBLESHOOTING.md) for recovery and debugging. See [Testing](TESTING.md) before running tests against any database.
