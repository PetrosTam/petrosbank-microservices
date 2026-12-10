# ADR 0006 - Opt-in observability and private management listeners

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

Operational diagnostics should not enlarge the default customer API exposure or block business logic when tracing is unavailable.

## Decision

Expose health by default; opt into management port 9091 and metrics, Prometheus/Grafana and OpenTelemetry/Jaeger. Preserve the existing correlation ID and export trace spans independently. In Kubernetes copy the versioned agent with a non-root init container and mount it read-only.

## Alternatives considered

Public actuator endpoints expose operational detail. Bundling telemetry code into every business operation increases coupling. Durable trace storage and an external alerting service are deferred.

## Consequences

Internal metrics are reachable from cluster peers; no NetworkPolicy enforcement is claimed. Jaeger is in-memory, tracing may drop spans, and the outbox does not persist original HTTP trace context. Telemetry may contain sensitive metadata.

## Evidence and related documentation

[Observability](../OBSERVABILITY.md), [Resilience](../RESILIENCE.md). Commits 73 and 74 verified real metrics, alerts, spans and recovery.
