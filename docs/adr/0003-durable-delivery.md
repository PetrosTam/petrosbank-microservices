# ADR 0003 - Durable messaging and balance projection

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

A committed monetary mutation must survive Kafka or Account Service unavailability; SMTP must not block Kafka receipt.

## Decision

Persist outbox and latest versioned balance intent in the monetary transaction. Relay outbox events with stable IDs; Notification Service reserves the event and writes its inbox atomically. Relay mirror snapshots through a separate internal HTTP endpoint with version fencing and conditional acknowledgement.

## Alternatives considered

Direct dual writes can lose events on partial failure. Distributed XA is not used. A single append-only mirror event stream could preserve every intermediate snapshot but the mirror needs only the latest balance.

## Consequences

Retries may duplicate network delivery; inbox deduplication and version checks tolerate duplicates. Coalescing is not a ledger. SMTP acceptance is not end-user delivery. User/Account notification producers remain direct; permanent failures need remediation.

## Evidence and related documentation

[Transactional outbox](../TRANSACTIONAL_OUTBOX.md), [Notification inbox](../NOTIFICATION_INBOX.md), [Balance projection](../BALANCE_PROJECTION.md). Commit 72 and 74 failure tests verify the described local recovery.
