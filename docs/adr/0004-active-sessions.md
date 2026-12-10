# ADR 0004 - Redis active sessions and refresh families

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

Short-lived JWTs alone cannot immediately reject subsequent requests after a logout or token-family revocation.

## Decision

Validate the signed JWT and the matching Redis active-session marker in each resource service. Hash refresh tokens; serialize login, rotation and logout on the user row; revoke a replayed family without revoking a newer independent login.

## Alternatives considered

Stateless JWT-only validation leaves a revocation window. Central introspection or an external OAuth/OIDC identity provider are possible future architectures; this is a custom protocol.

## Consequences

Redis unavailability denies protected access. PostgreSQL and Redis do not commit atomically; partial failures may require reauthentication. In-flight requests are not cancelled. Shared signing keys and local AOF are not production identity infrastructure.

## Evidence and related documentation

[Authentication](../AUTHENTICATION.md), [Authorization](../AUTHORIZATION.md). Commit 70 added the session model; Commit 74 verified Redis pod replacement with retained active state.
