# Architecture decision records

[Documentation index](../README.md)

These retrospective records document the reasoning and trade-offs of the implemented Commit 74 baseline. They are not contemporary meeting minutes, production approvals or new runtime evidence. A decision marked adopted means the approach is present in the implementation.

| Record | Decision |
|---|---|
| [ADR 0001](0001-transaction-authority.md) | Transaction Service owns monetary state and serializes mutations |
| [ADR 0002](0002-http-idempotency.md) | Persist request identity and historical response atomically |
| [ADR 0003](0003-durable-delivery.md) | Separate durable messaging and versioned mirror delivery |
| [ADR 0004](0004-active-sessions.md) | Redis active-session markers with hashed refresh families |
| [ADR 0005](0005-local-orchestration.md) | Keep Eureka and add isolated Kubernetes/Helm deployments |
| [ADR 0006](0006-observability.md) | Separate management endpoints and opt-in instrumentation |

Each record states context, decision, alternatives, consequences and evidence. Revisit decisions when production requirements change.
