# Authorization boundaries

[Documentation index](README.md)

Public registration accepts omitted/empty roles or `ROLE_USER` only. Other role requests are rejected (403) before a user is persisted. Existing administrators are not automatically demoted; audit their provenance before deployment. Account deletion and freezing use production method security.

Account and transaction reads are scoped to the authenticated owner. Transaction reads validate the account with Account Service before consulting the transaction database; an inactive or absent account is rejected. The account `/status` GET returns owned account details, not an empty response. Transfer validation compares the supplied user ID with the authenticated identity.

Transfer validation and the legacy balance update route `PUT /api/v1/accounts/{accountNumber}` require a customer access token **and** the separate `X-PetrosBank-Internal-Token` service credential. The legacy write additionally requires a positive `projectionVersion` and uses the same version guard as the background route. The exact `PUT /internal/v1/balance-projections/{accountNumber}` operation uses the service credential alone, so queued committed work can be recovered after customer JWT expiry or logout. The JWT filter and Spring Security bypass customer authentication only for this exact internal method and numeric path; the controller rejects missing or invalid service credentials. This route is not routed by Gateway. Only the Account and Transaction containers receive `PETROSBANK_INTERNAL_SECRET`. Gateway strips incoming copies and automatic discovery routes are disabled. The URL and request-body account numbers must match. A trusted Transaction Service may synchronize the recipient's balance after an authorized transfer.

## Local configuration

Generate a fresh Base64 value of exactly 32 random bytes (44 characters) (distinct from the JWT signing key). For example, in PowerShell:

```powershell
[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
```

Set `PETROSBANK_INTERNAL_SECRET` in the ignored local `.env`, or supply it through your secret manager. Do not commit the value or print it in logs. Compose requires the value. Direct launches without it deny internal operations; invalid nonempty values fail configuration validation. CI uses an ephemeral generated value for image builds. Never reuse the JWT signing key. Rotate both service copies together.

The shared credential is a local-development service boundary, not a production workload identity or mTLS replacement. Internal network encryption, secret distribution and rotation, restricted network access, and independent production service identities remain required. Do not expose direct service ports publicly. Customer operations require a valid access JWT and a matching Redis active session. See [Authentication](AUTHENTICATION.md) for the versioned upgrade, replay behavior and remaining production limitations.

The default stack exposes only `/actuator/health`; details are hidden. The opt-in observability overlay moves health and Prometheus metrics to an unpublished management port (9091). The servlet JWT and security rules allow only exact GET scrapes on the configured separate listener; other management endpoints remain unavailable. This is a trusted local network boundary, not authenticated production monitoring. The Kubernetes observability profile exposes six internal metrics Services on port 9091; ClusterIP alone does not isolate workloads or authenticate scrapes. See [Observability](OBSERVABILITY.md). Eureka registry authentication and Swagger access policy remain separate work.
