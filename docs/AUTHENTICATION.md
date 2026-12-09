# Authentication

[Documentation index](README.md)

### Authentication

The User Service supports:

- User registration
- Login with email and password
- JWT access token generation
- Refresh token creation
- Refresh token validation
- Logout by revoking the refresh family and Redis-backed access session

Protected endpoints require:

```http
Authorization: Bearer <access-token>
```

## Authentication Flow

### 1. Register user

```http
POST /api/v1/users/register
```

Development-only example body for a normal user. Public registration permits only ROLE_USER (or omitted/empty roles); role assignment is controlled by the server. Other roles are rejected with HTTP 403. See [Authorization boundaries](AUTHORIZATION.md).

```json
{
  "firstName": "Petros",
  "lastName": "Test",
  "email": "petros@test.com",
  "password": "Password123!",
  "phone": "99999999",
  "roles": ["ROLE_USER"]
}
```

### 2. Login

```http
POST /api/v1/users/login
```

Example body:

```json
{
  "email": "petros@test.com",
  "password": "Password123!"
}
```

Example response:

```json
{
  "accessToken": "...",
  "refreshToken": "...",
  "email": "petros@test.com",
  "roles": ["ROLE_USER"],
  "expiration": "..."
}
```

### 3. Use access token

Include the access token in the `Authorization` header of protected requests:

```http
Authorization: Bearer <access-token>
```

### 4. Refresh access token

```http
POST /api/v1/users/refresh-token
```

Example body:

```json
{
  "refreshToken": "<refresh-token>"
}
```

A valid refresh token returns a new access token **and a new refresh token**. Atomically replace both client-side. Do not retry or parallelize refresh requests: reuse of a consumed token revokes that session family. An unknown, expired, or revoked refresh credential returns HTTP 401.

### 5. Logout

```http
POST /api/v1/users/logout
```

Example body:

```json
{
  "refreshToken": "<refresh-token>"
}
```

Expected response:

```text
HTTP 204 No Content
```

Logout revokes the supplied refresh token family and deletes its active session marker. All subsequent requests using access tokens from that family are denied by User, Account and Transaction Services. Attempting to reuse the refresh token after logout returns:

```text
HTTP 401 Unauthorized
```

### Token lifetime and storage

- Access tokens use HS256 with an independently generated Base64 secret of at least 32 random bytes. The issuer, audience, access-token type, `sub`, positive numeric `userId`, `roles`, `jti`, `sid`, `iat` and `exp` are validated. Maximum access lifetime is 15 minutes; the environment setting must be 1000–900000 milliseconds.
- Refresh tokens contain 32 random bytes encoded as unpadded Base64URL. Only their SHA-256 digest is persisted, with a session-family UUID, creation/expiry times and revocation flag. A family expires after seven days from login, not seven days from each rotation. Consumed rows are retained to detect replay. A new login replaces the previous active login for that user.
- Login, rotation and logout serialize on the same PostgreSQL user row. A replay revokes the entire affected family, including the latest refresh token. Replay of a family superseded by a new login does not revoke the new family.
- The three resource services require the Redis active-session marker to match the signed user ID. Missing markers, expired markers and Redis lookup errors deny access. Logout and replay delete the marker; no marker is recreated by refresh. Already in-flight operations are not cancelled by revocation.
- Redis requires an independent password; local Compose uses AOF with fsync always and no eviction. Redis unavailability can deny all protected requests, and a partial database/Redis failure can force reauthentication. There is no distributed transaction across PostgreSQL and Redis. Never restore stale session state into a live system; invalidate sessions and rotate keys as part of recovery.

### Upgrade from Commit 69 / 70A

User Service Flyway V3 renames the token column, invalidates and replaces all legacy plaintext values with unique inert identifiers, and adds session-family metadata. It preserves rows; it does not migrate old login sessions. Previously issued access tokens lack the required claims and session marker. Existing customers must log in again. Roll out all three resource services together; mixed old/new token validators are not supported. Back up and test migration on a restored copy before using retained databases; backups, WAL and physical storage may still contain historical plaintext values.

## Security limitations

This is a custom application token protocol, not an OAuth/OIDC-compliant authorization server. Shared symmetric signing keys permit any holder of that key to mint tokens; production should use asymmetric signing, managed key rotation, TLS, service identity, protected secrets, monitoring and rate limits. Redis and PostgreSQL are local single-node dependencies. This is not a production security certification. See [RFC 8725](https://www.rfc-editor.org/rfc/rfc8725) and [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700) for design guidance.
