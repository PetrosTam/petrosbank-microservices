# Authentication

[Documentation index](README.md)

### Authentication

The User Service supports:

- User registration
- Login with email and password
- JWT access token generation
- Refresh token creation
- Refresh token validation
- Logout by revoking refresh tokens

Protected endpoints require:

```http
Authorization: Bearer <access-token>
```

## Authentication Flow

### 1. Register user

```http
POST /api/v1/users/register
```

Development-only example body for a normal user (never request privileged roles):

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

A valid refresh token returns a new access token.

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

Logout revokes the supplied refresh token. Attempting to reuse the same refresh token after logout returns:

```text
HTTP 401 Unauthorized
```

### Token Lifetime and Logout Behavior

Access tokens expire after 15 minutes by default. The lifetime can be configured through the `JWT_ACCESS_TOKEN_EXPIRATION_MS` environment variable.

Each access token includes a unique JWT ID (`jti`) to support future token revocation and blacklist mechanisms.

Logout revokes the user's refresh token. An access token that has already been issued remains valid until its configured expiration time.

## Security limitations

Public endpoint authorization, role assignment during registration, and access-token revocation require further security review. Redis infrastructure alone does not implement a token blacklist. Do not treat this example configuration as production security guidance.
