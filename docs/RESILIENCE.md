# Resilience and recovery

[Documentation index](README.md) · [Testing](TESTING.md) · [Kubernetes](KUBERNETES.md)

This is a record of the synthetic local Commit 74 verification, not a runbook for deliberately stopping production services. The 74C.1 orchestrator ran the 291 prior checks, then 90 new Kubernetes checks, in a disposable single-node kind cluster. CI validates configuration and builds; it does not run the full failure suite. The orchestrator was external at Commit 74. Its repository-native successor is documented in [Testing](TESTING.md#repository-native-full-stack-verification). This guide records the historical run, not a new verification claim.

## Verified scenarios

| Failure or lifecycle change | Evidence from the recorded local run | Boundary |
|---|---|---|
| Helm upgrade and rollback | Gateway CPU request changed from 100m to 150m and back; new pod UIDs; unchanged monetary data and six PVC identities | Configuration rollback, not DB rollback |
| Helm uninstall and reinstall | Same six banking PVCs reused; balance 25.50 and original idempotency result recovered | Whole cluster deletion destroys local data |
| Four PostgreSQL pod replacements | Customer, account, transaction, projection and notification state retained | Not database replication or power-loss testing |
| Redis pod replacement | Original active-session marker and access token remain usable | Not stale-backup restore or failover |
| Five application pod deletions | New Ready UIDs and restored service discovery | Single replica may be unavailable |
| Account Service scaled to zero | Service-down alert and recovery; balance state checked | New monetary requests still need live ownership validation |
| Kafka scaled to zero | Deposit 10.00 committed, durable outbox retry and alert; event received after recovery, original Kafka event retained | At-least-once delivery, not exactly once |
| Prometheus and Grafana pod replacements | Historical sample and non-provisioned Grafana folder retained | Local PVCs, no remote backup |
| Jaeger scaled to zero | Banking read continues; fresh trace after recovery | Old traces not retained |

## Financial invariants

In the final Kubernetes scenario the authoritative balance and account mirror both equal 35.50, with two monetary transactions, two idempotency reservations, two published outbox events and delivered projection version two. Retrying the first deposit returns its historical 25.50 response without changing the new balance. All eight PVC identities are retained during workload replacement. SMTP remains deliberately unavailable. These are specific test observations, not a general availability guarantee.

## Safe diagnostics

Start with read-only checks: pod readiness, events, Eureka registrations, application metrics and database migration status. Use [Troubleshooting](TROUBLESHOOTING.md) and [Observability](OBSERVABILITY.md). Do not clear idempotency, projection or outbox rows to make alerts disappear. Do not delete PVCs or restart unrelated workloads. Recovery after independent database restores, session restoration or account-number reuse needs a separate reconciliation plan. For any future fault injection, use a unique test environment, synthetic data and explicit context. Review logs for sensitive content before sharing.
