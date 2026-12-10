# API Gateway

[Project overview](../README.md) · [Documentation index](../docs/README.md)

The Spring Cloud Gateway is the HTTP entry point. Its explicit Eureka-based routes forward the User, Account and Transaction namespaces; automatic discovery routing is disabled.

Application port: `8080` (local development).

## Routing and boundaries

The Gateway strips incoming `X-PetrosBank-Internal-Token` headers. It does not route the service-only projection endpoint or Notification Service. Resource services enforce JWT, active sessions, roles and ownership; Gateway routing is not a substitute for authorization. Correlation IDs and request duration logs support diagnostics; optional OpenTelemetry instrumentation connects downstream spans.

See [API reference](../docs/API_REFERENCE.md), [Authorization](../docs/AUTHORIZATION.md) and [Observability](../docs/OBSERVABILITY.md). The default direct development health endpoint is `/actuator/health`; the optional overlay moves health/metrics to port 9091. The module has no dedicated Java test suite at Commit 74; routing and recovery were verified by full-stack runtime checks.

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl api-gateway -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
