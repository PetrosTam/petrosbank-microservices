# Getting started

[Documentation index](README.md)

## Prerequisites

- Git and Docker with the Compose plugin (Linux containers). PowerShell 7 and Python 3 for the verification commands.
- Java 25 LTS and Maven (3.10.2 recommended) for host-side compilation and tests. The Docker images use Java 25 and copy the packaged JARs.
- Available local ports and sufficient memory for the multi-container stack.

## Clone and configure

```powershell
git clone --branch petros-enterprise-upgrade https://github.com/PetrosTam/petrosbank-microservices.git
Set-Location petrosbank-microservices
```

Create `.env` with the safe fresh-file recipe in [Configuration](CONFIGURATION.md), or review and edit an existing local file without overwriting it. Set all five required inputs (`JWT_SECRET`, `PETROSBANK_INTERNAL_SECRET`, `REDIS_PASSWORD`, `DB_USER`, `DB_PASS`). The recipe disables external SMTP traffic. Do not use the example JWT placeholder or production credentials.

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

All published ports bind to IPv4 loopback; Docker service names remain the internal DNS names. This is a local, single-node, plaintext development stack, not a production deployment. PostgreSQL 18 uses a volume at `/var/lib/postgresql`, and the KRaft broker persists its logs and metadata at `/var/lib/kafka/data`. The default Redis image `redis:8.12.2-alpine` was used in the verified Commit 74 development stack. `REDIS_IMAGE` permits a deliberate, separately verified override; do not silently substitute an older image or treat the pinned version as a current security certification. The Kafka JVM uses the upstream mitigation for CVE-2026-114938 pending verification of an updated image runtime.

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

For a first synthetic customer flow, see [API reference](API_REFERENCE.md) and [the base Compose smoke test](TESTING.md#api-smoke-test-script). The host-port health and smoke scripts are for the base Compose stack, not the private management-port overlays. For Kubernetes/Helm use the [step-by-step local tutorial](LOCAL_KUBERNETES_TUTORIAL.md) and [deployment reference](KUBERNETES.md). See [Troubleshooting](TROUBLESHOOTING.md) for recovery and debugging. See [Testing](TESTING.md) before running tests against any database.
