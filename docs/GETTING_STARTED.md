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

Review [Configuration](CONFIGURATION.md) before starting containers. Generate a local-only JWT secret; do not use the example placeholder or actual production credentials. Avoid overwriting an existing `.env`.

## Start and inspect

```powershell
mvn clean package "-DskipTests"
docker compose config --quiet
docker compose up -d --build
docker compose ps
```

Use the [health check](TESTING.md#local-health-check-script) to inspect readiness. The Gateway is exposed on port 8080; Eureka on 8761. Application and database ports are intended for local development. Do not expose this setup to untrusted networks.

## Stop services

```powershell
docker compose stop
```

To remove the project's containers and network while retaining named volumes:

```powershell
docker compose down
```

Do not use `docker compose down -v`, volume pruning, or an in-place PostgreSQL major-version image swap on data you want to retain. The current development setup uses PostgreSQL 15. Use a separate migration plan for future major-version upgrades.

See [Troubleshooting](TROUBLESHOOTING.md) for recovery and debugging. See [Testing](TESTING.md) before running tests against any database.
