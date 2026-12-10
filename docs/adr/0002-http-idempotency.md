# ADR 0002 - HTTP idempotency for monetary requests

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

A client can lose a response after commit and retry the same monetary intent.

## Decision

Require a customer-scoped Idempotency-Key. Persist a versioned SHA-256 fingerprint, reservation and serialized completed response in the same READ COMMITTED PostgreSQL transaction as the money mutation. Replay returns the original 201 response; conflicting fingerprints return 409.

## Alternatives considered

A cache-only key may disappear or be updated outside the monetary transaction. A client-generated key alone does not enforce deduplication.

## Consequences

Matching historical replay does not rerun account validation. Failed operations roll back the key; a different key is a new intent. Capacity, retention and schema evolution remain future policy.

## Evidence and related documentation

[API reference](../API_REFERENCE.md), [Transaction consistency](../TRANSACTION_CONSISTENCY.md). Commit 71 and subsequent smoke tests verify replay and concurrency.
