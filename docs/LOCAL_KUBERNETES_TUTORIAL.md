# Local Kubernetes tutorial

[Documentation index](README.md) · [Kubernetes reference](KUBERNETES.md) · [Helm chart](../helm/petrosbank/README.md)

This PowerShell 7 walkthrough starts a fresh local kind cluster, deploys either the native manifests or Helm, and performs a synthetic banking operation through the Gateway. It does not import Compose data or run the 381-assertion suite. For automated full-stack verification use the [repository-native runner](TESTING.md#repository-native-full-stack-verification) instead. Its commands are derived from the verified Commit 74 deployment workflow; the tutorial itself requires a live run to establish reproducibility. Use only a development machine and disposable data.

## 1. Prepare tools and an isolated context

Install Git, JDK 25, Maven 3.10.2, Python 3, PowerShell 7 and Docker with Linux containers. Install kind 0.33.0, kubectl 1.37.0 and (for Helm) Helm 4.3.2 from the official [kind releases](https://github.com/kubernetes-sigs/kind/releases/tag/v0.33.0), [kubectl installation instructions](https://kubernetes.io/docs/tasks/tools/) and [Helm release](https://github.com/helm/helm/releases/tag/v4.3.2). Verify the publisher checksums before using downloaded executables. These are the tested development versions, not a claim that they are the latest patched versions. See [kind quick start](https://kind.sigs.k8s.io/docs/user/quick-start/) for platform prerequisites. Use at least 7 GiB of Docker Engine memory, cgroup v2 and sufficient disk. Stop other local stacks manually; do not prune their data. No Docker Desktop Kubernetes installation is needed.

Run from the root of a fresh clone of the project branch (see [Getting started](GETTING_STARTED.md)). In one PowerShell session, execute the blocks in order. Select `$UseHelm` and `$EnableObservability` before proceeding. Observability requires Helm. Commands deliberately stop on nonzero native exit codes.

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
function Invoke-Native {
    $exe = $args[0]
    $nativeArgs = @($args | Select-Object -Skip 1)
    & $exe @nativeArgs
    if ($LASTEXITCODE -ne 0) { throw "Native command failed (exit $LASTEXITCODE)" }
}
$UseHelm = $true
$EnableObservability = $true
if ($EnableObservability -and -not $UseHelm) { throw 'Observability requires Helm.' }
if (-not (Test-Path -LiteralPath 'k8s/foundation/namespace.json')) { throw 'Run from the repository root.' }
Invoke-Native docker info --format '{{.OSType}} {{.MemTotal}} {{.CgroupVersion}}'
Invoke-Native java -version
Invoke-Native mvn -version
Invoke-Native kind version
Invoke-Native kubectl version --client
if ($UseHelm) { Invoke-Native helm version }
```

Confirm the reported Docker engine is local, Linux, cgroup v2, with sufficient memory, and that the tool versions match. The commands below use a unique cluster name, temporary kubeconfig and unique local image tag. They do not use or change your normal kubeconfig. Do not start the tutorial while another PetrosBank stack is running. Port 8080 must be available.

```powershell
$suffix = [guid]::NewGuid().ToString('N').Substring(0,12)
$Cluster = "petrosbank-guide-$suffix"
$KCFG = Join-Path ([IO.Path]::GetTempPath()) "$Cluster.kubeconfig"
$CTX = "kind-$Cluster"
$NS = 'petrosbank'
$Tag = "guide-$suffix"
$Services = @('eureka-server','user-service','account-service','transaction-service','notification-service','api-gateway')
$NodeImage = 'kindest/node:v1.37.0@sha256:a1ed56cfb0e7b93589bdf97c8cd566405a265939e3620fc4f5de89adff580ae5'
$Existing = @(Invoke-Native kind get clusters)
if ($Existing -contains $Cluster -or (Test-Path -LiteralPath $KCFG)) { throw 'Cluster or kubeconfig already exists.' }
Invoke-Native kind create cluster --name $Cluster --image $NodeImage --kubeconfig $KCFG --wait 240s
function Kube {
    Invoke-Native kubectl --kubeconfig $KCFG --context $CTX --namespace $NS @args
}
function H {
    Invoke-Native helm --kubeconfig $KCFG --kube-context $CTX --namespace $NS @args
}
Kube wait --for=condition=Ready node --all --timeout=180s
Kube get storageclass standard
Kube apply --validate=strict -f k8s/foundation/namespace.json
```

If cluster creation fails, stop and inspect the error. Never substitute your default kubectl context. The namespace and storage class are external to Helm.

## 2. Build and import application images

The Dockerfiles copy prebuilt JARs. Build the reactor and then each image from its corresponding module; no Compose `.env` is needed for these direct image builds. The unique tag avoids replacing the existing `74a` images. The native tutorial changes only these local image references in memory; the checked-in JSON files are untouched.

```powershell
Invoke-Native mvn -B -ntp clean package '-DskipTests'
foreach ($service in $Services) {
    $image = "petrosbank-local/${service}:$Tag"
    Invoke-Native docker build -f "$service/dockerfile" -t $image $service
    Invoke-Native kind load docker-image $image --name $Cluster
}
```

This builds artifacts, not the full Maven verification suite. See [Testing](TESTING.md) to run tests. Infrastructure images are pulled by the cluster from the pinned version references in the manifests/chart; network access to the relevant registries is required.

## 3. Create runtime credentials

Generate independent, synthetic credentials in memory. Do not enable PowerShell tracing, print the JSON, put secrets in command-line arguments, commit them or use real credentials. The Kubernetes Secret is not encrypted by this example. The SMTP endpoint in the shipped ConfigMap is deliberately unavailable.

```powershell
$Runtime = @{
    DB_USER = 'postgres'
    DB_PASS = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    JWT_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(64))
    PETROSBANK_INTERNAL_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    REDIS_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    MAIL_USERNAME = 'guide@example.invalid'
    MAIL_PASSWORD = 'dummy'
}
$SecretJson = @{apiVersion='v1'; kind='Secret'; metadata=@{name='petrosbank-runtime'; namespace=$NS}; type='Opaque'; stringData=$Runtime} | ConvertTo-Json -Depth 8 -Compress
$SecretJson | & kubectl --kubeconfig $KCFG --context $CTX -n $NS create --dry-run=server --validate=strict -f - -o name
if ($LASTEXITCODE -ne 0) { throw 'Secret dry run failed.' }
$SecretJson | & kubectl --kubeconfig $KCFG --context $CTX -n $NS create --validate=strict -f - -o name
if ($LASTEXITCODE -ne 0) { throw 'Secret creation failed.' }
Remove-Variable Runtime,SecretJson
```

JWT uses at least 32 decoded random bytes; the internal credential requires exactly 32 decoded random bytes (44 Base64 characters). Never reuse an initialized database with a different password. See [Configuration](CONFIGURATION.md).

## 4. Choose exactly one deployment method

Run **either** the native block or the Helm blocks, according to `$UseHelm`. Do not apply native resources into a Helm release's namespace. Each command targets only the newly created local cluster.

### Native foundation

Skip this section when `$UseHelm` is true. The native manifests fix the namespace to `petrosbank`; only the Deployment image tags are replaced below.

```powershell
if ($UseHelm) { throw 'Native deployment is not selected.' }
foreach ($file in @('config.json','infrastructure.json')) {
    Kube apply --dry-run=server --validate=strict -f "k8s/foundation/$file"
    Kube apply --validate=strict -f "k8s/foundation/$file"
}
foreach ($name in @('user-db','account-db','transaction-db','notification-db','kafka','redis')) {
    Kube rollout status "statefulset/$name" --timeout=600s
}
$Items = (Get-Content 'k8s/foundation/applications.json' -Raw | ConvertFrom-Json).items
foreach ($item in $Items) {
    if ($item.kind -eq 'Deployment') {
        $item.spec.template.spec.containers[0].image = "petrosbank-local/$($item.metadata.name):$Tag"
    }
}
function Apply-Items($Objects) {
    $manifest = @{apiVersion='v1';kind='List';items=@($Objects)} | ConvertTo-Json -Depth 100 -Compress
    $manifest | & kubectl --kubeconfig $KCFG --context $CTX -n $NS apply --dry-run=server --validate=strict -f -
    if ($LASTEXITCODE -ne 0) { throw 'Application dry run failed.' }
    $manifest | & kubectl --kubeconfig $KCFG --context $CTX -n $NS apply --validate=strict -f -
    if ($LASTEXITCODE -ne 0) { throw 'Application deployment failed.' }
}
Apply-Items @($Items | Where-Object { $_.metadata.name -eq 'eureka-server' })
Kube rollout status deployment/eureka-server --timeout=600s
Apply-Items @($Items | Where-Object { $_.metadata.name -ne 'eureka-server' })
foreach ($service in $Services) { Kube rollout status "deployment/$service" --timeout=600s }
```

Expected: six Ready Deployments, six Ready StatefulSets, 12 Ready pods and six bound PVCs. This method has no optional monitoring workloads.

### Helm installation

Skip this section when `$UseHelm` is false. Use the complete local values file and the unique image tag on every upgrade. Explicitly validate the chart before installation. The deployment phases mirror the successful staged verification of Commit 74.

```powershell
if (-not $UseHelm) { throw 'Helm deployment is not selected.' }
$Chart = 'helm/petrosbank'
$Local = @('-f',"$Chart/values-local.yaml",'--set-string',"applicationImages.tag=$Tag")
Invoke-Native python -B scripts/check_helm.py --helm helm
H install petrosbank $Chart @Local -f "$Chart/values-bootstrap.yaml" --wait=watcher --timeout 10m
H upgrade petrosbank $Chart --reset-values @Local -f "$Chart/values-eureka.yaml" --wait=watcher --timeout 10m
```

If observability is disabled, perform the full application upgrade now:

```powershell
if ($UseHelm -and -not $EnableObservability) {
    H upgrade petrosbank $Chart --reset-values @Local --wait=watcher --timeout 10m
}
```

If observability is enabled, execute the following section instead. The full phase should be installed only once with the selected profile.

### Optional Helm observability profile

Resolve the versioned OpenTelemetry JAR, verify its structure and hash the contents as the non-root agent image user. Use a unique repository prefix for the image while retaining the schema-required `2.33.1` tag. The agent's init container copies into an emptyDir and the application mounts it read-only. No network download at pod startup is required.

```powershell
if (-not ($UseHelm -and $EnableObservability)) { throw 'Observability is not selected.' }
$AgentOutput = Join-Path (Get-Location) 'target/tracing'
Invoke-Native mvn -N -B -ntp -C 'org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy' '-Dartifact=io.opentelemetry.javaagent:opentelemetry-javaagent:2.33.1:jar' "-DoutputDirectory=$AgentOutput"
Invoke-Native python -B scripts/check-tracing-agent.py
$Agent = "petrosbank-guide-$suffix/otel-agent:2.33.1"
Invoke-Native docker build -f k8s/observability/agent.Dockerfile -t $Agent $AgentOutput
$JarHash = (Get-FileHash -LiteralPath (Join-Path $AgentOutput 'opentelemetry-javaagent-2.33.1.jar') -Algorithm SHA256).Hash
$ImageHash = @(Invoke-Native docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --entrypoint /bin/sh $Agent -ec 'test "$(id -u)" = 10001 && test "$(id -g)" = 10001 && test ! -w /agent && test ! -w /agent/opentelemetry-javaagent.jar && sha256sum /agent/opentelemetry-javaagent.jar')
if ($ImageHash.Count -ne 1 -or $ImageHash[0] -ine "$JarHash  /agent/opentelemetry-javaagent.jar") { throw 'Agent hash or non-root check failed.' }
Invoke-Native kind load docker-image $Agent --name $Cluster
$GrafanaPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$SecretJson = @{apiVersion='v1';kind='Secret';metadata=@{name='petrosbank-monitoring';namespace=$NS};type='Opaque';stringData=@{GRAFANA_ADMIN_PASSWORD=$GrafanaPassword}} | ConvertTo-Json -Depth 8 -Compress
$SecretJson | & kubectl --kubeconfig $KCFG --context $CTX -n $NS create --validate=strict -f - -o name
if ($LASTEXITCODE -ne 0) { throw 'Grafana Secret creation failed.' }
Remove-Variable SecretJson
$Obs = @('-f',"$Chart/values-observability.yaml",'--set-string',"observability.agentImage=$Agent")
$Render = @(H template petrosbank $Chart @Local @Obs) -join "`n"
$Render | & kubectl --kubeconfig $KCFG --context $CTX -n $NS apply --dry-run=server --validate=strict -f - -o name
if ($LASTEXITCODE -ne 0) { throw 'Observability render rejected.' }
H upgrade petrosbank $Chart --reset-values @Local @Obs --wait=watcher --timeout 10m
```

Keep the Grafana password in memory only for this tutorial. Do not publish it in logs. The full profile requests 10 GiB of local storage (eight PVCs) and runs 15 pods. Prometheus and Grafana use PVCs; Jaeger stores traces in memory. See [Observability](OBSERVABILITY.md) for limitations.

## 5. Inspect and run the first banking request

Inspect the intended cluster and wait for application readiness. For Helm, also inspect release status and history. `Running` alone is not proof of readiness or successful banking behavior.

```powershell
Kube get pods,services,pvc
foreach ($service in $Services) { Kube rollout status "deployment/$service" --timeout=600s }
if ($UseHelm) { H status petrosbank; H history petrosbank }
Kube exec deployment/api-gateway -- curl --fail --silent --show-error -H 'Accept: application/json' http://eureka-server:8761/eureka/apps
```

Check that Eureka lists the five client applications as UP; discovery convergence may lag readiness, so repeat only this read-only check as needed. For the default profile expect 12 Ready pods and six bound PVCs; for observability expect 15 Ready pods and eight bound PVCs. Start a loopback-only Gateway port-forward (blocking in the current terminal):

```powershell
Kube port-forward --address 127.0.0.1 svc/api-gateway 8080:8080
```

In a second PowerShell terminal, run the [example API flow](API_REFERENCE.md#example-api-flow-powershell-7) against `http://localhost:8080` once. It creates a unique synthetic customer and account, deposits 25.50 and reads the authoritative balance. Confirm the response contains balance 25.50. If a monetary response is uncertain, keep the same exact request body and idempotency key; do not create a new key just to retry. The Account mirror may converge later. SMTP retries are expected, not a failure of Kafka receipt. Do not use any existing customer data.

Stop the port-forward with Ctrl+C. For observability, optional read-only UI/API access uses the same dedicated context and a separate loopback port-forward (one command at a time; stop each with Ctrl+C):

```powershell
# Prometheus: http://127.0.0.1:9090
Kube port-forward --address 127.0.0.1 svc/prometheus 9090:9090
# Grafana: http://127.0.0.1:3000 (admin and the generated password)
Kube port-forward --address 127.0.0.1 svc/grafana 3000:3000
# Jaeger: http://127.0.0.1:16686
Kube port-forward --address 127.0.0.1 svc/jaeger 16686:16686
```

Use the Grafana password generated above for this local session without posting it in logs or saving it in source control. Prometheus and Jaeger have no production authentication or isolation in this profile. Do not expose them outside loopback.

## 6. Cleanup and retention

Stop all tutorial port-forwards before cleanup. If you want to inspect Helm uninstall retention, uninstall the release and inspect the PVCs first; it does not delete the external Secret or namespace. This step is destructive to the running workloads, so do not execute it against another environment.

```powershell
if ($UseHelm) {
    H uninstall petrosbank --wait=watcher --timeout 10m
    Kube get pvc
}
```

Deleting the entire tutorial cluster destroys its local volumes and all synthetic data. After verifying the cluster name from step 1, explicitly opt in to deletion. Do not delete the namespace or claim objects if you intend to preserve data.

```powershell
if ($Cluster -notmatch '^petrosbank-guide-[0-9a-f]{12}$' -or $CTX -ne "kind-$Cluster") { throw 'Unexpected tutorial cluster identity.' }
if ($KCFG -ne (Join-Path ([IO.Path]::GetTempPath()) "$Cluster.kubeconfig")) { throw 'Unexpected kubeconfig path.' }
if ((Read-Host "Type $Cluster to destroy only this synthetic cluster") -cne $Cluster) { throw 'Cleanup cancelled.' }
Invoke-Native kind delete cluster --name $Cluster --kubeconfig $KCFG
if (Test-Path -LiteralPath $KCFG) { Remove-Item -LiteralPath $KCFG }
if (Get-Variable GrafanaPassword -ErrorAction SilentlyContinue) { Remove-Variable GrafanaPassword }
```

The uniquely tagged application and agent images remain in Docker for inspection. No image or volume pruning is performed. If an earlier step failed, use the same explicit context to inspect the failure, then clean up only your own cluster. See [Troubleshooting](TROUBLESHOOTING.md), [Resilience](RESILIENCE.md) and the [chart guide](../helm/petrosbank/README.md). Never bypass probes or authorization to obtain a successful smoke result.
