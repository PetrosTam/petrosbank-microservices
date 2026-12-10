# Eureka Server

[Project overview](../README.md) · [Documentation index](../docs/README.md)

Eureka Server is the Spring Cloud registry. Gateway, User, Account, Transaction and Notification register as clients; Gateway and Feign discover application instances. The registry does not own business data.

Application port: `8761` (local development).

## Discovery and boundaries

The local server does not register with itself or fetch another registry. Self-preservation is disabled for this development topology. Kubernetes clients register actual pod names and IP addresses; replacement registration and Gateway recovery were verified at Commit 74. Registry authentication, multi-node replication and production discovery security are out of scope.

Use the local registry at `http://localhost:8761` for base Compose inspection. In Kubernetes, access it only through the dedicated context and a temporary loopback port-forward. See [Architecture](../docs/ARCHITECTURE.md), [Kubernetes](../docs/KUBERNETES.md) and [Troubleshooting](../docs/TROUBLESHOOTING.md).

## Local development

Use the root Maven reactor and the [Getting started guide](../docs/GETTING_STARTED.md). Do not clone a separate service repository or configure MySQL. Use the verified development dependencies and [configuration reference](../docs/CONFIGURATION.md). All commands below run from the repository root.

```powershell
mvn -pl eureka-server -am clean test
```

This runs the standard Maven suite for the selected module and required reactor dependencies; it is not the full integration/runtime suite. See [Testing](../docs/TESTING.md) for the complete reactor and Docker requirements.

## License

See the repository [LICENSE](../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
