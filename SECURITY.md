# Security policy

## Scope and supported baseline

PetrosBank is a proprietary local-development and learning project, not a production banking service. The published Commit 74 baseline is the reference for the documented security design; later documentation revisions do not imply additional security fixes. There is no promised maintenance window, response SLA, security certification or support for deployed production instances. See [License](LICENSE) and [known limitations](README.md#known-limitations).

## Reporting a vulnerability

Use GitHub's [private vulnerability reporting instructions](https://docs.github.com/en/code-security/how-tos/report-and-fix-vulnerabilities/report-privately) if the repository has private reporting enabled. If it is unavailable, contact the repository owner privately through an existing trusted channel; a public issue may request a preferred private contact method without vulnerability details. Do not post exploit details, credentials, personal information or live data in a public issue. Private reporting availability is not asserted by this file.

Include the affected revision, component, sanitized reproduction steps using disposable synthetic data, expected and actual behavior, potential impact and any proposed fix. Do not test against third-party systems, real banking accounts or systems you do not have permission to test. Coordinate disclosure with the maintainer; no bug bounty or blanket authorization is granted.

## Security boundaries

- Access JWTs use shared symmetric signing and an active Redis session marker; refresh credentials are hashed and rotated. This is a custom application protocol, not an OAuth/OIDC authorization server.
- Ownership and role checks are enforced at resource services. The internal balance projection credential is distinct from JWT signing; the Gateway strips its header and does not route the internal endpoint.
- Compose uses loopback host bindings; Kubernetes uses internal Services and explicit loopback port-forwards. ClusterIP is not network isolation. Health and metrics exposure is constrained by deployment profile.
- Local database and Redis credentials, Kafka plaintext transport, static shared secrets and temporary trace storage are not a production security design. Use only synthetic data. Automatic telemetry may include sensitive metadata.
- Never commit `.env`, Secret manifests, kubeconfigs, tokens, passwords or unredacted diagnostic logs. Review logs before sharing. Do not disable authorization, Redis authentication, non-root controls or probes to make a smoke test pass.

See [Authentication](docs/AUTHENTICATION.md), [Authorization](docs/AUTHORIZATION.md), [Configuration](docs/CONFIGURATION.md), [Kubernetes](docs/KUBERNETES.md) and [Observability](docs/OBSERVABILITY.md).
