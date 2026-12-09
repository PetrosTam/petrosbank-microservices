# Database migrations

[Documentation index](README.md)

Flyway owns schema creation and versioning in the four database-backed services. Spring Boot manages Flyway dependency versions; PostgreSQL support is supplied by its database module. Hibernate validates mappings but does not create or alter application tables. SQL initialization via `schema.sql` and `data.sql` is disabled. Open Session in View and default SQL statement logging are disabled.

| Service | Migrations | Application tables |
|---|---|---|
| User | V1 schema, V2 default roles, V3 token storage | users, roles, user_roles, refresh_tokens, audit_logs |
| Account | V1 schema, V2 projection version | account |
| Transaction | V1 schema, V2 monetary constraints, V3 idempotency, V4 notification outbox, V5 durable balance projection | account_balances, transactions, transaction_idempotency, transaction_outbox, balance_projection |
| Notification | V1 schema, V2 durable inbox | processed_events, notification_inbox |

Each service owns its own `src/main/resources/db/migration` and `flyway_schema_history` table. The first migration mirrors the existing Hibernate-generated PostgreSQL schema, with explicit indexes for current access patterns and a BIGINT identity for roles. User V2 inserts ROLE_ADMIN and ROLE_USER once; it creates no users or credentials. Transaction V2 adds non-null and nonnegative balances and positive, non-null transaction amounts. Transaction V3 adds a customer-scoped unique reservation and completed response linked to the local transaction record. Existing balances and transactions remain unchanged; pre-V3 operations have no replay record. V2 deliberately refuses invalid preexisting records; investigate and reconcile a restored copy rather than silently changing monetary data.

Account V2 preserves existing balances and initializes mirror versions to zero. Transaction V5 seeds a pending version-one snapshot for each existing authoritative balance, without creating monetary transactions or notification events. Upgrade both services together; coordinate consistent backups and do not reset projection versions independently.

## Fresh development databases

Use a new, isolated Compose project and new volumes. Build fresh JARs before starting Compose; the Dockerfiles copy the JARs from `target`. Startup must apply all migrations, then pass Hibernate validation. Inspect history in each database and repeat startup on the same volumes to confirm no migration is reapplied. The H2 migration unit tests use disposable in-memory databases and are not a substitute for this PostgreSQL validation.

## Existing data: stop before migrating

Commit 67 volumes initialized by Hibernate and older PostgreSQL 15 volumes are not automatically adopted. Flyway automatic baselining is disabled and clean is disabled. A non-empty schema without history should fail startup; do not enable baseline-on-migrate, repair checksums, edit applied migrations, or delete volumes merely to make startup pass. Retain the old project and take verified backups before any explicit adoption. Compare actual types, defaults, constraints, indexes, data and role identifiers to the versioned schema. Plan and test a separate baseline/adoption migration on a restored copy before operating on retained data. No automatic adoption of unmanaged databases is provided. User V3 is a versioned migration from a managed V2 schema; it deliberately invalidates existing credentials while retaining rows. See [Authentication](AUTHENTICATION.md) before upgrading retained data.

## Subsequent changes

Add a new sequential `Vn__description.sql` in the owning service. Never edit an applied version. Test fresh migration, migration from the preceding version, Hibernate validation, restart and application behavior. Foreign keys are confined to service-owned databases. Do not rely on Hibernate validation alone to detect every constraint or index drift.
