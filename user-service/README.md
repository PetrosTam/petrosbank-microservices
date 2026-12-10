# User Service

[Project overview](../README.md) · [Documentation index](../docs/README.md)

User Service owns user profiles, roles, password hashes and refresh token families in its PostgreSQL database. It issues HS256 access JWTs and rotates opaque refresh credentials; only refresh-token digests are persisted. Redis holds password-protected active session markers checked by the three resource services.

Application port: `8081` (local development).

## Security and API

- Registration allows only the normal user role; the server controls privileged role assignment.
- Login replaces the previous active login. Refresh rotates both credentials and detects replay; logout invalidates the family and access session. Access lifetime is limited to 15 minutes; the family lifetime is seven days from login.
- Profile reads and updates are owner-scoped, including for administrators; the demonstration admin endpoint requires ADMIN.
- Direct notification events are not protected by a transactional outbox.

Customer namespace: `/api/v1/users`. See [all user routes](../docs/API_REFERENCE.md#user-routes), [Authentication](../docs/AUTHENTICATION.md) and [Authorization](../docs/AUTHORIZATION.md). Swagger UI is available on the direct local application listener at `http://localhost:8081/swagger-ui/index.html`. Flyway V1–V3 manage the user schema; the V3 migration invalidates old token sessions.

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl user-service -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
