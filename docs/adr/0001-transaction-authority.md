# ADR 0001 - Transaction authority and locking

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

Account metadata and monetary state are stored in separate databases; concurrent mutations must not spend the same funds.

## Decision

Keep authoritative balances in Transaction PostgreSQL. Initialize missing balance rows safely, acquire pessimistic locks in ascending account-number order for transfers, and atomically persist transaction and balance changes. Account Service owns account metadata and a projected mirror.

## Alternatives considered

A remote balance read followed by a write creates a race. Optimistic concurrency with retries is viable but needs an explicit contention/retry policy. Distributed transactions add operational complexity and are not implemented.

## Consequences

Database contention remains possible; deterministic ordering reduces but does not eliminate deadlocks. No cross-service atomic account-status guarantee or double-entry ledger is claimed. Independent restores require reconciliation.

## Evidence and related documentation

[Transaction consistency](../TRANSACTION_CONSISTENCY.md), [Balance projection](../BALANCE_PROJECTION.md). Commit 71 introduced the locking tests; Commit 72 added versioned projection.
