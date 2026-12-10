# PetrosBank Helm chart

Chart 0.2.0 packages the local single-node Kubernetes architecture. It requires the Kubernetes 1.37.x API and was verified with Helm 4.3.2 and kind 0.33.0. It is not a production chart, registry distribution or migration/adoption mechanism. See the [complete tutorial](../../docs/LOCAL_KUBERNETES_TUTORIAL.md) for prerequisites, local image builds, external Secrets, explicit context and a first synthetic banking request.

## Profiles

| File | Purpose |
|---|---|
| [values.yaml](values.yaml) | Complete defaults (full, observability disabled) |
| [values-local.yaml](values-local.yaml) | Local images, Never pull and standard storage |
| [values-ci.yaml](values-ci.yaml) | CI render image tags; not published images |
| [values-bootstrap.yaml](values-bootstrap.yaml) | Infrastructure phase, 19 resources |
| [values-eureka.yaml](values-eureka.yaml) | Infrastructure and Eureka, 21 resources |
| [values-upgrade-smoke.yaml](values-upgrade-smoke.yaml) | Controlled Gateway CPU change |
| [values-observability.yaml](values-observability.yaml) | Full profile adds 14 resources, 45 total |

The base full profile renders 31 namespaced resources. Namespace and credential Secrets are external. StatefulSet claim templates create six banking PVCs, plus two when observability is enabled. One release per namespace; service DNS names and replica counts are fixed.

## Configuration reference

| Values key | Meaning |
|---|---|
| `phase` | infrastructure, eureka or full; use the profile files for staged startup |
| `existingSecret` | Name of external runtime Secret (default petrosbank-runtime) |
| `applicationImages.repositoryPrefix`, `tag`, `pullPolicy` | Images must match the tags available to the cluster |
| `applications.<service>.resources` | CPU/memory requests and limits |
| `infrastructure.<service>.image`, `pullPolicy`, `resources`, `storage` | Infrastructure image, resource and installation-time volume choices |
| `storageClass` | Existing StorageClass, standard by default |
| `config.redisConnectTimeout`, `redisTimeout`, `smtpTimeoutMs` | Connection timeouts validated by schema |
| `observability.enabled`, `grafanaSecret`, `agentImage` | Optional monitoring/tracing and external credentials/local agent |

See [schema](values.schema.json) and [Kubernetes guide](../../docs/KUBERNETES.md) for precise constraints. Never pass secret values to Helm. Claim templates are immutable for an existing StatefulSet; do not casually change storage class/size on upgrade. Secret rotation requires a coordinated restart. Configuration changes affect pod templates; Grafana subPath mounts require deliberate restart for changed monitoring configuration.

## Validate without a cluster

From the repository root, with the verified versions of Python and Helm available:

```powershell
helm lint helm/petrosbank --strict --kube-version 1.37.0
python -B scripts/check_helm.py --helm helm
python -B -m unittest discover -s scripts -p 'test_check_*.py'
```

The parity checker renders profiles, rejects invalid values and compares standalone package output. `--structural-only` does not execute Helm. These checks do not prove Kubernetes API admission or runtime readiness.

## Release lifecycle

Use the isolated context and explicit namespace from the [tutorial](../../docs/LOCAL_KUBERNETES_TUTORIAL.md). Install infrastructure, upgrade to Eureka, then upgrade to full. Do not downgrade a full release to a smaller phase. Use `--reset-values` with complete intended profile overlays. Review Helm history before rollback. Rollback restores release configuration, not database contents. Uninstall retains external Secrets and claims; deletion of the cluster destroys local storage. Never adopt existing native resources into this release. See [verified resilience scenarios](../../docs/RESILIENCE.md).

## License

See the repository [LICENSE](../../LICENSE). The current notice is proprietary, subject to applicable law, third-party terms and previously granted license rights.
