# Repository-native full regression derived from the verified Commit 74 suite.
# Run in a separate PowerShell 7 process on a disposable Windows AMD64 workstation.
[CmdletBinding()]
param(
    [switch]$ConfirmDisposableRun,
    [string]$LogDirectory
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
if (-not $ConfirmDisposableRun) {
    throw 'Read docs/TESTING.md first. Pass -ConfirmDisposableRun only for a local disposable run.'
}
Set-Location (Split-Path -Parent $PSScriptRoot)
if (-not $IsWindows -or [Runtime.InteropServices.RuntimeInformation]::OSArchitecture.ToString() -ne 'X64' -or $PSVersionTable.PSVersion.Major -lt 7) {
    throw 'Full runtime suite requires Windows AMD64 and PowerShell 7.'
}
foreach ($cmd in @('git','python','docker','curl.exe','java')) {
    if (-not (Get-Command $cmd -CommandType Application -ErrorAction SilentlyContinue)) { throw "Required tool missing: $cmd" }
}
# Fail closed on remote Docker contexts or datasource/testcontainer overrides.
if ($env:DOCKER_HOST -or $env:DOCKER_CONTEXT) { throw 'Unset Docker host/context overrides for this local-only suite.' }
$dockerContext = (& docker context show).Trim()
if ($LASTEXITCODE -ne 0 -or -not $dockerContext) { throw 'Cannot determine Docker context.' }
$dockerEndpoint = (& docker context inspect --format '{{.Endpoints.docker.Host}}' $dockerContext).Trim()
if ($LASTEXITCODE -ne 0 -or $dockerEndpoint -notmatch '^npipe:////\./pipe/[^/]+$') { throw 'Only a local Windows Docker named-pipe endpoint is supported.' }
$overrides = @(Get-ChildItem Env: | Where-Object { $_.Name -match '^(SPRING_|TESTCONTAINERS_|MAVEN_ARGS$|JDK_JAVA_OPTIONS$|JAVA_TOOL_OPTIONS$|_JAVA_OPTIONS$)' })
if ($overrides.Count -ne 0) { throw 'Remove Spring, Testcontainers, Maven argument and JVM environment overrides before running this suite.' }
# Use a private, fresh run log directory; never overwrite existing logs.
if (-not $LogDirectory) {
    $LogDirectory = Join-Path $env:LOCALAPPDATA ('PetrosBank/runs/' + [guid]::NewGuid().ToString('N'))
}
$LogDirectory = [IO.Path]::GetFullPath($LogDirectory)
$repoRoot = [IO.Path]::GetFullPath((Get-Location).Path).TrimEnd('\','/')
if ($LogDirectory.TrimEnd('\','/') -ieq $repoRoot -or $LogDirectory.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)) {
    throw 'Keep run logs outside the repository so Maven clean cannot remove them.'
}
if (Test-Path -LiteralPath $LogDirectory) { throw 'Choose a new log directory (it already exists).' }
New-Item -ItemType Directory -Path $LogDirectory | Out-Null
Write-Host "Runtime verification logs: $LogDirectory"
function Get-SourceFingerprint {
    $value = @(& python -B scripts/check_runtime_results.py --fingerprint)
    if ($LASTEXITCODE -ne 0 -or $value.Count -ne 1 -or $value[0] -notmatch '^[a-f0-9]{64}$') { throw 'Source fingerprint failed' }
    return $value[0]
}
$sourceFingerprint = Get-SourceFingerprint
function Assert-SourceUnchanged {
    if ((Get-SourceFingerprint) -cne $sourceFingerprint) { throw 'Source files changed during verification; results cannot be accepted.' }
}
Write-Host "Source SHA256 fingerprint: $sourceFingerprint"
Write-Host '=== KUBERNETES TOOLCHAIN PREFLIGHT ===' -ForegroundColor Cyan
$dockerOS = (& docker info --format '{{.OSType}}').Trim()
if ($LASTEXITCODE -ne 0 -or $dockerOS -ne 'linux') { throw 'Docker Desktop must be running in Linux container mode.' }
$cgroupVersion = (& docker info --format '{{.CgroupVersion}}').Trim()
if ($LASTEXITCODE -ne 0 -or $cgroupVersion -ne '2') { throw 'Kubernetes 1.37 kind node requires Docker cgroup v2.' }
$memory = (& docker info --format '{{.MemTotal}}').Trim()
if ($LASTEXITCODE -ne 0 -or $memory -notmatch '^\d+$' -or [long]$memory -lt 7GB) { throw 'Provide at least 7 GiB of Docker Engine memory for this local full stack.' }
$runningPreflight = @(docker ps -q)
if ($LASTEXITCODE -ne 0 -or $runningPreflight.Count -ne 0) { throw 'Stop existing running containers yourself. No existing project was stopped.' }
# Verify fixed loopback ports before starting any service. This is a preflight, not a reservation.
foreach ($port in @(3000,5433,5434,5435,5436,6379,8080,8081,8082,8083,8084,8761,9090,9092,16686)) {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,$port)
    try { $listener.ExclusiveAddressUse = $true; $listener.Start() }
    catch { throw "Required loopback port is not available: $port" }
    finally { $listener.Stop() }
}
# Use a private versioned tool cache. Never replace PATH or a system installation.
$toolDir = Join-Path $env:LOCALAPPDATA 'PetrosBank\tools\verification'
New-Item -ItemType Directory -Path $toolDir -Force | Out-Null
function Get-VerifiedTool([string]$Name,[string]$BinaryUrl,[string]$ChecksumUrl) {
    $destination = Join-Path $toolDir $Name
    $scratch = Join-Path $toolDir ([guid]::NewGuid().ToString('N'))
    $checksumFile = "$scratch.sha256"
    $binaryFile = "$scratch.download"
    try {
        & curl.exe --fail --location --silent --show-error --connect-timeout 20 --max-time 120 --retry 2 --output $checksumFile $ChecksumUrl
        if ($LASTEXITCODE -ne 0) { throw "Publisher checksum download failed: $Name" }
        $checksumText = Get-Content -LiteralPath $checksumFile -Raw
        $checksumMatch = [regex]::Match($checksumText,'(?im)^\s*([0-9a-f]{64})(?:\s+[^\r\n]*)?\s*$')
        if (-not $checksumMatch.Success) { throw "Invalid publisher SHA-256 file: $Name" }
        $expectedHash = $checksumMatch.Groups[1].Value.ToUpperInvariant()
        if (-not (Test-Path -LiteralPath $destination -PathType Leaf)) {
            & curl.exe --fail --location --silent --show-error --connect-timeout 20 --max-time 300 --retry 2 --output $binaryFile $BinaryUrl
            if ($LASTEXITCODE -ne 0) { throw "Tool download failed: $Name" }
            if ((Get-FileHash -LiteralPath $binaryFile -Algorithm SHA256).Hash -ne $expectedHash) { throw "Publisher checksum mismatch: $Name" }
            Move-Item -LiteralPath $binaryFile -Destination $destination
        }
        if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ne $expectedHash) { throw "Cached tool mismatch; inspect $destination manually" }
        Write-Host "Verified publisher SHA256: $Name = $expectedHash" -ForegroundColor Green
        return $destination
    } finally {
        Remove-Item -LiteralPath $checksumFile,$binaryFile -Force -ErrorAction SilentlyContinue
    }
}
$kindRelease = 'https://github.com/kubernetes-sigs/kind/releases/download/v0.33.0/kind-windows-amd64'
$kubectlRelease = 'https://dl.k8s.io/v1.37.0/bin/windows/amd64/kubectl.exe'
$kindExe = Get-VerifiedTool 'kind-v0.33.0.exe' $kindRelease "$kindRelease.sha256sum"
$kubectlExe = Get-VerifiedTool 'kubectl-v1.37.0.exe' $kubectlRelease "$kubectlRelease.sha256"
$kindVersion = (& $kindExe version) -join ' '
if ($LASTEXITCODE -ne 0 -or $kindVersion -notmatch '\bv0\.33\.0\b') { throw 'Unexpected kind binary version' }
$kubectlVersion = ((@(& $kubectlExe version --client -o json) -join "`n") | ConvertFrom-Json)
if ($LASTEXITCODE -ne 0 -or $kubectlVersion.clientVersion.gitVersion -ne 'v1.37.0') { throw 'Unexpected kubectl binary version' }
Write-Host "kind: $kindVersion"
Write-Host "kubectl: $($kubectlVersion.clientVersion.gitVersion)"
Write-Host 'KUBERNETES TOOLCHAIN PREFLIGHT PASSED' -ForegroundColor Green
Write-Host '=== HELM TOOLCHAIN PREFLIGHT ===' -ForegroundColor Cyan
$helmArchiveUrl = 'https://get.helm.sh/helm-v4.3.2-windows-amd64.zip'
$helmArchive = Get-VerifiedTool 'helm-v4.3.2-windows-amd64.zip' $helmArchiveUrl "$helmArchiveUrl.sha256sum"
if ((Get-FileHash -LiteralPath $helmArchive -Algorithm SHA256).Hash -ne '77C5C782AAEF1ABBFAFE75B88412D2B6DF8E4A36D14522273397F0D02C6ECC29') { throw 'Helm pinned publisher archive digest mismatch' }
# Re-extract only the expected executable from the verified archive; never trust an old cached exe.
$helmExe = Join-Path $toolDir 'helm-v4.3.2.exe'
$zip = [IO.Compression.ZipFile]::OpenRead($helmArchive)
try {
    $entry = @($zip.Entries | Where-Object { $_.FullName -ceq 'windows-amd64/helm.exe' })
    if ($entry.Count -ne 1 -or $entry[0].Length -le 0) { throw 'Expected Helm executable not found in verified archive' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry[0],$helmExe,$true)
} finally { $zip.Dispose() }
$helmVersion = (& $helmExe version --short) -join ' '
if ($LASTEXITCODE -ne 0 -or $helmVersion -notmatch '\bv4\.3\.2\b') { throw 'Unexpected Helm binary version' }
Write-Host "Helm: $helmVersion"
Write-Host 'HELM TOOLCHAIN PREFLIGHT PASSED' -ForegroundColor Green


$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$downloads = $LogDirectory
$buildLog = Join-Path $downloads "petrosbank-runtime-build-$stamp.log"
$dockerLog = Join-Path $downloads "petrosbank-runtime-docker-$stamp.log"
$project = 'petrosbank-runtime-compose-' + [guid]::NewGuid().ToString('N').Substring(0,8)
$runtimeLog = Join-Path $downloads "$project-runtime.log"
$diagnosticLog = Join-Path $downloads "$project-failure-diagnostics.log"
$composeFile = Join-Path (Get-Location) 'docker-compose.yml'
$monitorFile = Join-Path (Get-Location) 'docker-compose.observability.yml'
$stackFile = Join-Path (Get-Location) 'docker-compose.monitoring.yml'
$tracingFile = Join-Path (Get-Location) 'docker-compose.tracing.yml'
$envFile = Join-Path ([IO.Path]::GetTempPath()) "$project.env"
$started = $false
$transcribing = $false
$saved = @{}
function Require($Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}
function Compose {
    & docker @composeArgs @args
    if ($LASTEXITCODE -ne 0) { throw "Compose command failed ($LASTEXITCODE)" }
}
function Sql([string]$Service,[string]$Database,[string]$Query) {
    $result = @(Compose 'exec' '-T' $Service 'psql' '-X' '-v' 'ON_ERROR_STOP=1' '-Atq' '-U' 'postgres' '-d' $Database '-c' $Query)
    return ($result -join "`n").Trim()
}
function TxSql([string]$Query) { Sql 'transaction-db' 'transactiondb' $Query }
function AccountSql([string]$Query) { Sql 'account-db' 'accountdb' $Query }
function InboxSql([string]$Query) { Sql 'notification-db' 'notificationdb' $Query }
function Publish-Records([string]$Key, [string[]]$Payloads) {
    $records = @($Payloads | ForEach-Object { "$Key|$_" })
    $records | & docker @composeArgs 'exec' '-T' 'kafka' '/opt/kafka/bin/kafka-console-producer.sh' '--bootstrap-server' 'localhost:29092' '--topic' 'transaction-events' '--property' 'parse.key=true' '--property' 'key.separator=|' '--producer-property' 'acks=all'
    if ($LASTEXITCODE -ne 0) { throw 'Kafka test publication failed' }
}
function Wait-Until([string]$Label,[scriptblock]$Condition,[int]$Seconds=120) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        if (& $Condition) { Write-Host "[PASS] $Label" -ForegroundColor Green; return }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out: $Label"
}
function Healthy([string]$Service) {
    $id = @(Compose 'ps' '-q' $Service)
    if ($id.Count -ne 1) { return $false }
    $state = & docker inspect --format '{{.State.Health.Status}}' $id[0]
    if ($LASTEXITCODE -ne 0) { throw 'Docker inspect failed' }
    return ($state -eq 'healthy')
}
function Post([string]$Url,[hashtable]$Body,[hashtable]$Headers=@{}) {
    Invoke-RestMethod -Uri $Url -Method Post -ContentType 'application/json' -Headers $Headers -Body ($Body | ConvertTo-Json -Depth 8 -Compress) -TimeoutSec 30
}
function Update-TestAuthorization([hashtable]$Headers) {
    # Use a conservative elapsed-time threshold; never extend the server-side lifetime.
    if (([DateTime]::UtcNow - $script:testAccessIssuedAt).TotalSeconds -lt 600) { return }
    if (-not $script:testRefreshToken) { throw 'Missing refresh token for verification session' }
    $requestStarted = [DateTime]::UtcNow
    # Rotation is a one-shot operation: do not automatically retry on ambiguous failure.
    $renewed = Post 'http://localhost:8081/api/v1/users/refresh-token' @{refreshToken=$script:testRefreshToken}
    if (-not $renewed.accessToken -or -not $renewed.refreshToken -or $renewed.refreshToken -ceq $script:testRefreshToken -or $renewed.email -cne $email) {
        throw 'Invalid rotated authentication response'
    }
    $script:testRefreshToken = [string]$renewed.refreshToken
    $script:testAccessIssuedAt = $requestStarted
    # Preserve Idempotency-Key and all other request headers.
    $Headers['Authorization'] = "Bearer $($renewed.accessToken)"
    Write-Host 'Verification session renewed via refresh token rotation (15-minute access token limit retained)'
}
function Prom-Query([string]$Expression, [string]$At = '') {
    $url = 'http://127.0.0.1:9090/api/v1/query?query=' + [uri]::EscapeDataString($Expression)
    if ($At) { $url += '&time=' + [uri]::EscapeDataString($At) }
    $response = Invoke-RestMethod -Uri $url -TimeoutSec 15
    if ($response.status -ne 'success' -or $response.data.resultType -ne 'vector') { throw 'Unexpected Prometheus query response' }
    return $response.data.result
}
function Test-PromValue([string]$Expression,[double]$Expected) {
    $samples = @(Prom-Query $Expression)
    if ($samples.Count -ne 1) { return $false }
    $sample = [double]::Parse([string]$samples[0].value[1],[Globalization.CultureInfo]::InvariantCulture)
    return ($sample -eq $Expected)
}
function Test-Alert([string]$Name,[string]$Application,[string]$Queue='', [bool]$Firing=$true) {
    $selector = 'ALERTS{alertname="' + $Name + '",application="' + $Application + '"'
    if ($Queue) { $selector += ',queue="' + $Queue + '"' }
    if ($Firing) { $selector += ',alertstate="firing"' }
    $selector += '}'
    $samples = @(Prom-Query $selector)
    if ($Firing) { return ($samples.Count -eq 1 -and $samples[0].value[1] -eq '1') }
    return ($samples.Count -eq 0)
}
function Grafana-Get([string]$Path) {
    return (Invoke-RestMethod -Uri "http://127.0.0.1:3000$Path" -Headers $grafanaHeaders -TimeoutSec 15)
}
function Test-Trace([string]$Mode,[string]$TraceId='', [string]$SpanId='') {
    $arguments = @('-B','scripts/check_traces.py',$Mode)
    if ($TraceId) { $arguments += @('--trace-id',$TraceId) }
    if ($SpanId) { $arguments += @('--span-id',$SpanId) }
    $result = @(& python @arguments 2>&1)
    $code = $LASTEXITCODE
    if ($code -eq 0) { $result | ForEach-Object { Write-Host $_ }; return $true }
    if ($code -eq 2) {
        $result | ForEach-Object { Write-Host $_ }
        if (($result -join ' ') -match 'HTTP (400|401|403|404|405|501)\)') { throw 'Jaeger v3 query rejected; see HTTP status above' }
    }
    if ($code -notin @(1,2)) { throw "Unexpected trace verifier exit code $code" }
    return $false
}
function Trace-Headers([hashtable]$Original,[string]$TraceId,[string]$CorrelationId) {
    $h = @{} + $Original
    $parent = [guid]::NewGuid().ToString('N').Substring(0,16)
    $h['traceparent'] = "00-$TraceId-$parent-01"
    $h['X-Correlation-ID'] = $CorrelationId
    return $h
}
function Test-BalanceResponse([hashtable]$Headers) {
    try {
        $response = Invoke-RestMethod -Uri "http://localhost:8080/api/v1/transactions/balance/$number" -Headers $Headers -TimeoutSec 20
        return ([long]$response.accountNumber -eq $number -and [decimal]$response.balance -eq 30.50)
    } catch { return $false }
}
function Test-TraceLog([string]$TraceId,[string]$CorrelationId) {
    # Capture log output in memory only. Do not copy raw trace/log attributes into the transcript.
    $logLines = @(Compose 'logs' '--no-color' '--tail' '500' 'transaction-service')
    $pattern = '\[correlationId=' + [regex]::Escape($CorrelationId) + '\] \[traceId=' + [regex]::Escape($TraceId) + '\] \[spanId=([0-9a-f]{16})\]'
    foreach ($line in $logLines) {
        $match = [regex]::Match([string]$line,$pattern)
        if ($match.Success -and (Test-Trace 'transaction-log' $TraceId $match.Groups[1].Value)) { return $true }
    }
    return $false
}
function Scrape([string]$Service) {
    return ((@(Compose 'exec' '-T' 'api-gateway' 'curl' '-fsS' '--max-time' '20' '-H' 'Accept: text/plain; version=0.0.4' "http://${Service}:9091/actuator/prometheus")) -join "`n")
}
function Read-QueueMetric([string]$Service,[string]$Queue,[string]$Kind,[string]$ScrapeText) {
    $name = "petrosbank_delivery_$Kind"
    $queueTag = 'queue="' + $Queue + '"'
    $appTag = 'application="' + $Service + '"'
    $lines = @($ScrapeText -split '\r?\n' | Where-Object {
        $_.StartsWith("${name}{") -and $_.Contains($queueTag) -and $_.Contains($appTag)
    })
    if ($lines.Count -ne 1) { throw "Missing or ambiguous metric: $Service $Queue $Kind" }
    $sampleMatch = [regex]::Match($lines[0], '^.+\}\s+([^\s]+)(?:\s+\d+)?\s*$')
    if (-not $sampleMatch.Success) { throw "Invalid metric sample: $Service $Queue $Kind" }
    $sample = [double]::Parse($sampleMatch.Groups[1].Value, [Globalization.CultureInfo]::InvariantCulture)
    if ([double]::IsNaN($sample) -or [double]::IsInfinity($sample)) { throw "Unknown metric: $Service $Queue $Kind" }
    return $sample
}
function QueueMetric([string]$Service,[string]$Queue,[string]$Kind) {
    return (Read-QueueMetric $Service $Queue $Kind (Scrape $Service))
}
function Test-InboxMetrics {
    # These are service-wide gauges, not per-event gauges. Registration and account creation also publish events.
    # Bracket one HTTP scrape with two database snapshots; retry if the asynchronous queue changes.
    $query = 'SELECT count(*) FILTER (WHERE delivered_at IS NULL), count(*) FILTER (WHERE delivered_at IS NULL AND attempts > 0) FROM notification_inbox'
    $before = InboxSql $query
    $scrape = Scrape 'notification-service'
    $pending = Read-QueueMetric 'notification-service' 'notification_inbox' 'pending' $scrape
    $retrying = Read-QueueMetric 'notification-service' 'notification_inbox' 'retrying' $scrape
    $after = InboxSql $query
    if ($before -notmatch '^([0-9]+)\|([0-9]+)$' -or $after -notmatch '^([0-9]+)\|([0-9]+)$') {
        throw 'Invalid notification inbox aggregate query result'
    }
    $counts = $after -split '\|'
    $expectedPending = [long]$counts[0]
    $expectedRetrying = [long]$counts[1]
    Write-Host "Inbox aggregate audit: SQL before=$before; SQL after=$after; scrape pending=$pending; retrying=$retrying"
    return ($before -ceq $after -and $expectedPending -ge 1 -and $expectedRetrying -ge 1 -and $pending -eq $expectedPending -and $retrying -eq $expectedRetrying)
}
function Require-Queue([string]$Service,[string]$Queue,[double]$Pending,[double]$Retrying,[string]$Label) {
    Require (((QueueMetric $Service $Queue 'pending') -eq $Pending) -and ((QueueMetric $Service $Queue 'retrying') -eq $Retrying)) $Label
}
try {
    Write-Host '=== DOCUMENTATION AND VERIFICATION TOOLING GATES ===' -ForegroundColor Cyan
    & python -B -m unittest discover -s scripts -p 'test_check_documentation.py' 2>&1 | Tee-Object -FilePath $buildLog
    if ($LASTEXITCODE -ne 0) { throw 'Documentation tests failed' }
    & python -B -m unittest discover -s scripts -p 'test_check_runtime_results.py' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Runtime inventory tests failed' }
    & python -B scripts/check_documentation.py --render-mermaid 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Documentation or Mermaid gate failed' }
    Write-Host '=== FULL MAVEN VERIFICATION ==='  -ForegroundColor Cyan
    & .\user-service\mvnw.cmd -version 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Maven toolchain failed' }
    & .\user-service\mvnw.cmd -B -ntp --fail-at-end clean verify '-DskipITs=false' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Maven verification failed' }
    & python scripts/check-test-reports.py 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Test report gate failed' }

    Write-Host '=== KUBERNETES STRUCTURAL GATE ===' -ForegroundColor Cyan
    & python -B scripts/check_kubernetes.py 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Kubernetes structural gate failed' }
    & python -B -m unittest discover -s scripts -p 'test_check_kubernetes.py' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Kubernetes fixture tests failed' }
    & python -B -m unittest discover -s scripts -p 'test_check_helm.py' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Helm reference tests failed' }
    & python -B -m unittest discover -s scripts -p 'test_check_observability.py' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Observability profile tests failed' }
    & python -B scripts/check_helm.py --helm $helmExe 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Helm lint, render, schema and package verification failed' }

    Write-Host '=== TRACE VERIFIER AND VERSIONED AGENT ===' -ForegroundColor Cyan
    $agentOutput = Join-Path (Get-Location) 'target/tracing'
    & .\user-service\mvnw.cmd -N -B -ntp -C 'org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy' '-Dartifact=io.opentelemetry.javaagent:opentelemetry-javaagent:2.33.1:jar' "-DoutputDirectory=$agentOutput" 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'OpenTelemetry agent resolution failed' }
    & python -B scripts/check-tracing-agent.py 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'OpenTelemetry agent integrity gate failed' }
    & python -B -m unittest discover -s scripts -p 'test_check_traces.py' 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Trace verifier fixture tests failed' }

    Write-Host '=== NON-ROOT TRACING AGENT IMAGE GATE (BEFORE RUNTIME) ===' -ForegroundColor Cyan
    $agentJar = Join-Path $agentOutput 'opentelemetry-javaagent-2.33.1.jar'
    $agentHash = (Get-FileHash -LiteralPath $agentJar -Algorithm SHA256).Hash
    & docker build --pull=false -f 'k8s/observability/agent.Dockerfile' -t 'petrosbank-local/otel-agent:2.33.1' $agentOutput 2>&1 | Tee-Object -FilePath $buildLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Local tracing agent image build or non-root build-time access check failed' }
    $agentImageUser = (& docker image inspect --format '{{.Config.User}}' 'petrosbank-local/otel-agent:2.33.1') -join ''
    if ($LASTEXITCODE -ne 0 -or $agentImageUser -cne '10001:10001') { throw 'Agent image default user mismatch' }
    $imageHash = @(& docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --entrypoint /bin/sh 'petrosbank-local/otel-agent:2.33.1' -ec 'test "$(id -u)" = 10001 && test "$(id -g)" = 10001 && test -x /agent && test ! -w /agent && test -r /agent/opentelemetry-javaagent.jar && test ! -w /agent/opentelemetry-javaagent.jar && sha256sum /agent/opentelemetry-javaagent.jar')
    $hashExit = $LASTEXITCODE
    if ($hashExit -ne 0 -or $imageHash.Count -ne 1 -or $imageHash[0] -ine "$agentHash  /agent/opentelemetry-javaagent.jar") {
        # Diagnostic only, still the default non-root user; no root override.
        & docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --entrypoint /bin/sh 'petrosbank-local/otel-agent:2.33.1' -c 'id; ls -ld /agent /agent/opentelemetry-javaagent.jar' 2>&1 | Tee-Object -FilePath $buildLog -Append
        throw "Agent image non-root access or SHA-256 check failed (exit $hashExit)"
    }
    $agentImageId = (& docker image inspect --format '{{.Id}}' 'petrosbank-local/otel-agent:2.33.1') -join ''
    if ($LASTEXITCODE -ne 0 -or $agentImageId -notmatch '^sha256:[0-9a-f]{64}$') { throw 'Agent image identity verification failed' }
    "Non-root agent image integrity: PASSED; SHA256=$agentHash; image=$agentImageId" | Tee-Object -FilePath $buildLog -Append

    Write-Host '=== ISOLATED COMPOSE BUILD ==='  -ForegroundColor Cyan
    $running = @(docker ps -q)
    if ($LASTEXITCODE -ne 0) { throw 'Docker unavailable' }
    if ($running.Count -ne 0) { throw 'Stop running containers yourself before this disposable fixed-port test. No existing project was stopped.' }
    $values = @{
        JWT_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(64))
        PETROSBANK_INTERNAL_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
        JWT_ACCESS_TOKEN_EXPIRATION_MS = '900000' # respect the enforced maximum of 15 minutes
        DB_USER = 'postgres'
        DB_PASS = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)).ToLowerInvariant()
        REDIS_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
        REDIS_IMAGE = 'redis:8.12.2-alpine'
        MAIL_USERNAME = 'outbox@example.invalid'
        MAIL_PASSWORD = 'dummy'
        MAIL_HOST = '127.0.0.1'
        MAIL_PORT = '1'
        GRAFANA_ADMIN_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
        # Deterministically accumulate a pending version before enabling the relay during an outage.
        TRANSACTION_PROJECTION_ENABLED = 'false'
    }
    foreach ($name in $values.Keys) {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name,'Process')
        [Environment]::SetEnvironmentVariable($name,[string]$values[$name],'Process')
    }
    $values.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" } | Set-Content -LiteralPath $envFile -Encoding utf8NoBOM
    $composeArgs = @('compose','--project-name',$project,'--env-file',$envFile,'-f',$composeFile,'-f',$monitorFile,'-f',$stackFile,'-f',$tracingFile)
    $existing = @(docker ps -aq --filter "label=com.docker.compose.project=$project")
    if ($LASTEXITCODE -ne 0 -or $existing.Count -ne 0) { throw 'Disposable project name is not fresh' }
    & docker compose --project-name $project --env-file $envFile -f $composeFile config --quiet 2>&1 | Tee-Object -FilePath $dockerLog
    if ($LASTEXITCODE -ne 0) { throw 'Default Compose validation failed' }
    Compose 'config' '--quiet' 2>&1 | Tee-Object -FilePath $dockerLog -Append
    & docker compose --project-name $project --env-file $envFile -f $composeFile -f $monitorFile config --quiet 2>&1 | Tee-Object -FilePath $dockerLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Metrics-only Compose validation failed' }
    & docker compose --project-name $project --env-file $envFile -f $composeFile -f $monitorFile -f $stackFile config --quiet 2>&1 | Tee-Object -FilePath $dockerLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Monitoring-only Compose validation failed' }
    Compose '--parallel' '2' 'build'  2>&1 | Tee-Object -FilePath $dockerLog -Append
    # Mark project for cleanup before compose run creates its project network.
    $started = $true
    Compose 'pull' 'prometheus' 'grafana' 'jaeger' 2>&1 | Tee-Object -FilePath $dockerLog -Append
    Compose 'run' '--rm' '--no-deps' '--entrypoint' '/bin/promtool' 'prometheus' 'check' 'config' '/etc/petrosbank/prometheus.yml' 2>&1 | Tee-Object -FilePath $dockerLog -Append
    Compose 'run' '--rm' '--no-deps' '--entrypoint' '/bin/promtool' '--workdir' '/etc/petrosbank' 'prometheus' 'test' 'rules' 'alerts.test.yml' 2>&1 | Tee-Object -FilePath $dockerLog -Append
    & python scripts/check-monitoring-dashboards.py 2>&1 | Tee-Object -FilePath $dockerLog -Append
    if ($LASTEXITCODE -ne 0) { throw 'Dashboard configuration gate failed' }
    Start-Transcript -Path $runtimeLog | Out-Null
    $transcribing = $true
    Write-Host "=== DISPOSABLE PROJECT $project ===" -ForegroundColor Cyan
    $started = $true
    $coreServices = @('kafka','redis','eureka-server','api-gateway','user-service','user-db','account-service','account-db','transaction-service','transaction-db','notification-service','notification-db')
    Compose 'up' '-d' '--wait' '--wait-timeout' '600' @coreServices
    $containers = @(Compose 'ps' '-q')
    Require ($containers.Count -eq 12) 'Exactly 12 running containers'
    foreach ($id in $containers) {
        $state = docker inspect --format '{{.State.Health.Status}}' $id
        if ($LASTEXITCODE -ne 0 -or $state -ne 'healthy') { throw "Unhealthy container $id" }
    }
    Require $true 'All 12 containers healthy'
    Require ((TxSql "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2','3','4','5')") -eq '5') 'Flyway V1-V5 applied'
    Require ((TxSql 'SELECT count(*) FROM transaction_outbox') -eq '0') 'Empty outbox on fresh stack'
    Require ((AccountSql "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2')") -eq '2') 'Account Flyway V1-V2 applied'
    Require ((TxSql 'SELECT count(*) FROM balance_projection') -eq '0') 'Empty balance projection on fresh stack'
    Require ((InboxSql "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2')") -eq '2') 'Notification Flyway V1-V2 applied'
    Require ((InboxSql 'SELECT count(*) FROM notification_inbox') -eq '0') 'Empty notification inbox on fresh stack'
    Write-Host '=== PRIVATE MANAGEMENT LISTENERS AND INITIAL METRICS ===' -ForegroundColor Cyan
    $appPorts = [ordered]@{'api-gateway'=8080;'user-service'=8081;'account-service'=8082;'transaction-service'=8083;'notification-service'=8084;'eureka-server'=8761}
    foreach ($service in $appPorts.Keys) {
        $scrape = Scrape $service
        $jvm = @($scrape -split '\r?\n' | Where-Object { $_.StartsWith('jvm_memory_used_bytes{') -and $_.Contains('application="' + $service + '"') })
        Require ($jvm.Count -gt 0) "$service exports application-tagged JVM metrics to a Compose peer"
        $peerHealth = ((@(Compose 'exec' '-T' 'api-gateway' 'curl' '-fsS' '--max-time' '15' "http://${service}:9091/actuator/health")) -join '') | ConvertFrom-Json
        Require ($peerHealth.status -eq 'UP' -and -not $peerHealth.PSObject.Properties['components']) "$service private management health is UP without details"
        $id = @(Compose 'ps' '-q' $service)
        if ($id.Count -ne 1) { throw "Missing service container: $service" }
        $bindings = & docker inspect --format '{{json .HostConfig.PortBindings}}' $id[0]
        if ($LASTEXITCODE -ne 0) { throw 'Docker inspect failed' }
        Require ($bindings -notmatch '"9091/tcp"') "$service management port is not published to host"
        $appProbe = Invoke-WebRequest -Uri "http://localhost:$($appPorts[$service])/actuator/prometheus" -SkipHttpErrorCheck -TimeoutSec 15
        Require ($appProbe.StatusCode -in @(401,403,404)) "$service application port does not expose metrics"
        $envProbe = ((@(Compose 'exec' '-T' 'api-gateway' 'curl' '-sS' '--max-time' '15' '-o' '/dev/null' '-w' '%{http_code}' "http://${service}:9091/actuator/env")) -join '').Trim()
        Require ($envProbe -in @('401','403','404')) "$service environment endpoint remains unavailable"
    }
    Require-Queue 'transaction-service' 'transaction_outbox' 0 0 'Fresh transaction outbox gauges are zero'
    Require-Queue 'transaction-service' 'balance_projection' 0 0 'Fresh balance projection gauges are zero'
    Require-Queue 'notification-service' 'notification_inbox' 0 0 'Fresh notification inbox gauges are zero'
    Write-Host '=== PROMETHEUS AND GRAFANA COLLECTION ===' -ForegroundColor Cyan
    Compose 'up' '-d' '--no-deps' '--wait' '--wait-timeout' '300' 'prometheus' 'grafana'
    Require (@(Compose 'ps' '-q').Count -eq 14) 'Monitoring overlay adds exactly two containers'
    Require ((Healthy 'prometheus') -and (Healthy 'grafana')) 'Both monitoring containers healthy'
    foreach ($monitor in @('prometheus','grafana')) {
        $id = @(Compose 'ps' '-q' $monitor)
        $bindings = (& docker inspect --format '{{json .HostConfig.PortBindings}}' $id[0]) | ConvertFrom-Json -AsHashtable
        if ($LASTEXITCODE -ne 0) { throw 'Monitoring port inspection failed' }
        $port = if ($monitor -eq 'prometheus') { '9090' } else { '3000' }
        Require ($bindings.Count -eq 1 -and @($bindings["$port/tcp"]).Count -eq 1 -and $bindings["$port/tcp"][0].HostIp -eq '127.0.0.1' -and $bindings["$port/tcp"][0].HostPort -eq $port) "$monitor is published on loopback only"
        $mounts = (& docker inspect --format '{{json .Mounts}}' $id[0]) | ConvertFrom-Json
        if ($LASTEXITCODE -ne 0) { throw 'Monitoring volume inspection failed' }
        $dest = if ($monitor -eq 'prometheus') { '/prometheus' } else { '/var/lib/grafana' }
        Require (@($mounts | Where-Object { $_.Type -eq 'volume' -and $_.Destination -eq $dest -and $_.RW }).Count -eq 1) "$monitor uses a persistent named data volume"
    }
    Wait-Until 'Prometheus collects six healthy application targets with exact application identities' {
        $up = @(Prom-Query 'up{job="petrosbank-applications"}')
        $actualApps = @($up | ForEach-Object { $_.metric.application } | Sort-Object)
        $expectedApps = @($appPorts.Keys | Sort-Object)
        return ($up.Count -eq 6 -and ($actualApps -join '|') -ceq ($expectedApps -join '|') -and @($up | Where-Object { $_.value[1] -ne '1' }).Count -eq 0)
    } 120
    Wait-Until 'Prometheus self-scrape is healthy' { Test-PromValue 'up{job="prometheus"}' 1 } 90
    Wait-Until 'Prometheus stores application-tagged JVM metrics for all six services' { Test-PromValue 'count(count by(application) (jvm_memory_used_bytes{job="petrosbank-applications"}))' 6 } 90
    Wait-Until 'Prometheus collects six zero-valued fresh queue gauges' {
        $q = @(Prom-Query '{__name__=~"petrosbank_delivery_pending|petrosbank_delivery_retrying",job="petrosbank-applications"}')
        return ($q.Count -eq 6 -and @($q | Where-Object { $_.value[1] -ne '0' }).Count -eq 0)
    } 90
    $ruleResponse = Invoke-RestMethod -Uri 'http://127.0.0.1:9090/api/v1/rules' -TimeoutSec 15
    $rules = @($ruleResponse.data.groups | ForEach-Object { $_.rules })
    $expectedRules = @('PetrosBankServiceDown','PetrosBankDeliveryRetrying','PetrosBankDeliveryBacklog','PetrosBankDeliveryMetricUnknown','PetrosBankDeliveryMetricMissing') | Sort-Object
    Require ($ruleResponse.status -eq 'success' -and $rules.Count -eq 5 -and (@($rules.name | Sort-Object) -join '|') -ceq ($expectedRules -join '|')) 'All five alert rules loaded from version-controlled configuration'
    Wait-Until 'All five alert rules evaluate without errors' {
        $r = Invoke-RestMethod -Uri 'http://127.0.0.1:9090/api/v1/rules' -TimeoutSec 15
        $rr = @($r.data.groups | ForEach-Object { $_.rules })
        return ($rr.Count -eq 5 -and @($rr | Where-Object { $_.health -ne 'ok' }).Count -eq 0)
    } 90
    $grafanaHeaders = @{Authorization=('Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:' + $values.GRAFANA_ADMIN_PASSWORD)))}
    $anon = Invoke-WebRequest -Uri 'http://127.0.0.1:3000/api/datasources/uid/petrosbank-prometheus' -SkipHttpErrorCheck -TimeoutSec 15
    Require ($anon.StatusCode -in @(401,403)) 'Grafana rejects unauthenticated data source access'
    $ds = Grafana-Get '/api/datasources/uid/petrosbank-prometheus'
    Require ($ds.uid -eq 'petrosbank-prometheus' -and $ds.type -eq 'prometheus' -and $ds.url -eq 'http://prometheus:9090') 'Grafana automatically provisions the expected Prometheus data source'
    foreach ($spec in @(@{Uid='petrosbank-services';Panels=6},@{Uid='petrosbank-delivery';Panels=4})) {
        $dash = Grafana-Get ('/api/dashboards/uid/' + $spec.Uid)
        Require ($dash.dashboard.uid -eq $spec.Uid -and $dash.meta.provisioned -eq $true -and @($dash.dashboard.panels).Count -eq $spec.Panels) "Grafana provisions $($spec.Uid) with $($spec.Panels) panels"
    }
    $proxy = Grafana-Get ('/api/datasources/proxy/uid/petrosbank-prometheus/api/v1/query?query=' + [uri]::EscapeDataString('sum(up{job="petrosbank-applications"})'))
    Require ($proxy.status -eq 'success' -and @($proxy.data.result).Count -eq 1 -and $proxy.data.result[0].value[1] -eq '6') 'Grafana queries real Prometheus data through its data source proxy'
    Write-Host '=== JAEGER AND OTLP INITIALIZATION ===' -ForegroundColor Cyan
    Compose 'up' '-d' '--no-deps' 'jaeger'
    Require (@(Compose 'ps' '-q').Count -eq 15) 'Tracing overlay adds exactly one more container'
    Wait-Until 'Jaeger query API is ready' { Test-Trace 'ready' } 180
    $jaegerId = @(Compose 'ps' '-q' 'jaeger')
    if ($jaegerId.Count -ne 1) { throw 'Jaeger container missing' }
    $bindings = (& docker inspect --format '{{json .HostConfig.PortBindings}}' $jaegerId[0]) | ConvertFrom-Json -AsHashtable
    if ($LASTEXITCODE -ne 0) { throw 'Jaeger port inspection failed' }
    Require ($bindings.Count -eq 1 -and $bindings.Contains('16686/tcp') -and @($bindings['16686/tcp']).Count -eq 1 -and $bindings['16686/tcp'][0].HostIp -eq '127.0.0.1' -and $bindings['16686/tcp'][0].HostPort -eq '16686') 'Jaeger UI is loopback-only and no OTLP ingestion port is published'
    foreach ($service in $appPorts.Keys) {
        $id = @(Compose 'ps' '-q' $service)
        if ($id.Count -ne 1) { throw 'Instrumented container missing' }
        $mounts = (& docker inspect --format '{{json .Mounts}}' $id[0]) | ConvertFrom-Json
        if ($LASTEXITCODE -ne 0) { throw 'Agent mount inspection failed' }
        $agent = @($mounts | Where-Object { $_.Destination -eq '/opt/petrosbank/opentelemetry-javaagent.jar' -and $_.Type -eq 'bind' -and $_.RW -eq $false })
        $envs = (& docker inspect --format '{{json .Config.Env}}' $id[0]) | ConvertFrom-Json
        if ($LASTEXITCODE -ne 0) { throw 'Agent environment inspection failed' }
        Require ($agent.Count -eq 1 -and $envs -ccontains 'JAVA_TOOL_OPTIONS=-javaagent:/opt/petrosbank/opentelemetry-javaagent.jar' -and $envs -ccontains "OTEL_SERVICE_NAME=$service" -and $envs -ccontains 'OTEL_TRACES_EXPORTER=otlp' -and $envs -ccontains 'OTEL_METRICS_EXPORTER=none' -and $envs -ccontains 'OTEL_LOGS_EXPORTER=none') "$service uses read-only versioned tracing agent with trace-only export"
        # Exercise each instrumented listener after the exporter becomes reachable.
        $null = Scrape $service
    }
    Wait-Until 'Jaeger receives trace spans from all six application identities' { Test-Trace 'services' } 180

    # Provision the test DLT explicitly; the original topic is single-partition in this development stack.
    Compose 'exec' '-T' 'kafka' '/opt/kafka/bin/kafka-topics.sh' '--bootstrap-server' 'localhost:29092' '--create' '--if-not-exists' '--topic' 'transaction-events.DLT' '--partitions' '1' '--replication-factor' '1'
    $email = "outbox-$([guid]::NewGuid().ToString('N'))@example.invalid"
    $password = 'Outbox-Test123!'
    $null = Post 'http://localhost:8081/api/v1/users/register' @{firstName='Outbox';lastName='Test';email=$email;password=$password;phone='99999999';roles=@('ROLE_USER')}
    $script:testAccessIssuedAt = [DateTime]::UtcNow
    $auth = Post 'http://localhost:8081/api/v1/users/login' @{email=$email;password=$password}
    if (-not $auth.accessToken -or -not $auth.refreshToken -or $auth.email -cne $email) { throw 'Invalid login response' }
    $script:testRefreshToken = [string]$auth.refreshToken
    $headers = @{ Authorization = "Bearer $($auth.accessToken)" }
    $auth = $null
    $accountTraceId = [guid]::NewGuid().ToString('N')
    $accountCorrelation = [guid]::NewGuid().ToString('N')
    $accountTraceHeaders = Trace-Headers $headers $accountTraceId $accountCorrelation
    $account = Post 'http://localhost:8082/api/v1/accounts' @{accountType='SAVINGS';accountName='Disposable outbox test'} $accountTraceHeaders
    $number = [long]$account.accountNumber
    if ($number -le 0) { throw 'Missing account number' }
    # Wait for the real inter-service Feign lookup: missing balance is expected before first mutation.
    Wait-Until 'Transaction Service can validate the new account' {
        try {
            $r = Invoke-WebRequest -Uri "http://localhost:8083/api/v1/transactions/balance/$number" -Headers $headers -SkipHttpErrorCheck -TimeoutSec 10
            return ($r.StatusCode -eq 404 -and $r.Content -match 'Account number does not exist')
        } catch { return $false }
    } 150
    Wait-Until 'Exact account creation trace connects HTTP server Kafka producer and Notification consumer' { Test-Trace 'account-kafka' $accountTraceId } 180
    Write-Host '=== KAFKA OUTAGE ==='  -ForegroundColor Cyan
    Compose 'stop' 'kafka'
    $kafkaId = @(Compose 'ps' '-a' '-q' 'kafka')
    if ($kafkaId.Count -ne 1) { throw 'Kafka container missing' }
    $kafkaState = docker inspect --format '{{.State.Running}}' $kafkaId[0]
    Require ($LASTEXITCODE -eq 0 -and $kafkaState -eq 'false') 'Kafka stopped'
    $headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $request = @{accountNumber=$number;amount=25.50;description='72A broker outage'}
    Update-TestAuthorization $headers
    $first = Post 'http://localhost:8083/api/v1/transactions/deposit' $request $headers
    Require ($first.status -eq 'COMPLETED' -and [decimal]$first.accountBalance -eq 25.50) 'Money commits while Kafka is down'
    $transactionId = [string]$first.transactionId
    if ($transactionId -notmatch '^TXN[0-9a-fA-F-]{36}$') { throw 'Unexpected transaction id format' }
    $eventId = TxSql "SELECT event_id FROM transaction_outbox WHERE transaction_id='$transactionId'"
    if ($eventId -notmatch '^[0-9a-fA-F-]{36}$') { throw 'Missing or invalid event identity' }
    Require ((TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$eventId' AND published_at IS NULL") -eq '1') 'Event persisted and pending'
    Wait-Until 'Relay records at least one failure without losing event' { (TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$eventId' AND attempts>0 AND published_at IS NULL") -eq '1' } 90
    Require-Queue 'transaction-service' 'transaction_outbox' 1 1 'Kafka outage is visible as one pending and retrying event'
    Wait-Until 'Prometheus observes one retrying outbox event during Kafka outage' { Test-PromValue 'petrosbank_delivery_retrying{job="petrosbank-applications",queue="transaction_outbox"}' 1 } 90
    Wait-Until 'Prometheus fires the real outbox retry alert during Kafka outage' { Test-Alert 'PetrosBankDeliveryRetrying' 'transaction-service' 'transaction_outbox' } 120
    Require-Queue 'transaction-service' 'balance_projection' 1 0 'Paused balance projection is visible as one pending intent'
    $httpMetrics = Scrape 'transaction-service'
    Require ($httpMetrics -match '(?m)^http_server_requests_seconds_count\{[^\r\n]*uri="/api/v1/transactions/deposit"') 'HTTP deposit request timer is exported with route template'
    Update-TestAuthorization $headers
    $replay = Post 'http://localhost:8083/api/v1/transactions/deposit' $request $headers
    Require ($replay.transactionId -eq $transactionId -and [decimal]$replay.accountBalance -eq 25.50) 'Idempotent replay returns original result'
    Require ((TxSql 'SELECT count(*) FROM transactions') -eq '1') 'One committed monetary transaction'
    Require ((TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1') 'One idempotency record'
    Require ((TxSql 'SELECT count(*) FROM transaction_outbox') -eq '1') 'One durable event'
    Require ([decimal](TxSql "SELECT balance FROM account_balances WHERE account_number=$number") -eq 25.50) 'Authoritative balance unchanged by replay'
    Write-Host '=== SERVICE RESTART AND BROKER RECOVERY ===' -ForegroundColor Cyan
    Compose 'stop' 'transaction-service'
    Require ((TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$eventId' AND published_at IS NULL") -eq '1') 'Event survives stopped Transaction Service'
    Compose 'start' 'kafka'
    Wait-Until 'Kafka healthy after restart' { Healthy 'kafka' } 240
    Compose 'start' 'transaction-service'
    Wait-Until 'Transaction Service healthy after restart' { Healthy 'transaction-service' } 240
    Wait-Until 'Same event receives broker acknowledgement and is marked published' { (TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$eventId' AND published_at IS NOT NULL") -eq '1' } 360
    Require-Queue 'transaction-service' 'transaction_outbox' 0 0 'Outbox gauges clear after broker recovery despite retained row'
    Wait-Until 'Prometheus observes recovered outbox and clears its retry alert' { (Test-PromValue 'petrosbank_delivery_retrying{job="petrosbank-applications",queue="transaction_outbox"}' 0) -and (Test-Alert 'PetrosBankDeliveryRetrying' 'transaction-service' 'transaction_outbox' $false) } 120
    Wait-Until 'Notification consumer recorded the same event identity' { (Sql 'notification-db' 'notificationdb' "SELECT count(*) FROM processed_events WHERE event_id='$eventId' AND event_type='TRANSACTION_DEPOSITED'") -eq '1' } 120
    Wait-Until 'Recovered transactional outbox has its own connected Kafka producer-to-consumer trace' { Test-Trace 'outbox-kafka' } 180
    Require ((TxSql 'SELECT count(*) FROM transaction_outbox') -eq '1') 'No extra outbox records after recovery'
    Require ((TxSql 'SELECT count(*) FROM transactions') -eq '1') 'No extra monetary transactions after recovery'
    Require ([decimal](TxSql "SELECT balance FROM account_balances WHERE account_number=$number") -eq 25.50) 'Final balance is 25.50'
    Write-Host '=== NOTIFICATION INBOX AND SMTP FAILURE ===' -ForegroundColor Cyan
    Require ((InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$eventId' AND delivered_at IS NULL") -eq '1') 'One durable pending email intent after Kafka receipt'
    Wait-Until 'Unavailable SMTP recorded as a retry, not delivered' { (InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$eventId' AND attempts>0 AND delivered_at IS NULL") -eq '1' } 90
    Wait-Until 'SMTP failure is visible and inbox gauges match durable aggregate counts' { Test-InboxMetrics } 90
    Wait-Until 'Prometheus fires notification retry alert while SMTP is unavailable' { Test-Alert 'PetrosBankDeliveryRetrying' 'notification-service' 'notification_inbox' } 120
    $original = TxSql "SELECT payload FROM transaction_outbox WHERE event_id='$eventId'"
    $parsed = $original | ConvertFrom-Json -AsHashtable
    Require ($parsed.eventId -eq $eventId) 'Original outbox event identity verified'
    $barrierId = [guid]::NewGuid().ToString()
    $barrier = $original | ConvertFrom-Json -AsHashtable
    $barrier.eventId = $barrierId
    $barrier.message = 'Disposable replay barrier'
    $barrierJson = $barrier | ConvertTo-Json -Depth 8 -Compress
    Publish-Records $eventId @($original,$original,$barrierJson)
    Wait-Until 'Same-partition replay barrier durably accepted' { (InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$barrierId'") -eq '1' } 120
    Require ((InboxSql "SELECT count(*) FROM processed_events WHERE event_id='$eventId'") -eq '1') 'Duplicate Kafka records have one receipt'
    Require ((InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$eventId'") -eq '1') 'Duplicate Kafka records have one delivery intent'
    $storedBefore = InboxSql "SELECT payload FROM notification_inbox WHERE event_id='$eventId'"
    Compose 'stop' 'notification-service'
    Require ((InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$eventId' AND delivered_at IS NULL AND attempts>0") -eq '1') 'Pending email and retry state survive consumer stop'
    Compose 'start' 'notification-service'
    Wait-Until 'Notification Service healthy after restart' { Healthy 'notification-service' } 240
    $secondBarrierId = [guid]::NewGuid().ToString()
    $barrier.eventId = $secondBarrierId
    $secondBarrier = $barrier | ConvertTo-Json -Depth 8 -Compress
    $changed = $original | ConvertFrom-Json -AsHashtable
    $changed.message = 'Conflicting event content, disposable test only'
    $conflict = $changed | ConvertTo-Json -Depth 8 -Compress
    $poison = '{invalid-json-' + [guid]::NewGuid().ToString() + '}'
    Publish-Records $eventId @($original,$conflict,$poison,$secondBarrier)
    Wait-Until 'Consumer progresses past replay and permanently invalid records after restart' { (InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$secondBarrierId'") -eq '1' } 180
    $deadLetters = @(Compose 'exec' '-T' 'kafka' '/opt/kafka/bin/kafka-console-consumer.sh' '--bootstrap-server' 'localhost:29092' '--topic' 'transaction-events.DLT' '--group' "$project-dlt-audit" '--from-beginning' '--max-messages' '2' '--timeout-ms' '30000')
    Require ($deadLetters -ccontains $conflict) 'Conflicting event payload quarantined in DLT'
    Require ($deadLetters -ccontains $poison) 'Malformed JSON quarantined in DLT'
    Require ((InboxSql "SELECT payload FROM notification_inbox WHERE event_id='$eventId'") -ceq $storedBefore) 'Original inbox payload not overwritten by conflict'
    Require ((InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$eventId' AND attempts>0 AND delivered_at IS NULL") -eq '1') 'Restart and replay preserve pending delivery and retry state'
    Require ((TxSql 'SELECT count(*) FROM transactions') -eq '1') 'Consumer replays cannot duplicate monetary transaction'
    Require ([decimal](TxSql "SELECT balance FROM account_balances WHERE account_number=$number") -eq 25.50) 'Final authoritative balance remains 25.50'
    Write-Host '=== DURABLE BALANCE PROJECTION AND ACCOUNT SERVICE OUTAGE ===' -ForegroundColor Cyan
    Require ((TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=1 AND balance=25.50 AND delivered_at IS NULL") -eq '1') 'First money commit persisted a pending version-one projection'
    Require ((AccountSql "SELECT count(*) FROM account WHERE account_number=$number AND balance=0 AND balance_projection_version=0") -eq '1') 'Mirror remains at version zero with scheduler deliberately paused'
    $headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $secondRequest = @{accountNumber=$number;amount=10.00;description='72C projection coalescing'}
    Update-TestAuthorization $headers
    $second = Post 'http://localhost:8083/api/v1/transactions/deposit' $secondRequest $headers
    Require ($second.status -eq 'COMPLETED' -and [decimal]$second.accountBalance -eq 35.50) 'Second money mutation commits before projection delivery'
    Require ((TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=2 AND balance=35.50 AND delivered_at IS NULL") -eq '1') 'Pending snapshot coalesced to version two'
    Require ((TxSql 'SELECT count(*) FROM balance_projection') -eq '1') 'Exactly one retained projection row per account'
    Update-TestAuthorization $headers
    $secondReplay = Post 'http://localhost:8083/api/v1/transactions/deposit' $secondRequest $headers
    Require ($secondReplay.transactionId -eq $second.transactionId -and (TxSql "SELECT projection_version FROM balance_projection WHERE account_number=$number") -eq '2') 'HTTP replay does not advance projection version'
    Compose 'stop' 'account-service'
    $accountId = @(Compose 'ps' '-a' '-q' 'account-service')
    if ($accountId.Count -ne 1) { throw 'Account Service container missing' }
    $accountRunning = docker inspect --format '{{.State.Running}}' $accountId[0]
    Require ($LASTEXITCODE -eq 0 -and $accountRunning -eq 'false') 'Account Service really stopped'
    # The scheduler remains disabled in the initial container; enable it only after the actual outage.
    $env:TRANSACTION_PROJECTION_ENABLED = 'true'
    Compose 'up' '-d' '--no-deps' '--force-recreate' 'transaction-service'
    Wait-Until 'Transaction Service healthy with projection relay enabled' { Healthy 'transaction-service' } 240
    Wait-Until 'HTTP failure persisted as retry while Account Service offline' { (TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=2 AND balance=35.50 AND attempts>0 AND delivered_at IS NULL") -eq '1' } 180
    Require-Queue 'transaction-service' 'balance_projection' 1 1 'Account Service outage is visible as one retrying projection'
    Wait-Until 'Prometheus detects the actual Account Service scrape outage' { Test-PromValue 'up{job="petrosbank-applications",application="account-service"}' 0 } 90
    Wait-Until 'Prometheus fires the Account Service down alert' { Test-Alert 'PetrosBankServiceDown' 'account-service' } 120
    Wait-Until 'Prometheus fires the durable balance projection retry alert' { Test-Alert 'PetrosBankDeliveryRetrying' 'transaction-service' 'balance_projection' } 120
    Require ([decimal](TxSql "SELECT balance FROM account_balances WHERE account_number=$number") -eq 35.50) 'Authoritative balance unchanged by failed projection'
    Compose 'stop' 'transaction-service'
    Require ((TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=2 AND attempts>0 AND delivered_at IS NULL") -eq '1') 'Pending snapshot and retry survive Transaction Service stop'
    Compose 'start' 'account-service'
    Wait-Until 'Account Service healthy after restart' { Healthy 'account-service' } 240
    Compose 'start' 'transaction-service'
    Wait-Until 'Transaction Service healthy after projection restart' { Healthy 'transaction-service' } 240
    Wait-Until 'Mirror converges to authoritative balance and version two' { (AccountSql "SELECT count(*) FROM account WHERE account_number=$number AND balance=35.50 AND balance_projection_version=2") -eq '1' } 300
    Wait-Until 'Version two acknowledged and marked delivered' { (TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=2 AND delivered_at IS NOT NULL AND attempts>0") -eq '1' } 120
    Require-Queue 'transaction-service' 'balance_projection' 0 0 'Projection gauges clear after Account Service recovery'
    Wait-Until 'Prometheus detects Account Service recovery and clears its down alert' { (Test-PromValue 'up{job="petrosbank-applications",application="account-service"}' 1) -and (Test-Alert 'PetrosBankServiceDown' 'account-service' '' $false) } 120
    Wait-Until 'Prometheus observes recovered projection and clears its retry alert' { (Test-PromValue 'petrosbank_delivery_retrying{job="petrosbank-applications",queue="balance_projection"}' 0) -and (Test-Alert 'PetrosBankDeliveryRetrying' 'transaction-service' 'balance_projection' $false) } 120

    Write-Host '=== VERSION FENCING AND SERVICE AUTHORIZATION ===' -ForegroundColor Cyan
    $internal = @{ 'X-PetrosBank-Internal-Token' = $values.PETROSBANK_INTERNAL_SECRET }
    $projectionUrl = "http://localhost:8082/internal/v1/balance-projections/$number"
    $oldBody = @{accountNumber=$number;balance=25.50;projectionVersion=1} | ConvertTo-Json -Compress
    $sameBody = @{accountNumber=$number;balance=35.50;projectionVersion=2} | ConvertTo-Json -Compress
    $conflictBody = @{accountNumber=$number;balance=99.00;projectionVersion=2} | ConvertTo-Json -Compress
    $stale = Invoke-WebRequest -Method Put -Uri $projectionUrl -Headers $internal -ContentType 'application/json' -Body $oldBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($stale.StatusCode -eq 200) 'Older version acknowledged as harmless stale replay'
    $same = Invoke-WebRequest -Method Put -Uri $projectionUrl -Headers $internal -ContentType 'application/json' -Body $sameBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($same.StatusCode -eq 200) 'Same version and balance acknowledged idempotently without customer JWT'
    $conflicting = Invoke-WebRequest -Method Put -Uri $projectionUrl -Headers $internal -ContentType 'application/json' -Body $conflictBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($conflicting.StatusCode -eq 409) 'Same version with different balance rejected as conflict'
    $unauthorized = Invoke-WebRequest -Method Put -Uri $projectionUrl -ContentType 'application/json' -Body $sameBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($unauthorized.StatusCode -eq 403) 'Missing internal credential denied'
    $bad = Invoke-WebRequest -Method Put -Uri $projectionUrl -Headers @{'X-PetrosBank-Internal-Token'='invalid'} -ContentType 'application/json' -Body $sameBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($bad.StatusCode -eq 403) 'Invalid internal credential denied'
    $gatewayProbe = Invoke-WebRequest -Method Put -Uri "http://localhost:8080/internal/v1/balance-projections/$number" -Headers $internal -ContentType 'application/json' -Body $sameBody -SkipHttpErrorCheck -TimeoutSec 30
    Require ($gatewayProbe.StatusCode -eq 404) 'Internal projection route not exposed through API Gateway'
    Update-TestAuthorization $headers
    $legacy = Invoke-WebRequest -Method Put -Uri "http://localhost:8082/api/v1/accounts/$number" -Headers @{Authorization=$headers.Authorization;'X-PetrosBank-Internal-Token'=$values.PETROSBANK_INTERNAL_SECRET} -ContentType 'application/json' -Body (@{accountNumber=$number;balance=99.00} | ConvertTo-Json -Compress) -SkipHttpErrorCheck -TimeoutSec 30
    Require ($legacy.StatusCode -eq 400) 'Legacy endpoint cannot bypass required version'
    Require ((AccountSql "SELECT count(*) FROM account WHERE account_number=$number AND balance=35.50 AND balance_projection_version=2") -eq '1') 'Stale, duplicate and rejected requests did not change mirror'
    $headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
    Update-TestAuthorization $headers
    $third = Post 'http://localhost:8083/api/v1/transactions/withdraw' @{accountNumber=$number;amount=5.00;description='72C after recovery'} $headers
    Require ($third.status -eq 'COMPLETED' -and [decimal]$third.accountBalance -eq 30.50) 'New withdrawal commits after recovery'
    Wait-Until 'Normally running scheduler delivers version three and latest mirror' { (TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$number AND projection_version=3 AND balance=30.50 AND delivered_at IS NOT NULL") -eq '1' -and (AccountSql "SELECT count(*) FROM account WHERE account_number=$number AND balance=30.50 AND balance_projection_version=3") -eq '1' } 120
    Require-Queue 'transaction-service' 'balance_projection' 0 0 'Latest delivered version is excluded from pending metrics'
    Require ((TxSql 'SELECT count(*) FROM transactions') -eq '3' -and (TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '3' -and (TxSql 'SELECT count(*) FROM balance_projection') -eq '1') 'Exactly three monetary transactions and reservations, one retained projection'
    Require ([decimal](TxSql "SELECT balance FROM account_balances WHERE account_number=$number") -eq 30.50) 'Final authoritative balance is 30.50'
    Wait-Until 'Final outbox pending and retry gauges converge to zero' { (QueueMetric 'transaction-service' 'transaction_outbox' 'pending') -eq 0 -and (QueueMetric 'transaction-service' 'transaction_outbox' 'retrying') -eq 0 } 120
    Wait-Until 'SMTP backlog remains observable and matches durable aggregate counts after service restart' { Test-InboxMetrics } 90
    Write-Host '=== MONITORING FINAL VERIFICATION ===' -ForegroundColor Cyan
    Wait-Until 'Prometheus sees final zero outbox and projection backlog' {
        (Test-PromValue 'petrosbank_delivery_pending{job="petrosbank-applications",queue="transaction_outbox"}' 0) -and (Test-PromValue 'petrosbank_delivery_pending{job="petrosbank-applications",queue="balance_projection"}' 0)
    } 120
    Wait-Until 'Prometheus final inbox samples agree with stable PostgreSQL aggregates' {
        $q = 'SELECT count(*) FILTER (WHERE delivered_at IS NULL), count(*) FILTER (WHERE delivered_at IS NULL AND attempts > 0) FROM notification_inbox'
        $before = InboxSql $q
        $samples = @(Prom-Query '{__name__=~"petrosbank_delivery_pending|petrosbank_delivery_retrying",job="petrosbank-applications",queue="notification_inbox"}')
        $after = InboxSql $q
        $p = @($samples | Where-Object { $_.metric.__name__ -eq 'petrosbank_delivery_pending' })
        $r = @($samples | Where-Object { $_.metric.__name__ -eq 'petrosbank_delivery_retrying' })
        if ($before -ne $after -or $p.Count -ne 1 -or $r.Count -ne 1) { return $false }
        $counts = $after -split '\|'
        return ($counts.Count -eq 2 -and [double]$p[0].value[1] -eq [double]$counts[0] -and [double]$r[0].value[1] -eq [double]$counts[1] -and [double]$counts[1] -gt 0)
    } 120
    Wait-Until 'Sustained notification backlog triggers the persistent backlog alert' { Test-Alert 'PetrosBankDeliveryBacklog' 'notification-service' 'notification_inbox' } 180
    # Validate all provisioned panel expressions against the real Prometheus parser. Empty data is allowed for inactive traffic/alerts.
    foreach ($file in Get-ChildItem 'monitoring/grafana/dashboards/*.json') {
        $dashboard = Get-Content -LiteralPath $file.FullName -Raw | ConvertFrom-Json
        foreach ($panel in $dashboard.panels) { foreach ($target in $panel.targets) { $null = Prom-Query $target.expr } }
    }
    Require $true 'All ten dashboard PromQL expressions execute successfully against Prometheus'
    Wait-Until 'All six application targets are healthy at the end of regression tests' { Test-PromValue 'sum(up{job="petrosbank-applications"})' 6 } 120
    $historicTime = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds().ToString()
    $historic = @(Prom-Query 'up{job="petrosbank-applications"}' $historicTime)
    Require ($historic.Count -eq 6 -and @($historic | Where-Object { $_.value[1] -ne '1' }).Count -eq 0) 'Captured a six-target historical sample before monitoring restart'
    Compose 'restart' 'prometheus' 'grafana'
    Wait-Until 'Prometheus and Grafana healthy again after restart' { (Healthy 'prometheus') -and (Healthy 'grafana') } 180
    $restored = @(Prom-Query 'up{job="petrosbank-applications"}' $historicTime)
    Require ($restored.Count -eq 6 -and @($restored | Where-Object { $_.value[1] -ne '1' }).Count -eq 0) 'Prometheus retains historical samples across restart'
    $restoredDashboard = Grafana-Get '/api/dashboards/uid/petrosbank-delivery'
    Require ($restoredDashboard.dashboard.uid -eq 'petrosbank-delivery' -and $restoredDashboard.meta.provisioned -eq $true) 'Grafana retains provisioned dashboard and login across restart'
    Wait-Until 'All six application targets scraped successfully after monitoring restart' { Test-PromValue 'sum(up{job="petrosbank-applications"})' 6 } 120
    Write-Host '=== DISTRIBUTED TRACING FINAL VERIFICATION ===' -ForegroundColor Cyan
    Update-TestAuthorization $headers
    Wait-Until 'Gateway can route the final read-only balance request after recovery' { Test-BalanceResponse $headers } 180
    Update-TestAuthorization $headers
    $httpTraceId = [guid]::NewGuid().ToString('N')
    $httpCorrelation = [guid]::NewGuid().ToString('N')
    $httpHeaders = Trace-Headers $headers $httpTraceId $httpCorrelation
    Require (Test-BalanceResponse $httpHeaders) 'Sampled W3C request through Gateway returns authoritative balance 30.50'
    Wait-Until 'Exact HTTP trace has connected Gateway Transaction and Account client-server ancestry' { Test-Trace 'http' $httpTraceId } 180
    Wait-Until 'Transaction log retains correlation ID and matches a real exported trace and span ID' { Test-TraceLog $httpTraceId $httpCorrelation } 120

    Compose 'stop' 'jaeger'
    $jaegerRunning = docker inspect --format '{{.State.Running}}' $jaegerId[0]
    Require ($LASTEXITCODE -eq 0 -and $jaegerRunning -eq 'false') 'Jaeger genuinely stopped before availability probe'
    Update-TestAuthorization $headers
    $offlineHeaders = Trace-Headers $headers ([guid]::NewGuid().ToString('N')) ([guid]::NewGuid().ToString('N'))
    Require (Test-BalanceResponse $offlineHeaders) 'Read-only banking request succeeds while trace backend is stopped'
    Compose 'start' 'jaeger'
    Wait-Until 'Jaeger query API recovers after restart' { Test-Trace 'ready' } 180
    Update-TestAuthorization $headers
    $recoveryTraceId = [guid]::NewGuid().ToString('N')
    $recoveryHeaders = Trace-Headers $headers $recoveryTraceId ([guid]::NewGuid().ToString('N'))
    Require (Test-BalanceResponse $recoveryHeaders) 'New sampled banking request succeeds after Jaeger restart'
    Wait-Until 'Fresh connected HTTP trace arrives after tracing backend recovery' { Test-Trace 'http' $recoveryTraceId } 180
    Require ((TxSql 'SELECT count(*) FROM transactions') -eq '3' -and (TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '3' -and (TxSql "SELECT count(*) FROM account_balances WHERE account_number=$number AND balance=30.50") -eq '1' -and (AccountSql "SELECT count(*) FROM account WHERE account_number=$number AND balance=30.50 AND balance_projection_version=3") -eq '1') 'Tracing availability probes leave authoritative and mirror balances and monetary counts unchanged'
    $finalContainers = @(Compose 'ps' '-q')
    $finalHealthy = $true
    foreach ($service in ($coreServices + @('prometheus','grafana'))) {
        if (-not (Healthy $service)) { $finalHealthy = $false }
    }
    Require ($finalContainers.Count -eq 15 -and $finalHealthy -and (Test-Trace 'ready')) 'Final stack has 15 running containers 14 Docker healthy services and a ready Jaeger API'
    Write-Host 'COMPOSE RUNTIME VERIFICATION PASSED (full 73B regression plus connected HTTP/Kafka traces, log correlation and backend recovery; not durable trace retention)' -ForegroundColor Green
} catch {
    $verificationFailure = $_
    if ($started) {
        try {
            # Do not dump container environments, full inspect objects, or credentials.
            $diagnostics = [System.Collections.Generic.List[string]]::new()
            $diagnostics.Add("Verification failed: $($verificationFailure.Exception.GetType().FullName)")
            $diagnostics.Add("Project: $project")
            $diagnostics.Add('=== PROJECT CONTAINERS ===')
            $diagnostics.AddRange([string[]]@(& docker ps -a --filter "label=com.docker.compose.project=$project" --format 'table {{.Names}}\t{{.Status}}' 2>&1 | ForEach-Object { [string]$_ }))
            $ids = @(& docker ps -aq --filter "label=com.docker.compose.project=$project")
            if ($LASTEXITCODE -eq 0) {
                foreach ($id in $ids) {
                    $diagnostics.Add('=== CONTAINER STATE AND RECENT LOGS ===')
                    $diagnostics.AddRange([string[]]@(& docker inspect --format 'Name={{.Name}} State={{.State.Status}} OOMKilled={{.State.OOMKilled}} ExitCode={{.State.ExitCode}} RestartCount={{.RestartCount}} Health={{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' $id 2>&1 | ForEach-Object { [string]$_ }))
                    $diagnostics.AddRange([string[]]@(& docker logs --timestamps --tail 200 $id 2>&1 | ForEach-Object { [string]$_ }))
                }
            }
            $diagnosticText = $diagnostics -join "`n"
            foreach ($key in @('JWT_SECRET','PETROSBANK_INTERNAL_SECRET','DB_PASS','REDIS_PASSWORD','MAIL_PASSWORD','GRAFANA_ADMIN_PASSWORD')) {
                if ($values[$key]) { $diagnosticText = $diagnosticText.Replace([string]$values[$key], '[REDACTED]') }
            }
            if ($script:testRefreshToken) { $diagnosticText = $diagnosticText.Replace($script:testRefreshToken,'[REDACTED]') }
            $diagnosticText = [regex]::Replace($diagnosticText, '\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b','[REDACTED JWT]')
            $diagnosticText = [regex]::Replace($diagnosticText, '(?im)(Using generated security password:\s*)[^\r\n]+', '$1[REDACTED]')
            $diagnosticText | Set-Content -LiteralPath $diagnosticLog -Encoding utf8NoBOM
            Write-Host "Failure diagnostics (review before sharing): $diagnosticLog" -ForegroundColor Yellow
        } catch { Write-Warning 'Automatic failure diagnostics could not be completed; original error will be rethrown.' }
    }
    throw $verificationFailure
} finally {
    try {
        if ($started) {
            try {
                Compose 'ps' '-a'
                # Preserve disposable containers/volumes for inspection, but stop them.
            } finally { Compose 'stop' }
        }
    } finally {
        if ($transcribing) { Stop-Transcript | Out-Null }
        foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name,$saved[$name],'Process') }
        $script:testRefreshToken = $null
        Remove-Item -LiteralPath $envFile -Force -ErrorAction SilentlyContinue
        Write-Host "Build log: $buildLog"
        Write-Host "Docker log: $dockerLog"
        Write-Host "Runtime log (if started): $runtimeLog"
    }
}

Assert-SourceUnchanged
& python -B scripts/check_runtime_results.py --compose $runtimeLog
if ($LASTEXITCODE -ne 0) { throw 'Compose assertion inventory verification failed' }
Write-Host 'COMPOSE REGRESSION VERIFIED; STARTING ISOLATED KUBERNETES PHASE' -ForegroundColor Green

# Kubernetes foundation verification: independent disposable cluster, never the active kubeconfig.
$cluster = 'petrosbank-runtime-' + [guid]::NewGuid().ToString('N').Substring(0,8)
$kubeLog = Join-Path $downloads "$cluster-kubernetes.log"
$kubeTemp = Join-Path ([IO.Path]::GetTempPath()) $cluster
$kubeconfig = Join-Path $kubeTemp 'kubeconfig'
$oldKubeconfig = [Environment]::GetEnvironmentVariable('KUBECONFIG','Process')
$oldProvider = [Environment]::GetEnvironmentVariable('KIND_EXPERIMENTAL_PROVIDER','Process')
$oldHelmDriver = [Environment]::GetEnvironmentVariable('HELM_DRIVER','Process')
$clusterOwned = $false
$kubeTempOwned = $false
$kubeValues = $null
$kHeaders = $null
$kubeTranscript = $false
$kubeReady = $false
$nodeImage = 'kindest/node:v1.37.0@sha256:a1ed56cfb0e7b93589bdf97c8cd566405a265939e3620fc4f5de89adff580ae5'
$kubePorts = [ordered]@{'api-gateway'=8080;'user-service'=8081;'account-service'=8082;'transaction-service'=8083;'notification-service'=8084;'eureka-server'=8761}
$statefulNames = @('user-db','account-db','transaction-db','notification-db','kafka','redis')
$kubeBase = @('--kubeconfig',$kubeconfig,'--context',"kind-$cluster",'--namespace','petrosbank')
function Kube {
    & $kubectlExe @kubeBase @args
    if ($LASTEXITCODE -ne 0) { throw "Isolated kubectl command failed ($LASTEXITCODE)" }
}
function Kube-Json {
    return ((@(Kube @args) -join "`n") | ConvertFrom-Json)
}
function Kube-ApplyItems($Items) {
    $manifest = @{apiVersion='v1';kind='List';items=@($Items)} | ConvertTo-Json -Depth 100 -Compress
    $manifest | & $kubectlExe @kubeBase apply --validate=strict -f -
    if ($LASTEXITCODE -ne 0) { throw 'Application manifest deployment failed' }
}
function Kube-Sql([string]$Service,[string]$Database,[string]$Query) {
    return ((@(Kube 'exec' "statefulset/$Service" '--' 'psql' '-X' '-v' 'ON_ERROR_STOP=1' '-Atq' '-U' 'postgres' '-d' $Database '-c' $Query) -join "`n").Trim())
}
function Kube-TxSql([string]$Query) { Kube-Sql 'transaction-db' 'transactiondb' $Query }
function Kube-AccountSql([string]$Query) { Kube-Sql 'account-db' 'accountdb' $Query }
function Kube-InboxSql([string]$Query) { Kube-Sql 'notification-db' 'notificationdb' $Query }
function Kube-Curl {
    return ((@(Kube 'exec' 'deployment/api-gateway' '--' 'curl' '--silent' '--show-error' '--max-time' '20' @args) -join "`n").Trim())
}
function Kube-Code([string]$Url,[string]$Method='GET') {
    return (Kube-Curl '-o' '/dev/null' '-w' '%{http_code}' '-X' $Method $Url)
}
function Kube-Post([string]$Path,[hashtable]$Body,[hashtable]$Headers=@{}) {
    $curlArgs = @('exec','-i','deployment/api-gateway','--','curl','--fail','--silent','--show-error','--max-time','30','-X','POST','-H','Content-Type: application/json')
    foreach ($key in $Headers.Keys) { $curlArgs += @('-H',"${key}: $($Headers[$key])") }
    $curlArgs += @('--data-binary','@-',"http://127.0.0.1:8080$Path")
    $bodyText = $Body | ConvertTo-Json -Depth 8 -Compress
    # Never automatically retry a POST with an ambiguous result.
    $result = @($bodyText | & $kubectlExe @kubeBase @curlArgs)
    if ($LASTEXITCODE -ne 0) { throw "Kubernetes banking POST failed: $Path" }
    return (($result -join "`n") | ConvertFrom-Json)
}
function Kube-ReadyPods($Pods) {
    return (@($Pods).Count -eq 12 -and @($Pods | Where-Object { $_.status.phase -eq 'Running' -and @($_.status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' }).Count -eq 1 }).Count -eq 12)
}
function KRequire($Condition,[string]$Message) { Require $Condition "K8S: $Message" }
function KWait([string]$Label,[scriptblock]$Condition,[int]$Seconds=120) { Wait-Until "K8S: $Label" $Condition $Seconds }

function HRequire($Condition,[string]$Message) { Require $Condition "HELM: $Message" }
function HWait([string]$Label,[scriptblock]$Condition,[int]$Seconds=120) { Wait-Until "HELM: $Label" $Condition $Seconds }
function Invoke-Helm {
    & $helmExe @helmBase @args
    if ($LASTEXITCODE -ne 0) { throw "Isolated Helm command failed ($LASTEXITCODE)" }
}
function Test-HelmRevision([int]$Revision) {
    $result = ((@(Invoke-Helm 'status' 'petrosbank' '-o' 'json') -join "`n") | ConvertFrom-Json)
    return ($result.info.status -eq 'deployed' -and [int]$result.version -eq $Revision -and $result.namespace -eq $helmNamespace)
}
function Get-HelmClaimFingerprint {
    $items = (Kube-Json 'get' 'pvc' '-o' 'json').items
    if (@($items).Count -ne 6 -or @($items | Where-Object {$_.status.phase -eq 'Bound' -and $_.spec.volumeName -and $_.metadata.uid}).Count -ne 6) { throw 'Expected six bound Helm PVCs' }
    return ((@($items | ForEach-Object { "$($_.metadata.name)|$($_.metadata.uid)|$($_.spec.volumeName)" } | Sort-Object)) -join ';')
}
function Get-HelmStatefulFingerprint {
    $items = (Kube-Json 'get' 'pods' '-o' 'json').items
    $stateful = @($items | Where-Object { $_.metadata.name -in @($statefulNames | ForEach-Object { "$_-0" }) })
    if ($stateful.Count -ne 6 -or @($stateful | Where-Object { $_.metadata.uid -and @($_.status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' }).Count -eq 1 }).Count -ne 6) { throw 'Expected six ready Helm StatefulSet pods' }
    return ((@($stateful | ForEach-Object { "$($_.metadata.name)|$($_.metadata.uid)" } | Sort-Object)) -join ';')
}
function Get-HelmGatewayUid {
    $pods = @((Kube-Json 'get' 'pods' '-l' 'app.kubernetes.io/name=api-gateway' '-o' 'json').items | Where-Object { -not $_.metadata.deletionTimestamp -and @($_.status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' }).Count -eq 1 })
    if ($pods.Count -ne 1) { throw 'Expected one Ready Gateway pod' }
    return [string]$pods[0].metadata.uid
}
function Test-HelmGatewayRoute {
    try { return ((Kube-Code 'http://127.0.0.1:8080/api/v1/users/1') -in @('401','403') -and (Kube-Code 'http://127.0.0.1:8080/api/v1/transactions/balance/1') -in @('401','403')) } catch { return $false }
}
function Test-HelmFinancialState {
    $balance = (Kube-Curl '--fail' '-H' "Authorization: $($kHeaders.Authorization)" "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber") | ConvertFrom-Json
    return ((Kube-ReadyPods ((Kube-Json 'get' 'pods' '-o' 'json').items)) -and [long]$balance.accountNumber -eq $kNumber -and [decimal]$balance.balance -eq 25.50 -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=25.50") -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_outbox') -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$kEventId' AND delivered_at IS NULL AND attempts>0") -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transactions') -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1' -and (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$kEventId' AND published_at IS NOT NULL") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=25.50 AND balance_projection_version=1") -eq '1' -and (Kube-TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$kNumber AND projection_version=1 AND balance=25.50 AND delivered_at IS NOT NULL") -eq '1')
}
$script:rTraceForward = $null
$grafanaPassword = $null
$grafanaBasic = $null
# Resilience helpers are scoped to the disposable cluster and synthetic Helm namespace.
function RRequire($Condition,[string]$Label) { Require $Condition "RESILIENCE: $Label" }
function RWait([string]$Label,[scriptblock]$Condition,[int]$Seconds=240) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        try { if (& $Condition) { Write-Host "[PASS] RESILIENCE: $Label" -ForegroundColor Green; return } } catch { }
        Start-Sleep -Seconds 3
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out: RESILIENCE: $Label"
}
function RPod([string]$Name) {
    $pods = @((Kube-Json 'get' 'pods' '-l' "app.kubernetes.io/name=$Name" '-o' 'json').items | Where-Object { -not $_.metadata.deletionTimestamp -and $_.status.phase -eq 'Running' -and @($_.status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' }).Count -eq 1 })
    if ($pods.Count -ne 1) { throw "Expected one Ready pod for $Name" }
    return $pods[0]
}
function RClaimFingerprint([bool]$BankingOnly=$false) {
    $claims = @((Kube-Json 'get' 'pvc' '-o' 'json').items)
    if ($BankingOnly) { $claims = @($claims | Where-Object { $_.metadata.name -in @($statefulNames | ForEach-Object { "data-$_-0" }) }) }
    $expectedCount = if ($BankingOnly) { 6 } else { 8 }
    if ($claims.Count -ne $expectedCount -or @($claims | Where-Object { $_.status.phase -eq 'Bound' -and $_.metadata.uid -and $_.spec.volumeName }).Count -ne $expectedCount -or @($claims.spec.volumeName | Sort-Object -Unique).Count -ne $expectedCount) { throw 'Unexpected bound claim identities' }
    return ((@($claims | ForEach-Object { "$($_.metadata.name)|$($_.metadata.uid)|$($_.spec.volumeName)" } | Sort-Object)) -join ';')
}
function RReplace([string]$Name) {
    $old = RPod $Name
    Kube 'delete' 'pod' $old.metadata.name '--wait=true' '--timeout=240s'
    RWait "$Name automatically replaces its deleted pod with a new Ready UID" { (RPod $Name).metadata.uid -ne $old.metadata.uid } 360
}
function RProm([string]$Path) { return ((Kube-Curl '--fail' "http://prometheus:9090$Path") | ConvertFrom-Json) }
function RQuery([string]$Expression,[string]$At='') {
    $path = '/api/v1/query?query=' + [uri]::EscapeDataString($Expression)
    if ($At) { $path += '&time=' + [uri]::EscapeDataString($At) }
    $response = RProm $path
    if ($response.status -ne 'success' -or $response.data.resultType -ne 'vector') { throw 'Invalid Kubernetes Prometheus response' }
    return $response.data.result
}
function RValue([string]$Expression,[double]$Expected,[string]$At='') {
    $samples = @(RQuery $Expression $At)
    return ($samples.Count -eq 1 -and [double]::Parse([string]$samples[0].value[1],[Globalization.CultureInfo]::InvariantCulture) -eq $Expected)
}
function RAlert([string]$Name,[string]$Application,[string]$Queue='', [bool]$Firing=$true) {
    $selector = 'ALERTS{alertname="' + $Name + '",application="' + $Application + '"'
    if ($Queue) { $selector += ',queue="' + $Queue + '"' }
    if ($Firing) { $selector += ',alertstate="firing"' }
    $samples = @(RQuery ($selector + '}'))
    if ($Firing) { return ($samples.Count -eq 1 -and $samples[0].value[1] -eq '1') }
    return ($samples.Count -eq 0)
}
function RGrafana([string]$Path) {
    return ((Kube-Curl '--fail' '-H' "Authorization: $grafanaBasic" "http://grafana:3000$Path") | ConvertFrom-Json)
}
function RLogin {
    $auth = Kube-Post '/api/v1/users/login' @{email=$kEmail;password=$kPassword}
    if (-not $auth.accessToken -or -not $auth.refreshToken -or $auth.email -cne $kEmail) { throw 'Resilience login failed' }
    $kHeaders.Authorization = "Bearer $($auth.accessToken)"
}
function RBalance([decimal]$Expected,[hashtable]$Headers=$kHeaders) {
    $argsCurl = @('--fail')
    foreach ($key in $Headers.Keys) { $argsCurl += @('-H',"${key}: $($Headers[$key])") }
    $res = (Kube-Curl @argsCurl "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber") | ConvertFrom-Json
    return ([long]$res.accountNumber -eq $kNumber -and [decimal]$res.balance -eq $Expected)
}
function RFinancial([string]$Balance,[int]$Count,[int]$Version) {
    return ((Kube-TxSql 'SELECT count(*) FROM transactions') -eq "$Count" -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq "$Count" -and (Kube-TxSql 'SELECT count(*) FROM transaction_outbox') -eq "$Count" -and (Kube-TxSql "SELECT count(*) FROM transaction_idempotency WHERE idempotency_key='$originalKey' AND transaction_id='$kTxId' AND response_json IS NOT NULL") -eq '1' -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=$Balance") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=$Balance AND balance_projection_version=$Version") -eq '1' -and (Kube-TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$kNumber AND balance=$Balance AND projection_version=$Version AND delivered_at IS NOT NULL") -eq '1' -and (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$kEventId' AND transaction_id='$kTxId' AND published_at IS NOT NULL") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM processed_events WHERE event_id='$kEventId'") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$kEventId' AND delivered_at IS NULL AND attempts>0") -eq '1')
}
function RRegistry {
    $registry = (Kube-Curl '--fail' '-H' 'Accept: application/json' 'http://eureka-server:8761/eureka/apps') | ConvertFrom-Json
    $registrations = @($registry.applications.application)
    if ($registrations.Count -ne 5) { return $false }
    foreach ($svc in $kubePorts.Keys | Where-Object { $_ -ne 'eureka-server' }) {
        $pod = RPod $svc
        $app = @($registrations | Where-Object { $_.name -eq $svc.ToUpperInvariant() })
        if ($app.Count -ne 1 -or @($app[0].instance).Count -ne 1 -or @($app[0].instance | Where-Object { $_.status -eq 'UP' -and $_.ipAddr -eq $pod.status.podIP -and $_.instanceId -eq $pod.metadata.name }).Count -ne 1) { return $false }
    }
    return $true
}
function RKafkaOriginal {
    # Direct read from retained Kafka log with a disposable consumer; never publish a duplicate.
    $records = @(Kube 'exec' 'kafka-0' '--' '/opt/kafka/bin/kafka-console-consumer.sh' '--bootstrap-server' 'localhost:29092' '--topic' 'transaction-events' '--partition' '0' '--offset' '0' '--max-messages' '1' '--timeout-ms' '30000')
    $payload = ($records -join "`n") | ConvertFrom-Json
    return ($payload.eventId -eq $kEventId)
}
function RStartTraceForward {
    # The existing trace verifier only queries loopback:16686. Bind-test the port first.
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,16686)
    try { $listener.Start() } finally { $listener.Stop() }
    $info = [Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $kubectlExe
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    foreach ($a in ($kubeBase + @('port-forward','--address','127.0.0.1','svc/jaeger','16686:16686'))) { $info.ArgumentList.Add([string]$a) }
    $script:rTraceForward = [Diagnostics.Process]::Start($info)
    if (-not $script:rTraceForward) { throw 'Trace port-forward process failed to start' }
}
function RStopTraceForward {
    if ($script:rTraceForward) {
        try { if (-not $script:rTraceForward.HasExited) { $script:rTraceForward.Kill(); $script:rTraceForward.WaitForExit() } } finally { $script:rTraceForward.Dispose(); $script:rTraceForward = $null }
    }
}
function RTrace([string]$Mode,[string]$TraceId='', [string]$SpanId='') {
    if (-not $script:rTraceForward -or $script:rTraceForward.HasExited) { return $false }
    return (Test-Trace $Mode $TraceId $SpanId)
}
function RTraceLog([string]$TraceId,[string]$CorrelationId) {
    $pattern = '\[correlationId=' + [regex]::Escape($CorrelationId) + '\] \[traceId=' + [regex]::Escape($TraceId) + '\] \[spanId=([0-9a-f]{16})\]'
    foreach ($line in @(Kube 'logs' 'deployment/transaction-service' '--tail=500')) {
        $match = [regex]::Match([string]$line,$pattern)
        if ($match.Success -and (RTrace 'transaction-log' $TraceId $match.Groups[1].Value)) { return $true }
    }
    return $false
}

try {
    Start-Transcript -Path $kubeLog | Out-Null
    $kubeTranscript = $true
    Write-Host "=== DISPOSABLE KUBERNETES CLUSTER $cluster ===" -ForegroundColor Cyan
    $runningAfterCompose = @(docker ps -q)
    if ($LASTEXITCODE -ne 0 -or $runningAfterCompose.Count -ne 0) { throw 'Compose regression must be stopped before creating the cluster. No other containers were stopped.' }
    if (Test-Path -LiteralPath $kubeTemp) { throw 'Temporary kubeconfig path already exists' }
    New-Item -ItemType Directory -Path $kubeTemp | Out-Null
    $kubeTempOwned = $true
    [Environment]::SetEnvironmentVariable('KUBECONFIG',$kubeconfig,'Process')
    [Environment]::SetEnvironmentVariable('KIND_EXPERIMENTAL_PROVIDER','docker','Process')
    [Environment]::SetEnvironmentVariable('HELM_DRIVER','secret','Process')
    $existingClusters = @(& $kindExe get clusters)
    if ($LASTEXITCODE -ne 0 -or $existingClusters -contains $cluster) { throw 'Cannot prove that the disposable cluster name is fresh' }
    $clusterOwned = $true
    & $kindExe create cluster --name $cluster --image $nodeImage --kubeconfig $kubeconfig --wait 240s
    if ($LASTEXITCODE -ne 0) { throw 'kind cluster creation failed' }
    $kubeReady = $true
    Kube 'wait' '--for=condition=Ready' 'node' '--all' '--timeout=180s'
    $nodes = (Kube-Json 'get' 'nodes' '-o' 'json').items
    $version = Kube-Json 'version' '-o' 'json'
    KRequire (@($nodes).Count -eq 1 -and $version.serverVersion.gitVersion -eq 'v1.37.0' -and @($nodes[0].status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' }).Count -eq 1) 'Single pinned Kubernetes node is Ready'
    $storage = Kube-Json 'get' 'storageclass' 'standard' '-o' 'json'
    KRequire ($storage.metadata.name -eq 'standard' -and $storage.provisioner) 'Expected local dynamic StorageClass exists'
    foreach ($svc in $kubePorts.Keys) {
        $sourceImage = "${project}-${svc}:latest"
        $targetImage = "petrosbank-local/${svc}:74a"
        $sourceId = & docker image inspect --format '{{.Id}}' $sourceImage
        if ($LASTEXITCODE -ne 0 -or -not $sourceId) { throw "Verified Compose image is unavailable: $svc" }
        & docker tag $sourceImage $targetImage
        if ($LASTEXITCODE -ne 0) { throw "Image tag failed: $svc" }
        $targetId = & docker image inspect --format '{{.Id}}' $targetImage
        if ($LASTEXITCODE -ne 0 -or $sourceId -ne $targetId) { throw "Image identity mismatch: $svc" }
        & $kindExe load docker-image $targetImage --name $cluster
        if ($LASTEXITCODE -ne 0) { throw "kind image import failed: $svc" }
    }
    KRequire $true 'All six locally built application images imported with verified source identity'
    Kube 'apply' '--dry-run=server' '--validate=strict' '-f' 'k8s/foundation/namespace.json' '-o' 'name'
    Kube 'apply' '--validate=strict' '-f' 'k8s/foundation/namespace.json'
    $ns = Kube-Json 'get' 'namespace' 'petrosbank' '-o' 'json'
    KRequire ($ns.status.phase -eq 'Active') 'Dedicated petrosbank namespace is Active'
    # Separate random credentials; no secret values printed, saved in the repo or passed as CLI arguments.
    $kubeValues = @{
        DB_USER='postgres'
        DB_PASS=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)).ToLowerInvariant()
        JWT_SECRET=[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(64))
        PETROSBANK_INTERNAL_SECRET=[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
        REDIS_PASSWORD=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
        MAIL_USERNAME='kubernetes@example.invalid'
        MAIL_PASSWORD='dummy'
    }
    $secretJson = @{apiVersion='v1';kind='Secret';metadata=@{name='petrosbank-runtime';namespace='petrosbank'};type='Opaque';stringData=$kubeValues} | ConvertTo-Json -Depth 8 -Compress
    $secretJson | & $kubectlExe @kubeBase create --dry-run=server --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'Runtime Secret dry run failed' }
    $secretJson | & $kubectlExe @kubeBase create --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'Runtime Secret creation failed' }
    $secretJson = $null
    KRequire $true 'Runtime Secret created through stdin without a committed secret file'
    foreach ($file in @('config.json','infrastructure.json','applications.json')) {
        Kube 'apply' '--dry-run=server' '--validate=strict' '-f' "k8s/foundation/$file" '-o' 'name'
    }
    KRequire $true 'All foundation resources accepted by strict Kubernetes API-server dry runs'
    Kube 'apply' '--validate=strict' '-f' 'k8s/foundation/config.json'
    Kube 'apply' '--validate=strict' '-f' 'k8s/foundation/infrastructure.json'
    foreach ($svc in $statefulNames) { Kube 'rollout' 'status' "statefulset/$svc" '--timeout=600s' }
    $sts = (Kube-Json 'get' 'statefulsets' '-o' 'json').items
    KRequire (@($sts).Count -eq 6 -and @($sts | Where-Object { $_.status.readyReplicas -eq 1 -and $_.status.currentReplicas -eq 1 }).Count -eq 6) 'All six stateful infrastructure workloads have one Ready replica'
    $claims = (Kube-Json 'get' 'pvc' '-o' 'json').items
    $boundNames = @($claims | ForEach-Object { $_.spec.volumeName } | Sort-Object -Unique)
    $expectedClaims = @($statefulNames | ForEach-Object { "data-$_-0" })
    KRequire (@($claims).Count -eq 6 -and @($claims | Where-Object { $_.status.phase -eq 'Bound' -and $_.spec.storageClassName -eq 'standard' -and $_.spec.volumeName -and $_.metadata.name -in $expectedClaims }).Count -eq 6 -and $boundNames.Count -eq 6) 'All six expected PVCs bound to distinct persistent volumes'
    $redisAuth = ((@(Kube 'exec' 'statefulset/redis' '--' 'redis-cli' 'ping') -join "`n").Trim())
    $redisNoAuth = ((@(Kube 'exec' 'statefulset/redis' '--' 'sh' '-c' 'unset REDISCLI_AUTH; redis-cli ping 2>&1 || true') -join "`n").Trim())
    KRequire ($redisAuth -eq 'PONG' -and $redisNoAuth -match 'NOAUTH') 'Redis authenticates correctly and rejects unauthenticated commands'
    Kube 'exec' 'statefulset/kafka' '--' 'sh' '-ec' 'KAFKA_HEAP_OPTS="-Xms32m -Xmx128m" /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:29092 --list'
    KRequire $true 'Kafka broker metadata request succeeds'
    $applications = (Get-Content 'k8s/foundation/applications.json' -Raw | ConvertFrom-Json).items
    Kube-ApplyItems @($applications | Where-Object { $_.metadata.name -eq 'eureka-server' })
    Kube 'rollout' 'status' 'deployment/eureka-server' '--timeout=600s'
    Kube-ApplyItems @($applications | Where-Object { $_.metadata.name -ne 'eureka-server' })
    foreach ($svc in $kubePorts.Keys) { Kube 'rollout' 'status' "deployment/$svc" '--timeout=600s' }
    $deployments = (Kube-Json 'get' 'deployments' '-o' 'json').items
    KRequire (@($deployments).Count -eq 6 -and @($deployments | Where-Object { $_.status.readyReplicas -eq 1 -and $_.status.availableReplicas -eq 1 }).Count -eq 6) 'All six Java Deployments have one Ready and Available replica'
    $pods = (Kube-Json 'get' 'pods' '-o' 'json').items
    KRequire (Kube-ReadyPods $pods) 'Exactly twelve banking pods Running and Ready'
    $services = (Kube-Json 'get' 'services' '-o' 'json').items
    KRequire (@($services).Count -eq 18 -and @($services | Where-Object { $_.spec.type -eq 'ClusterIP' -and -not $_.spec.externalIPs -and -not $_.spec.ports.nodePort -and -not ($_.spec.ports.port -contains 9091) }).Count -eq 18 -and @($services | Where-Object { $_.spec.clusterIP -eq 'None' }).Count -eq 6) 'Eighteen internal Services including six headless Services and no management Service port'
    KWait 'All twelve ordinary Services have a Ready EndpointSlice address' {
        $slices = (Kube-Json 'get' 'endpointslices' '-o' 'json').items
        foreach ($svc in @($kubePorts.Keys) + $statefulNames) {
            $ready = @($slices | Where-Object { $_.metadata.labels.'kubernetes.io/service-name' -eq $svc } | ForEach-Object { $_.endpoints } | Where-Object { $_.conditions.ready -eq $true -and $_.addresses.Count -ge 1 })
            if ($ready.Count -ne 1) { return $false }
        }
        return $true
    } 120
    $appIps = @{}
    $appPodNames = @{}
    foreach ($svc in $kubePorts.Keys) {
        $pod = @($pods | Where-Object { $_.metadata.labels.'app.kubernetes.io/name' -eq $svc })
        if ($pod.Count -ne 1 -or -not $pod[0].status.podIP) { throw "Application pod identity missing: $svc" }
        $ip = [string]$pod[0].status.podIP
        $appIps[$svc] = $ip
        $appPodNames[$svc] = [string]$pod[0].metadata.name
        $health = (Kube-Curl '--fail' "http://${ip}:9091/actuator/health") | ConvertFrom-Json
        KRequire ($health.status -eq 'UP' -and -not $health.PSObject.Properties['components']) "$svc private health is UP without details"
        $metric = Kube-Curl '--fail' "http://${ip}:9091/actuator/prometheus"
        KRequire (@($metric -split '\r?\n' | Where-Object { $_.StartsWith('jvm_memory_used_bytes{') -and $_.Contains('application="' + $svc + '"') }).Count -gt 0) "$svc exports application-tagged JVM metrics to a pod peer"
        KRequire ((Kube-Code "http://${ip}:$($kubePorts[$svc])/actuator/prometheus") -in @('401','403','404')) "$svc application listener does not expose metrics"
    }
    KWait 'Eureka contains the five expected application registrations with actual pod names and IPs' {
        try {
            $registry = (Kube-Curl '--fail' '-H' 'Accept: application/json' 'http://eureka-server:8761/eureka/apps') | ConvertFrom-Json
            $registrations = @($registry.applications.application)
            if ($registrations.Count -ne 5) { return $false }
            foreach ($svc in $kubePorts.Keys | Where-Object { $_ -ne 'eureka-server' }) {
                $app = @($registrations | Where-Object { $_.name -eq $svc.ToUpperInvariant() })
                if ($app.Count -ne 1 -or @($app[0].instance | Where-Object { $_.status -eq 'UP' -and $_.ipAddr -eq $appIps[$svc] -and $_.instanceId -eq $appPodNames[$svc] }).Count -ne 1) { return $false }
            }
            return $true
        } catch { return $false }
    } 180
    KWait 'Gateway discovery routes reach protected User Account and Transaction endpoints' {
        try {
            foreach ($path in @('/api/v1/users/1','/api/v1/accounts/1','/api/v1/transactions/balance/1')) {
                if ((Kube-Code "http://127.0.0.1:8080$path") -notin @('401','403')) { return $false }
            }
            return $true
        } catch { return $false }
    } 180
    foreach ($migration in @(@{s='user-db';d='usersdb';n=3},@{s='account-db';d='accountdb';n=2},@{s='transaction-db';d='transactiondb';n=5},@{s='notification-db';d='notificationdb';n=2})) {
        $versions = ((1..$migration.n) | ForEach-Object { "'$_'" }) -join ','
        KRequire ((Kube-Sql $migration.s $migration.d "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ($versions)") -eq [string]$migration.n) "$($migration.s) expected Flyway versions applied"
    }
    Write-Host '=== KUBERNETES BANKING SMOKE ===' -ForegroundColor Cyan
    $kEmail = "k8s-$([guid]::NewGuid().ToString('N'))@example.invalid"
    $kPassword = 'Kubernetes-Test123!'
    $registered = Kube-Post '/api/v1/users/register' @{firstName='Kubernetes';lastName='Test';email=$kEmail;password=$kPassword;phone='99999999';roles=@('ROLE_USER')}
    KRequire ($registered.email -ceq $kEmail) 'Customer registration through Gateway succeeds'
    $kAuth = Kube-Post '/api/v1/users/login' @{email=$kEmail;password=$kPassword}
    KRequire ($kAuth.accessToken -and $kAuth.refreshToken -and $kAuth.email -ceq $kEmail) 'Customer login through Gateway succeeds'
    $kHeaders = @{Authorization="Bearer $($kAuth.accessToken)"}
    $kAuth = $null
    $kAccount = Kube-Post '/api/v1/accounts' @{accountType='SAVINGS';accountName='Disposable Kubernetes smoke'} $kHeaders
    $kNumber = [long]$kAccount.accountNumber
    KRequire ($kNumber -gt 0) 'Account creation through Gateway succeeds'
    KWait 'Transaction Service validates the new account through Feign before the first deposit' {
        try {
            $res = Kube-Curl '-H' "Authorization: $($kHeaders.Authorization)" '-w' '\n%{http_code}' "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber"
            return ($res -match 'Account number does not exist' -and $res -match '\r?\n404$')
        } catch { return $false }
    } 120
    $kHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $kRequest = @{accountNumber=$kNumber;amount=25.50;description='74A Kubernetes smoke'}
    $kDeposit = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    $kTxId = [string]$kDeposit.transactionId
    KRequire ($kDeposit.status -eq 'COMPLETED' -and [decimal]$kDeposit.accountBalance -eq 25.50 -and $kTxId -match '^TXN[0-9a-fA-F-]{36}$') 'Deposit commits through Gateway with authoritative balance 25.50'
    $kReplay = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    KRequire ($kReplay.transactionId -eq $kTxId -and [decimal]$kReplay.accountBalance -eq 25.50) 'Same idempotency key returns the original deposit result'
    KRequire ((Kube-TxSql 'SELECT count(*) FROM transactions') -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1' -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=25.50") -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_outbox') -eq '1') 'Exactly one transaction reservation and outbox row with unchanged authoritative balance'
    $kEventId = Kube-TxSql "SELECT event_id FROM transaction_outbox WHERE transaction_id='$kTxId'"
    if ($kEventId -notmatch '^[0-9a-fA-F-]{36}$') { throw 'Invalid Kubernetes outbox event identity' }
    KWait 'Transactional Outbox publishes the actual committed event to Kafka' { (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$kEventId' AND published_at IS NOT NULL") -eq '1' } 180
    KWait 'Notification consumer records that event and retains a durable retry intent' { (Kube-InboxSql "SELECT count(*) FROM processed_events WHERE event_id='$kEventId' AND event_type='TRANSACTION_DEPOSITED'") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$kEventId' AND delivered_at IS NULL AND attempts>0") -eq '1' } 180
    KWait 'Durable balance projection converges to version one and 25.50' { (Kube-TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$kNumber AND projection_version=1 AND balance=25.50 AND delivered_at IS NOT NULL") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=25.50 AND balance_projection_version=1") -eq '1' } 180
    $kBalance = (Kube-Curl '--fail' '-H' "Authorization: $($kHeaders.Authorization)" "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber") | ConvertFrom-Json
    KRequire ([long]$kBalance.accountNumber -eq $kNumber -and [decimal]$kBalance.balance -eq 25.50) 'Gateway reads the correct authoritative balance'
    $projectionProbe = @{accountNumber=$kNumber;balance=25.50;projectionVersion=1} | ConvertTo-Json -Compress
    $gatewayProjectionCode = Kube-Curl '-o' '/dev/null' '-w' '%{http_code}' '-X' 'PUT' '-H' 'Content-Type: application/json' '--data-binary' $projectionProbe "http://127.0.0.1:8080/internal/v1/balance-projections/$kNumber"
    $directProjectionCode = Kube-Curl '-o' '/dev/null' '-w' '%{http_code}' '-X' 'PUT' '-H' 'Content-Type: application/json' '--data-binary' $projectionProbe "http://account-service:8082/internal/v1/balance-projections/$kNumber"
    KRequire ($gatewayProjectionCode -eq '404' -and $directProjectionCode -eq '403') 'Internal projection route remains inaccessible through Gateway and rejects unauthenticated direct calls'
    $finalPods = (Kube-Json 'get' 'pods' '-o' 'json').items
    KRequire ((Kube-ReadyPods $finalPods) -and (Kube-TxSql 'SELECT count(*) FROM transactions') -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1' -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=25.50") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=25.50 AND balance_projection_version=1") -eq '1') 'Final twelve Ready pods and financial consistency verified'
    Kube 'get' 'pods,services,pvc' '-o' 'wide'
    Write-Host 'NATIVE KUBERNETES FOUNDATION VERIFICATION PASSED' -ForegroundColor Green

    Write-Host '=== HELM FRESH NAMESPACE AND STAGED RELEASE ===' -ForegroundColor Cyan
    $nativeNs = Kube-Json 'get' 'namespace' 'petrosbank' '-o' 'json'
    if (-not $clusterOwned -or $nativeNs.metadata.uid -ne $ns.metadata.uid) { throw 'Native namespace ownership cannot be proven' }
    # Native data are synthetic, exclusively created by this invocation. Release RAM before the Helm stack.
    Kube 'delete' 'namespace' 'petrosbank' '--wait=true' '--timeout=300s'
    HRequire (-not (@(Kube 'get' 'namespace' 'petrosbank' '--ignore-not-found' '-o' 'name') -join '')) 'Native test namespace removed before Helm installation'
    $helmNamespace = 'petrosbank-helm'
    $kubeBase = @('--kubeconfig',$kubeconfig,'--context',"kind-$cluster",'--namespace',$helmNamespace)
    $helmBase = @('--kubeconfig',$kubeconfig,'--kube-context',"kind-$cluster",'--namespace',$helmNamespace)
    Kube 'create' 'namespace' $helmNamespace
    $helmNs = Kube-Json 'get' 'namespace' $helmNamespace '-o' 'json'
    HRequire ($helmNs.status.phase -eq 'Active' -and $helmNs.metadata.uid -ne $nativeNs.metadata.uid) 'Fresh Helm namespace is Active'
    # Generate a fresh test secret, independent of Helm values and the removed native namespace.
    $kubeValues.DB_PASS = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)).ToLowerInvariant()
    $kubeValues.JWT_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(64))
    $kubeValues.PETROSBANK_INTERNAL_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $kubeValues.REDIS_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
    $secretJson = @{apiVersion='v1';kind='Secret';metadata=@{name='petrosbank-runtime';namespace=$helmNamespace};type='Opaque';stringData=$kubeValues} | ConvertTo-Json -Depth 8 -Compress
    $secretJson | & $kubectlExe @kubeBase create --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'External Helm runtime Secret creation failed' }
    $secretJson = $null
    $secretUid = (@(Kube 'get' 'secret' 'petrosbank-runtime' '-o' 'jsonpath={.metadata.uid}') -join '').Trim()
    HRequire ($secretUid -and -not (@(Kube 'get' 'secret' 'petrosbank-runtime' '-o' 'jsonpath={.metadata.annotations.meta\.helm\.sh/release-name}') -join '')) 'External runtime Secret exists outside Helm ownership'
    $chartPath = 'helm/petrosbank'
    $localValues = "$chartPath/values-local.yaml"
    $render = @(Invoke-Helm 'template' 'petrosbank' $chartPath '--kube-version' '1.37.0' '-f' $localValues) -join "`n"
    $render | & $kubectlExe @kubeBase apply --dry-run=server --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'Helm render strict API-server dry run failed' }
    HRequire $true 'Complete Helm render accepted by strict Kubernetes API-server dry run'
    Invoke-Helm 'install' 'petrosbank' $chartPath '-f' $localValues '-f' "$chartPath/values-bootstrap.yaml" '--wait=watcher' '--timeout' '10m'
    HRequire (Test-HelmRevision 1) 'Helm infrastructure installation revision one is deployed'
    HRequire (@((Kube-Json 'get' 'deployments' '-o' 'json').items).Count -eq 0) 'Infrastructure phase contains no Java Deployments'
    $sts = (Kube-Json 'get' 'statefulsets' '-o' 'json').items
    HRequire (@($sts).Count -eq 6 -and @($sts | Where-Object { $_.status.readyReplicas -eq 1 -and $_.status.currentReplicas -eq 1 }).Count -eq 6) 'All six stateful infrastructure workloads have one Ready replica'
    $claims = (Kube-Json 'get' 'pvc' '-o' 'json').items
    $boundNames = @($claims | ForEach-Object { $_.spec.volumeName } | Sort-Object -Unique)
    $expectedClaims = @($statefulNames | ForEach-Object { "data-$_-0" })
    HRequire (@($claims).Count -eq 6 -and @($claims | Where-Object { $_.status.phase -eq 'Bound' -and $_.spec.storageClassName -eq 'standard' -and $_.spec.volumeName -and $_.metadata.name -in $expectedClaims }).Count -eq 6 -and $boundNames.Count -eq 6) 'All six expected PVCs bound to distinct persistent volumes'
    $redisAuth = ((@(Kube 'exec' 'statefulset/redis' '--' 'redis-cli' 'ping') -join "`n").Trim())
    $redisNoAuth = ((@(Kube 'exec' 'statefulset/redis' '--' 'sh' '-c' 'unset REDISCLI_AUTH; redis-cli ping 2>&1 || true') -join "`n").Trim())
    HRequire ($redisAuth -eq 'PONG' -and $redisNoAuth -match 'NOAUTH') 'Redis authenticates correctly and rejects unauthenticated commands'
    Kube 'exec' 'statefulset/kafka' '--' 'sh' '-ec' 'KAFKA_HEAP_OPTS="-Xms32m -Xmx128m" /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:29092 --list'
    HRequire $true 'Kafka broker metadata request succeeds'

    Invoke-Helm 'upgrade' 'petrosbank' $chartPath '--reset-values' '-f' $localValues '-f' "$chartPath/values-eureka.yaml" '--wait=watcher' '--timeout' '10m'
    HRequire (Test-HelmRevision 2) 'Helm Eureka upgrade revision two is deployed'
    HRequire (@((Kube-Json 'get' 'deployments' '-o' 'json').items).Count -eq 1 -and (Kube-Json 'get' 'deployment' 'eureka-server' '-o' 'json').status.availableReplicas -eq 1) 'Eureka phase contains exactly one available Java Deployment'
    Invoke-Helm 'upgrade' 'petrosbank' $chartPath '--reset-values' '-f' $localValues '--wait=watcher' '--timeout' '10m'
    HRequire (Test-HelmRevision 3) 'Helm full-stack upgrade revision three is deployed'
    $managed = @((Kube-Json 'get' 'deployments,statefulsets,services,configmaps' '-o' 'json').items | Where-Object { $_.metadata.annotations.'meta.helm.sh/release-name' -eq 'petrosbank' -and $_.metadata.annotations.'meta.helm.sh/release-namespace' -eq $helmNamespace -and $_.metadata.labels.'app.kubernetes.io/managed-by' -eq 'Helm' })
    HRequire ($managed.Count -eq 31 -and @($managed | Where-Object {$_.kind -eq 'Deployment'}).Count -eq 6 -and @($managed | Where-Object {$_.kind -eq 'StatefulSet'}).Count -eq 6 -and @($managed | Where-Object {$_.kind -eq 'Service'}).Count -eq 18 -and @($managed | Where-Object {$_.kind -eq 'ConfigMap'}).Count -eq 1) 'Helm owns all 31 expected namespaced resources'
    $deployments = (Kube-Json 'get' 'deployments' '-o' 'json').items
    HRequire (@($deployments).Count -eq 6 -and @($deployments | Where-Object { $_.status.readyReplicas -eq 1 -and $_.status.availableReplicas -eq 1 }).Count -eq 6) 'All six Java Deployments have one Ready and Available replica'
    $pods = (Kube-Json 'get' 'pods' '-o' 'json').items
    HRequire (Kube-ReadyPods $pods) 'Exactly twelve banking pods Running and Ready'
    $services = (Kube-Json 'get' 'services' '-o' 'json').items
    HRequire (@($services).Count -eq 18 -and @($services | Where-Object { $_.spec.type -eq 'ClusterIP' -and -not $_.spec.externalIPs -and -not $_.spec.ports.nodePort -and -not ($_.spec.ports.port -contains 9091) }).Count -eq 18 -and @($services | Where-Object { $_.spec.clusterIP -eq 'None' }).Count -eq 6) 'Eighteen internal Services including six headless Services and no management Service port'
    HWait 'All twelve ordinary Services have a Ready EndpointSlice address' {
        $slices = (Kube-Json 'get' 'endpointslices' '-o' 'json').items
        foreach ($svc in @($kubePorts.Keys) + $statefulNames) {
            $ready = @($slices | Where-Object { $_.metadata.labels.'kubernetes.io/service-name' -eq $svc } | ForEach-Object { $_.endpoints } | Where-Object { $_.conditions.ready -eq $true -and $_.addresses.Count -ge 1 })
            if ($ready.Count -ne 1) { return $false }
        }
        return $true
    } 120
    $appIps = @{}
    $appPodNames = @{}
    foreach ($svc in $kubePorts.Keys) {
        $pod = @($pods | Where-Object { $_.metadata.labels.'app.kubernetes.io/name' -eq $svc })
        if ($pod.Count -ne 1 -or -not $pod[0].status.podIP) { throw "Application pod identity missing: $svc" }
        $ip = [string]$pod[0].status.podIP
        $appIps[$svc] = $ip
        $appPodNames[$svc] = [string]$pod[0].metadata.name
        $health = (Kube-Curl '--fail' "http://${ip}:9091/actuator/health") | ConvertFrom-Json
        HRequire ($health.status -eq 'UP' -and -not $health.PSObject.Properties['components']) "$svc private health is UP without details"
        $metric = Kube-Curl '--fail' "http://${ip}:9091/actuator/prometheus"
        HRequire (@($metric -split '\r?\n' | Where-Object { $_.StartsWith('jvm_memory_used_bytes{') -and $_.Contains('application="' + $svc + '"') }).Count -gt 0) "$svc exports application-tagged JVM metrics to a pod peer"
        HRequire ((Kube-Code "http://${ip}:$($kubePorts[$svc])/actuator/prometheus") -in @('401','403','404')) "$svc application listener does not expose metrics"
    }
    HWait 'Eureka contains the five expected application registrations with actual pod names and IPs' {
        try {
            $registry = (Kube-Curl '--fail' '-H' 'Accept: application/json' 'http://eureka-server:8761/eureka/apps') | ConvertFrom-Json
            $registrations = @($registry.applications.application)
            if ($registrations.Count -ne 5) { return $false }
            foreach ($svc in $kubePorts.Keys | Where-Object { $_ -ne 'eureka-server' }) {
                $app = @($registrations | Where-Object { $_.name -eq $svc.ToUpperInvariant() })
                if ($app.Count -ne 1 -or @($app[0].instance | Where-Object { $_.status -eq 'UP' -and $_.ipAddr -eq $appIps[$svc] -and $_.instanceId -eq $appPodNames[$svc] }).Count -ne 1) { return $false }
            }
            return $true
        } catch { return $false }
    } 180
    HWait 'Gateway discovery routes reach protected User Account and Transaction endpoints' {
        try {
            foreach ($path in @('/api/v1/users/1','/api/v1/accounts/1','/api/v1/transactions/balance/1')) {
                if ((Kube-Code "http://127.0.0.1:8080$path") -notin @('401','403')) { return $false }
            }
            return $true
        } catch { return $false }
    } 180
    foreach ($migration in @(@{s='user-db';d='usersdb';n=3},@{s='account-db';d='accountdb';n=2},@{s='transaction-db';d='transactiondb';n=5},@{s='notification-db';d='notificationdb';n=2})) {
        $versions = ((1..$migration.n) | ForEach-Object { "'$_'" }) -join ','
        HRequire ((Kube-Sql $migration.s $migration.d "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ($versions)") -eq [string]$migration.n) "$($migration.s) expected Flyway versions applied"
    }
    Write-Host '=== HELM BANKING SMOKE ===' -ForegroundColor Cyan
    $kEmail = "k8s-$([guid]::NewGuid().ToString('N'))@example.invalid"
    $kPassword = 'Kubernetes-Test123!'
    $registered = Kube-Post '/api/v1/users/register' @{firstName='Kubernetes';lastName='Test';email=$kEmail;password=$kPassword;phone='99999999';roles=@('ROLE_USER')}
    HRequire ($registered.email -ceq $kEmail) 'Customer registration through Gateway succeeds'
    $kAuth = Kube-Post '/api/v1/users/login' @{email=$kEmail;password=$kPassword}
    HRequire ($kAuth.accessToken -and $kAuth.refreshToken -and $kAuth.email -ceq $kEmail) 'Customer login through Gateway succeeds'
    $kHeaders = @{Authorization="Bearer $($kAuth.accessToken)"}
    $kAuth = $null
    $kAccount = Kube-Post '/api/v1/accounts' @{accountType='SAVINGS';accountName='Disposable Kubernetes smoke'} $kHeaders
    $kNumber = [long]$kAccount.accountNumber
    HRequire ($kNumber -gt 0) 'Account creation through Gateway succeeds'
    HWait 'Transaction Service validates the new account through Feign before the first deposit' {
        try {
            $res = Kube-Curl '-H' "Authorization: $($kHeaders.Authorization)" '-w' '\n%{http_code}' "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber"
            return ($res -match 'Account number does not exist' -and $res -match '\r?\n404$')
        } catch { return $false }
    } 120
    $kHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $kRequest = @{accountNumber=$kNumber;amount=25.50;description='74B Helm smoke'}
    $kDeposit = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    $kTxId = [string]$kDeposit.transactionId
    HRequire ($kDeposit.status -eq 'COMPLETED' -and [decimal]$kDeposit.accountBalance -eq 25.50 -and $kTxId -match '^TXN[0-9a-fA-F-]{36}$') 'Deposit commits through Gateway with authoritative balance 25.50'
    $kReplay = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    HRequire ($kReplay.transactionId -eq $kTxId -and [decimal]$kReplay.accountBalance -eq 25.50) 'Same idempotency key returns the original deposit result'
    HRequire ((Kube-TxSql 'SELECT count(*) FROM transactions') -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1' -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=25.50") -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_outbox') -eq '1') 'Exactly one transaction reservation and outbox row with unchanged authoritative balance'
    $kEventId = Kube-TxSql "SELECT event_id FROM transaction_outbox WHERE transaction_id='$kTxId'"
    if ($kEventId -notmatch '^[0-9a-fA-F-]{36}$') { throw 'Invalid Kubernetes outbox event identity' }
    HWait 'Transactional Outbox publishes the actual committed event to Kafka' { (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$kEventId' AND published_at IS NOT NULL") -eq '1' } 180
    HWait 'Notification consumer records that event and retains a durable retry intent' { (Kube-InboxSql "SELECT count(*) FROM processed_events WHERE event_id='$kEventId' AND event_type='TRANSACTION_DEPOSITED'") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$kEventId' AND delivered_at IS NULL AND attempts>0") -eq '1' } 180
    HWait 'Durable balance projection converges to version one and 25.50' { (Kube-TxSql "SELECT count(*) FROM balance_projection WHERE account_number=$kNumber AND projection_version=1 AND balance=25.50 AND delivered_at IS NOT NULL") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=25.50 AND balance_projection_version=1") -eq '1' } 180
    $kBalance = (Kube-Curl '--fail' '-H' "Authorization: $($kHeaders.Authorization)" "http://127.0.0.1:8080/api/v1/transactions/balance/$kNumber") | ConvertFrom-Json
    HRequire ([long]$kBalance.accountNumber -eq $kNumber -and [decimal]$kBalance.balance -eq 25.50) 'Gateway reads the correct authoritative balance'
    $projectionProbe = @{accountNumber=$kNumber;balance=25.50;projectionVersion=1} | ConvertTo-Json -Compress
    $gatewayProjectionCode = Kube-Curl '-o' '/dev/null' '-w' '%{http_code}' '-X' 'PUT' '-H' 'Content-Type: application/json' '--data-binary' $projectionProbe "http://127.0.0.1:8080/internal/v1/balance-projections/$kNumber"
    $directProjectionCode = Kube-Curl '-o' '/dev/null' '-w' '%{http_code}' '-X' 'PUT' '-H' 'Content-Type: application/json' '--data-binary' $projectionProbe "http://account-service:8082/internal/v1/balance-projections/$kNumber"
    HRequire ($gatewayProjectionCode -eq '404' -and $directProjectionCode -eq '403') 'Internal projection route remains inaccessible through Gateway and rejects unauthenticated direct calls'
    $finalPods = (Kube-Json 'get' 'pods' '-o' 'json').items
    HRequire ((Kube-ReadyPods $finalPods) -and (Kube-TxSql 'SELECT count(*) FROM transactions') -eq '1' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '1' -and (Kube-TxSql "SELECT count(*) FROM account_balances WHERE account_number=$kNumber AND balance=25.50") -eq '1' -and (Kube-AccountSql "SELECT count(*) FROM account WHERE account_number=$kNumber AND balance=25.50 AND balance_projection_version=1") -eq '1') 'Final twelve Ready pods and financial consistency verified'
    Kube 'get' 'pods,services,pvc' '-o' 'wide'

    Write-Host '=== HELM RESOURCE UPGRADE AND ROLLBACK ===' -ForegroundColor Cyan
    $claimFingerprint = Get-HelmClaimFingerprint
    $statefulFingerprint = Get-HelmStatefulFingerprint
    $gatewayUid = Get-HelmGatewayUid
    $gateway = Kube-Json 'get' 'deployment' 'api-gateway' '-o' 'json'
    HRequire ($gateway.spec.template.spec.containers[0].resources.requests.cpu -eq '100m' -and $gatewayUid) 'Initial Gateway resource request and pod identity captured'
    Invoke-Helm 'upgrade' 'petrosbank' $chartPath '--reset-values' '-f' $localValues '-f' "$chartPath/values-upgrade-smoke.yaml" '--wait=watcher' '--timeout' '10m'
    HRequire (Test-HelmRevision 4) 'Helm resource-only upgrade revision four is deployed'
    Kube 'rollout' 'status' 'deployment/api-gateway' '--timeout=600s'
    $newGateway = Kube-Json 'get' 'deployment' 'api-gateway' '-o' 'json'
    $newGatewayUid = Get-HelmGatewayUid
    HRequire ($newGateway.spec.template.spec.containers[0].resources.requests.cpu -eq '150m' -and $newGatewayUid -and $newGatewayUid -ne $gatewayUid) 'Gateway CPU request changes and a new Ready pod replaces the old pod'
    HRequire ((Get-HelmClaimFingerprint) -ceq $claimFingerprint -and (Get-HelmStatefulFingerprint) -ceq $statefulFingerprint) 'Resource upgrade preserves all six PVC and StatefulSet pod identities'
    HWait 'Gateway discovery routes recover after Helm resource upgrade' { Test-HelmGatewayRoute } 180
    $kAuth = Kube-Post '/api/v1/users/login' @{email=$kEmail;password=$kPassword}
    if (-not $kAuth.accessToken) { throw 'Helm upgrade reauthentication failed' }
    $kHeaders.Authorization = "Bearer $($kAuth.accessToken)"
    $kAuth = $null
    HRequire (Test-HelmFinancialState) 'Helm resource upgrade preserves authoritative and projected balance and idempotency state'
    Invoke-Helm 'rollback' 'petrosbank' '3' '--wait=watcher' '--timeout' '10m'
    HRequire (Test-HelmRevision 5) 'Helm rollback to revision three creates deployed revision five'
    Kube 'rollout' 'status' 'deployment/api-gateway' '--timeout=600s'
    $rolledGateway = Kube-Json 'get' 'deployment' 'api-gateway' '-o' 'json'
    $rolledGatewayUid = Get-HelmGatewayUid
    HRequire ($rolledGateway.spec.template.spec.containers[0].resources.requests.cpu -eq '100m' -and $rolledGatewayUid -and $rolledGatewayUid -ne $newGatewayUid) 'Rollback restores original CPU request in a newly Ready Gateway pod'
    HRequire ((Get-HelmClaimFingerprint) -ceq $claimFingerprint -and (Get-HelmStatefulFingerprint) -ceq $statefulFingerprint) 'Rollback preserves all six PVC and StatefulSet pod identities'
    HWait 'Gateway discovery routes recover after Helm rollback' { Test-HelmGatewayRoute } 180
    $kAuth = Kube-Post '/api/v1/users/login' @{email=$kEmail;password=$kPassword}
    if (-not $kAuth.accessToken) { throw 'Helm rollback reauthentication failed' }
    $kHeaders.Authorization = "Bearer $($kAuth.accessToken)"
    $kAuth = $null
    HRequire (Test-HelmFinancialState) 'Helm rollback preserves authoritative and projected balance and idempotency state'
    $history = ((@(Invoke-Helm 'history' 'petrosbank' '-o' 'json') -join "`n") | ConvertFrom-Json)
    HRequire (@($history).Count -eq 5 -and @($history | Where-Object { $_.status -eq 'deployed' -and [int]$_.revision -eq 5 }).Count -eq 1) 'Helm release history records all five revisions and deployed rollback'
    Invoke-Helm 'history' 'petrosbank'
    Write-Host '=== HELM UNINSTALL BOUNDARIES ===' -ForegroundColor Cyan
    Invoke-Helm 'uninstall' 'petrosbank' '--wait=watcher' '--timeout' '10m'
    HWait 'Helm uninstall removes release workloads services and ConfigMap' {
        $remaining = @((Kube-Json 'get' 'deployments,statefulsets,services,configmaps,pods' '-o' 'json').items | Where-Object { $_.metadata.name -ne 'kube-root-ca.crt' })
        return ($remaining.Count -eq 0)
    } 180
    HRequire ((Get-HelmClaimFingerprint) -ceq $claimFingerprint) 'Helm uninstall retains all six original bound PVC identities'
    $finalSecretUid = (@(Kube 'get' 'secret' 'petrosbank-runtime' '-o' 'jsonpath={.metadata.uid}') -join '').Trim()
    HRequire ($finalSecretUid -ceq $secretUid -and (Kube-Json 'get' 'namespace' $helmNamespace '-o' 'json').metadata.uid -eq $helmNs.metadata.uid) 'Helm uninstall retains externally managed Secret and namespace'
    Write-Host 'HELM VERIFICATION PASSED' -ForegroundColor Green
    Write-Host '=== KUBERNETES OBSERVABILITY AND RESILIENCE ===' -ForegroundColor Cyan
    $originalKey = [string]$kHeaders['Idempotency-Key']
    if ($originalKey -notmatch '^[0-9a-fA-F-]{36}$') { throw 'Invalid original idempotency key' }
    # Verify the early-tested image has not been replaced before kind import.
    $currentAgentImageId = (& docker image inspect --format '{{.Id}}' 'petrosbank-local/otel-agent:2.33.1') -join ''
    if ($LASTEXITCODE -ne 0 -or $currentAgentImageId -cne $agentImageId) { throw 'Verified agent image identity changed before import' }
    & $kindExe load docker-image 'petrosbank-local/otel-agent:2.33.1' --name $cluster
    if ($LASTEXITCODE -ne 0) { throw 'Agent import failed' }
    RRequire $true 'Versioned agent image contains the verified Maven JAR and is imported into kind'
    $grafanaPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
    $grafanaBasic = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:' + $grafanaPassword))
    $secretJson = @{apiVersion='v1';kind='Secret';metadata=@{name='petrosbank-monitoring';namespace=$helmNamespace};type='Opaque';stringData=@{GRAFANA_ADMIN_PASSWORD=$grafanaPassword}} | ConvertTo-Json -Depth 8 -Compress
    $secretJson | & $kubectlExe @kubeBase create --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'Monitoring Secret creation failed' }
    $secretJson = $null
    $monitorSecret = @(Kube 'get' 'secret' 'petrosbank-monitoring' '-o' 'jsonpath={.metadata.uid}') -join ''
    RRequire ($monitorSecret -and -not (@(Kube 'get' 'secret' 'petrosbank-monitoring' '-o' 'jsonpath={.metadata.annotations.meta\.helm\.sh/release-name}') -join '')) 'Grafana credential Secret is external to Helm'
    $obsValues = "$chartPath/values-observability.yaml"
    $render = @(Invoke-Helm 'template' 'petrosbank' $chartPath '--kube-version' '1.37.0' '-f' $localValues '-f' $obsValues) -join "`n"
    $render | & $kubectlExe @kubeBase apply --dry-run=server --validate=strict -f - -o name
    if ($LASTEXITCODE -ne 0) { throw 'Observability render rejected by Kubernetes API server' }
    RRequire $true 'Optional 45-resource observability render passes strict API-server validation'
    Invoke-Helm 'install' 'petrosbank' $chartPath '-f' $localValues '-f' "$chartPath/values-bootstrap.yaml" '--wait=watcher' '--timeout' '10m'
    RRequire (Test-HelmRevision 1) 'Helm reinstall starts infrastructure on retained claims'
    Invoke-Helm 'upgrade' 'petrosbank' $chartPath '--reset-values' '-f' $localValues '-f' "$chartPath/values-eureka.yaml" '--wait=watcher' '--timeout' '10m'
    RRequire (Test-HelmRevision 2) 'Helm reinstall restores Eureka'
    Invoke-Helm 'upgrade' 'petrosbank' $chartPath '--reset-values' '-f' $localValues '-f' $obsValues '--wait=watcher' '--timeout' '10m'
    RRequire (Test-HelmRevision 3) 'Helm full observability deployment is deployed'
    $obsPods = @((Kube-Json 'get' 'pods' '-o' 'json').items)
    RRequire ($obsPods.Count -eq 15 -and @($obsPods | Where-Object {$_.status.phase -eq 'Running' -and @($_.status.conditions | Where-Object {$_.type -eq 'Ready' -and $_.status -eq 'True'}).Count -eq 1}).Count -eq 15) 'All fifteen banking and monitoring pods are Ready'
    $obsObjects = @((Kube-Json 'get' 'deployments,statefulsets,services,configmaps' '-o' 'json').items | Where-Object { $_.metadata.name -ne 'kube-root-ca.crt' })
    RRequire ($obsObjects.Count -eq 45 -and @($obsObjects | Where-Object {$_.metadata.annotations.'meta.helm.sh/release-name' -eq 'petrosbank' -and $_.metadata.annotations.'meta.helm.sh/release-namespace' -eq $helmNamespace}).Count -eq 45) 'Helm owns all forty-five expected namespaced resources'
    $obsServices = @((Kube-Json 'get' 'services' '-o' 'json').items)
    RRequire ($obsServices.Count -eq 27 -and @($obsServices | Where-Object {$_.spec.type -eq 'ClusterIP' -and -not $_.spec.externalIPs -and -not @($_.spec.ports | Where-Object {$_.nodePort}).Count}).Count -eq 27) 'All twenty-seven Services remain internal ClusterIP Services'
    $allClaims = RClaimFingerprint
    RRequire ((RClaimFingerprint $true) -ceq $claimFingerprint -and $allClaims) 'Reinstall reuses six original banking PVCs and binds two monitoring PVCs'
    foreach ($svc in $kubePorts.Keys) {
        $pod = RPod $svc
        $init = $pod.spec.initContainers[0]
        $ctr = $pod.spec.containers[0]
        $envMap = @{}; foreach ($e in $ctr.env) { $envMap[$e.name] = $e.value }
        $podJarHash = @(Kube 'exec' $pod.metadata.name '--' 'sha256sum' '/opt/petrosbank/opentelemetry-javaagent.jar')
        RRequire ($init.image -eq 'petrosbank-local/otel-agent:2.33.1' -and $init.securityContext.runAsNonRoot -eq $true -and $pod.status.initContainerStatuses[0].state.terminated.exitCode -eq 0 -and $ctr.volumeMounts[0].readOnly -eq $true -and $envMap.OTEL_SERVICE_NAME -eq $svc -and $envMap.OTEL_METRICS_EXPORTER -eq 'none' -and $envMap.OTEL_LOGS_EXPORTER -eq 'none' -and $envMap.OTEL_TRACES_EXPORTER -eq 'otlp' -and $envMap.JAVA_TOOL_OPTIONS -match '-Xmx256m.*-javaagent:' -and ($podJarHash[0] -split '\s+')[0] -ieq $agentHash) "$svc loads the verified agent through a non-root init container and read-only mount"
    }
    RWait 'Eureka rediscovers all five actual Helm pod identities' { RRegistry } 300
    RWait 'Prometheus collects all six application targets and itself' { (RValue 'sum(up{job="petrosbank-applications"})' 6) -and (RValue 'count(up{job="petrosbank-applications"})' 6) -and (RValue 'up{job="prometheus"}' 1) } 240
    RWait 'Kubernetes Prometheus stores JVM metrics with all six exact application identities' {
        $series = @(RQuery 'count by(application) (jvm_memory_used_bytes{job="petrosbank-applications"})')
        return ($series.Count -eq 6 -and (@($series | ForEach-Object {$_.metric.application} | Sort-Object) -join '|') -ceq (@($kubePorts.Keys | Sort-Object) -join '|'))
    } 180
    RWait 'Prometheus loads and evaluates all five original alert rules' {
        $rules = @((RProm '/api/v1/rules').data.groups | ForEach-Object { $_.rules })
        $names = @('PetrosBankServiceDown','PetrosBankDeliveryRetrying','PetrosBankDeliveryBacklog','PetrosBankDeliveryMetricUnknown','PetrosBankDeliveryMetricMissing') | Sort-Object
        return ($rules.Count -eq 5 -and (@($rules.name | Sort-Object) -join '|') -ceq ($names -join '|') -and @($rules | Where-Object {$_.health -ne 'ok'}).Count -eq 0)
    } 180
    RRequire ((Kube-Code 'http://grafana:3000/api/datasources/uid/petrosbank-prometheus') -in @('401','403')) 'Kubernetes Grafana rejects unauthenticated datasource access'
    $ds = RGrafana '/api/datasources/uid/petrosbank-prometheus'
    RRequire ($ds.uid -eq 'petrosbank-prometheus' -and $ds.url -eq 'http://prometheus:9090' -and $ds.type -eq 'prometheus') 'Kubernetes Grafana provisions the real Prometheus datasource'
    foreach ($spec in @(@{Uid='petrosbank-services';Panels=6},@{Uid='petrosbank-delivery';Panels=4})) {
        RWait "Kubernetes Grafana provisions $($spec.Uid) with $($spec.Panels) panels" {
            $dash = RGrafana ('/api/dashboards/uid/' + $spec.Uid)
            return ($dash.dashboard.uid -eq $spec.Uid -and $dash.meta.provisioned -eq $true -and @($dash.dashboard.panels).Count -eq $spec.Panels)
        } 120
    }
    $proxy = RGrafana ('/api/datasources/proxy/uid/petrosbank-prometheus/api/v1/query?query=' + [uri]::EscapeDataString('sum(up{job="petrosbank-applications"})'))
    RRequire ($proxy.status -eq 'success' -and @($proxy.data.result).Count -eq 1 -and $proxy.data.result[0].value[1] -eq '6') 'Grafana proxy queries actual Kubernetes metrics'
    foreach ($file in Get-ChildItem 'monitoring/grafana/dashboards/*.json') {
        $dashboard = Get-Content -LiteralPath $file.FullName -Raw | ConvertFrom-Json
        foreach ($panel in $dashboard.panels) { foreach ($target in $panel.targets) { $null = RQuery $target.expr } }
    }
    RRequire $true 'All ten dashboard queries execute against Kubernetes Prometheus'
    RStartTraceForward
    RWait 'Jaeger v3 API and all six OpenTelemetry service identities are available' { (RTrace 'ready') -and (RTrace 'services') } 240
    RLogin
    RRequire ((RBalance 25.50) -and (RFinancial '25.50' 1 1)) 'Helm reinstall restores original monetary state and durable event from retained PVCs'
    $replay = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    RRequire ($replay.transactionId -eq $kTxId -and [decimal]$replay.accountBalance -eq 25.50 -and (RFinancial '25.50' 1 1)) 'Idempotent deposit survives full Helm uninstall and reinstall'
    RRequire (RKafkaOriginal) 'Original transaction event is readable from the retained Kafka log'
    $traceId = [guid]::NewGuid().ToString('N'); $correlation = [guid]::NewGuid().ToString('N')
    RRequire (RBalance 25.50 (Trace-Headers $kHeaders $traceId $correlation)) 'Sampled Kubernetes Gateway request returns the original balance'
    RWait 'Jaeger contains connected Kubernetes Gateway Transaction Account HTTP trace' { RTrace 'http' $traceId } 180
    RWait 'Kubernetes transaction log correlates with the exact exported trace and span' { RTraceLog $traceId $correlation } 180
    # Create one additional non-monetary account for a fresh account-events trace.
    $accountTrace = [guid]::NewGuid().ToString('N')
    $extraAccount = Kube-Post '/api/v1/accounts' @{accountType='CHECKING';accountName='74C tracing account'} (Trace-Headers $kHeaders $accountTrace ([guid]::NewGuid().ToString('N')))
    RRequire ([long]$extraAccount.accountNumber -gt 0 -and [long]$extraAccount.accountNumber -ne $kNumber) 'Fresh account creation succeeds with tracing enabled'
    RWait 'Exact Kubernetes account HTTP Kafka producer and Notification consumer trace is connected' { RTrace 'account-kafka' $accountTrace } 180
    Write-Host '=== POD REPLACEMENT AND DURABLE STORAGE ===' -ForegroundColor Cyan
    foreach ($name in @('user-db','account-db','transaction-db','notification-db')) { RReplace $name }
    # Re-login just before Redis replacement; verify the exact active-session marker and same JWT afterwards.
    RWait 'Gateway discovery routes recover after PostgreSQL pod replacements' { Test-HelmGatewayRoute } 240
    RLogin
    $jwtPayload = ($kHeaders.Authorization -split '\.')[1].Replace('-','+').Replace('_','/')
    $jwtPayload += '=' * ((4 - $jwtPayload.Length % 4) % 4)
    $claims = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($jwtPayload)) | ConvertFrom-Json
    if ([string]$claims.sid -notmatch '^[0-9a-fA-F-]{36}$' -or [string]$claims.userId -notmatch '^\d+$') { throw 'Unexpected session claims' }
    $sessionKey = 'petrosbank:auth:session:' + $claims.sid
    RRequire ((@(Kube 'exec' 'redis-0' '--' 'redis-cli' '--raw' 'GET' $sessionKey) -join '').Trim() -eq [string]$claims.userId) 'Exact authenticated Redis session marker captured before pod deletion'
    RReplace 'redis'
    RRequire ((@(Kube 'exec' 'redis-0' '--' 'redis-cli' '--raw' 'GET' $sessionKey) -join '').Trim() -eq [string]$claims.userId) 'Redis AOF restores the same active-session marker from its PVC'
    RWait 'Same access token still authorizes banking after Redis pod replacement' { RBalance 25.50 } 180
    RRequire ((RClaimFingerprint) -ceq $allClaims -and (RFinancial '25.50' 1 1) -and (Kube-Sql 'user-db' 'usersdb' "SELECT count(*) FROM users WHERE id=$($claims.userId) AND email='$kEmail'") -eq '1') 'Four PostgreSQL and Redis replacements preserve claims and original user and financial records'
    foreach ($name in @('user-service','transaction-service','notification-service','api-gateway','eureka-server')) { RReplace $name }
    RWait 'Eureka registers replacement Java pods with actual current names and IPs' { RRegistry } 300
    RWait 'Gateway routing recovers after Java pod replacements' { Test-HelmGatewayRoute } 240
    RLogin
    RRequire ((RBalance 25.50) -and (RFinancial '25.50' 1 1)) 'Java pod replacement preserves original authoritative and projected balances and idempotency'
    # Hold Account Service offline long enough for real scrape alert evaluation, then restore its replica.
    $oldAccountUid = (RPod 'account-service').metadata.uid
    Kube 'scale' 'deployment/account-service' '--replicas=0'
    RWait 'Account Service pod is genuinely absent during outage' { @((Kube-Json 'get' 'pods' '-l' 'app.kubernetes.io/name=account-service' '-o' 'json').items).Count -eq 0 } 180
    RWait 'Kubernetes Prometheus detects Account Service outage and fires the real down alert' { (RValue 'up{job="petrosbank-applications",application="account-service"}' 0) -and (RAlert 'PetrosBankServiceDown' 'account-service') } 180
    Kube 'scale' 'deployment/account-service' '--replicas=1'
    RWait 'Account Service recovers with a new Ready pod UID' { (RPod 'account-service').metadata.uid -ne $oldAccountUid } 360
    RWait 'Prometheus observes Account Service recovery and clears its down alert' { (RValue 'up{job="petrosbank-applications",application="account-service"}' 1) -and (RAlert 'PetrosBankServiceDown' 'account-service' '' $false) } 180
    RWait 'Eureka and Gateway discover recovered Account Service' { (RRegistry) -and (Test-HelmGatewayRoute) } 300
    RLogin
    RWait 'Banking request succeeds after Account Service recovery' { RBalance 25.50 } 180
    Write-Host '=== KAFKA OUTAGE AND STATEFUL RECOVERY ===' -ForegroundColor Cyan
    $oldKafkaUid = (RPod 'kafka').metadata.uid
    Kube 'scale' 'statefulset/kafka' '--replicas=0'
    RWait 'Kafka StatefulSet pod is genuinely absent' { @((Kube-Json 'get' 'pods' '-l' 'app.kubernetes.io/name=kafka' '-o' 'json').items).Count -eq 0 } 240
    $newHeaders = @{} + $kHeaders; $newHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $newRequest = @{accountNumber=$kNumber;amount=10.00;description='74C Kafka outage'}
    $newDeposit = Kube-Post '/api/v1/transactions/deposit' $newRequest $newHeaders
    $newTxId = [string]$newDeposit.transactionId
    RRequire ($newDeposit.status -eq 'COMPLETED' -and [decimal]$newDeposit.accountBalance -eq 35.50 -and $newTxId -match '^TXN[0-9a-fA-F-]{36}$' -and $newTxId -ne $kTxId) 'New monetary deposit commits while Kubernetes Kafka is offline'
    $newEvent = Kube-TxSql "SELECT event_id FROM transaction_outbox WHERE transaction_id='$newTxId'"
    if ($newEvent -notmatch '^[0-9a-fA-F-]{36}$') { throw 'Invalid new outbox event' }
    RWait 'Outbox durably records the new pending event and retry during Kafka outage' { (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$newEvent' AND published_at IS NULL AND attempts>0") -eq '1' } 180
    RWait 'Kubernetes Prometheus fires outbox retry alert on actual Kafka outage' { (RValue 'petrosbank_delivery_retrying{job="petrosbank-applications",application="transaction-service",queue="transaction_outbox"}' 1) -and (RAlert 'PetrosBankDeliveryRetrying' 'transaction-service' 'transaction_outbox') } 180
    $newReplay = Kube-Post '/api/v1/transactions/deposit' $newRequest $newHeaders
    RRequire ($newReplay.transactionId -eq $newTxId -and (Kube-TxSql 'SELECT count(*) FROM transactions') -eq '2' -and (Kube-TxSql 'SELECT count(*) FROM transaction_idempotency') -eq '2') 'Replay during Kafka outage does not duplicate money or reservations'
    Kube 'scale' 'statefulset/kafka' '--replicas=1'
    RWait 'Kafka StatefulSet restores a new Ready pod UID' { (RPod 'kafka').metadata.uid -ne $oldKafkaUid } 360
    RRequire ((RClaimFingerprint) -ceq $allClaims) 'Kafka recovery preserves all eight original bound PVC identities'
    RRequire (RKafkaOriginal) 'Original Kafka transaction event survives actual broker pod replacement'
    RWait 'New outbox event is acknowledged and received by the Notification consumer after Kafka recovery' { (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$newEvent' AND published_at IS NOT NULL") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM processed_events WHERE event_id='$newEvent'") -eq '1' -and (Kube-InboxSql "SELECT count(*) FROM notification_inbox WHERE event_id='$newEvent' AND delivered_at IS NULL AND attempts>0") -eq '1' } 240
    RWait 'Recovered Kubernetes outbox has a connected Kafka producer-to-consumer trace' { RTrace 'outbox-kafka' } 180
    RWait 'Prometheus observes recovered outbox and clears retry alert' { (RValue 'petrosbank_delivery_pending{job="petrosbank-applications",application="transaction-service",queue="transaction_outbox"}' 0) -and (RValue 'petrosbank_delivery_retrying{job="petrosbank-applications",application="transaction-service",queue="transaction_outbox"}' 0) -and (RAlert 'PetrosBankDeliveryRetrying' 'transaction-service' 'transaction_outbox' $false) } 180
    RWait 'New projection converges to version two and 35.50 with exactly two monetary transactions' { RFinancial '35.50' 2 2 } 240
    Write-Host '=== MONITORING POD REPLACEMENT AND TRACE BACKEND OUTAGE ===' -ForegroundColor Cyan
    RWait 'All six targets are scraped after banking pod recovery' { RValue 'sum(up{job="petrosbank-applications"})' 6 } 180
    $historicalAt = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds().ToString([Globalization.CultureInfo]::InvariantCulture)
    RRequire (RValue 'sum(up{job="petrosbank-applications"})' 6 $historicalAt) 'Historical six-target sample captured before Prometheus deletion'
    RReplace 'prometheus'
    RWait 'Prometheus retains the historical sample after actual pod replacement' { RValue 'sum(up{job="petrosbank-applications"})' 6 $historicalAt } 180
    # Create one non-provisioned folder via Grafana v1 API; its UID is evidence of durable DB state,
    # unlike a provisioned dashboard that could be recreated from a ConfigMap.
    $folderName = 'pb-' + [guid]::NewGuid().ToString('N').Substring(0,20)
    $folderPath = '/apis/folder.grafana.app/v1/namespaces/default/folders'
    $folderBody = @{metadata=@{name=$folderName};spec=@{title='PetrosBank disposable persistence marker'}} | ConvertTo-Json -Depth 6 -Compress
    $folder = (Kube-Curl '--fail' '-X' 'POST' '-H' "Authorization: $grafanaBasic" '-H' 'Content-Type: application/json' '--data-binary' $folderBody "http://grafana:3000$folderPath") | ConvertFrom-Json
    $folderUid = [string]$folder.metadata.uid
    RRequire ($folder.metadata.name -ceq $folderName -and $folderUid -and $folder.spec.title -eq 'PetrosBank disposable persistence marker') 'Grafana creates a non-provisioned persistence marker through the folder v1 API'
    RReplace 'grafana'
    RWait 'Grafana retains the same non-provisioned folder UID and title after pod replacement' {
        $savedFolder = RGrafana "$folderPath/$folderName"
        return ($savedFolder.metadata.uid -ceq $folderUid -and $savedFolder.metadata.name -ceq $folderName -and $savedFolder.spec.title -eq 'PetrosBank disposable persistence marker')
    } 180
    RWait 'Grafana retains provisioned dashboard and authenticates after actual pod replacement' { $dash = RGrafana '/api/dashboards/uid/petrosbank-delivery'; $dash.dashboard.uid -eq 'petrosbank-delivery' -and $dash.meta.provisioned -eq $true } 180
    RRequire ((RClaimFingerprint) -ceq $allClaims) 'Both monitoring pod replacements preserve all eight PVC identities'
    RLogin
    RStopTraceForward
    $oldJaegerUid = (RPod 'jaeger').metadata.uid
    Kube 'scale' 'deployment/jaeger' '--replicas=0'
    RWait 'Jaeger pod is genuinely absent before trace backend availability test' { @((Kube-Json 'get' 'pods' '-l' 'app.kubernetes.io/name=jaeger' '-o' 'json').items).Count -eq 0 } 180
    RRequire (RBalance 35.50 (Trace-Headers $kHeaders ([guid]::NewGuid().ToString('N')) ([guid]::NewGuid().ToString('N')))) 'Banking read succeeds while Kubernetes Jaeger is offline'
    Kube 'scale' 'deployment/jaeger' '--replicas=1'
    RWait 'Jaeger recovers with a new Ready pod UID' { (RPod 'jaeger').metadata.uid -ne $oldJaegerUid } 360
    RStartTraceForward
    RWait 'Jaeger v3 query API is ready after pod recovery' { RTrace 'ready' } 180
    $newTraceId = [guid]::NewGuid().ToString('N'); $newCorrelation = [guid]::NewGuid().ToString('N')
    RRequire (RBalance 35.50 (Trace-Headers $kHeaders $newTraceId $newCorrelation)) 'Fresh sampled banking request succeeds after Kubernetes Jaeger recovery'
    RWait 'Fresh distributed trace and exact log span arrive after Jaeger recovery' { (RTrace 'http' $newTraceId) -and (RTraceLog $newTraceId $newCorrelation) } 180
    RWait 'All six final application scrape targets recover' { RValue 'sum(up{job="petrosbank-applications"})' 6 } 180
    $lastReplay = Kube-Post '/api/v1/transactions/deposit' $kRequest $kHeaders
    RRequire ($lastReplay.transactionId -eq $kTxId -and [decimal]$lastReplay.accountBalance -eq 25.50 -and (RFinancial '35.50' 2 2)) 'Original idempotent response survives every replacement without changing the new balance'
    RRequire ((RFinancial '35.50' 2 2) -and (RClaimFingerprint) -ceq $allClaims -and (RBalance 35.50) -and (Kube-TxSql "SELECT count(*) FROM transaction_outbox WHERE event_id='$newEvent' AND published_at IS NOT NULL") -eq '1') 'Final financial state remains exactly 35.50 two transactions two reservations and delivered projection version two'
    $finalObsPods = @((Kube-Json 'get' 'pods' '-o' 'json').items)
    RRequire ($finalObsPods.Count -eq 15 -and @($finalObsPods | Where-Object {$_.status.phase -eq 'Running' -and @($_.status.conditions | Where-Object {$_.type -eq 'Ready' -and $_.status -eq 'True'}).Count -eq 1}).Count -eq 15) 'Final Kubernetes observability stack has fifteen Ready pods'
    Kube 'get' 'pods,services,pvc' '-o' 'wide'
    RStopTraceForward
    Write-Host 'KUBERNETES OBSERVABILITY AND RESILIENCE VERIFICATION PASSED' -ForegroundColor Green
} catch {
    $kubeFailure = $_
    if ($kubeReady) {
        try {
            Write-Host '=== BOUNDED KUBERNETES FAILURE DIAGNOSTICS (NO SECRETS) ===' -ForegroundColor Yellow
            Kube 'get' 'pods,services,pvc' '-o' 'wide'
            Kube 'get' 'events' '--sort-by=.lastTimestamp' | Select-Object -Last 60 | ForEach-Object { Write-Host $_ }
            # Bounded logs from this synthetic cluster only; scrub known credentials before printing.
            $failurePods = (Kube-Json 'get' 'pods' '-o' 'json').items
            foreach ($pod in $failurePods) {
                foreach ($c in @($pod.status.containerStatuses)) {
                    Write-Host "Pod=$($pod.metadata.name) Container=$($c.name) Ready=$($c.ready) Restarts=$($c.restartCount) Waiting=$($c.state.waiting.reason) LastExit=$($c.lastState.terminated.exitCode) LastReason=$($c.lastState.terminated.reason)"
                    if ($c.state.running -or $c.state.terminated -or $c.lastState.terminated) {
                        $logArgs = @('logs',$pod.metadata.name,'-c',$c.name,'--tail=120','--timestamps')
                        if ($c.restartCount -gt 0 -and $c.lastState.terminated) { $logArgs += '--previous' }
                        $raw = @(& $kubectlExe @kubeBase @logArgs 2>&1) -join "`n"
                        if ($kubeValues) {
                            foreach ($key in @('DB_PASS','JWT_SECRET','PETROSBANK_INTERNAL_SECRET','REDIS_PASSWORD')) {
                                if ($kubeValues[$key]) { $raw = $raw.Replace([string]$kubeValues[$key],'[REDACTED]') }
                            }
                        }
                        foreach ($secret in @($grafanaPassword,$grafanaBasic,$kPassword)) { if ($secret) { $raw = $raw.Replace([string]$secret,'[REDACTED]') } }
                        $raw = [regex]::Replace($raw,'\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b','[REDACTED JWT]')
                        $raw = [regex]::Replace($raw,'(?im)(Using generated security password:\s*)[^\r\n]+','$1[REDACTED]')
                        Write-Host $raw
                    }
                }
            }
        } catch { Write-Warning 'Kubernetes diagnostic collection was incomplete' }
    }
    throw $kubeFailure
} finally {
    try {
        RStopTraceForward
        if ($clusterOwned) {
            & $kindExe delete cluster --name $cluster
            if ($LASTEXITCODE -ne 0) { throw "Disposable cluster cleanup failed; manually delete only $cluster" }
            $remainingClusters = @(& $kindExe get clusters)
            if ($LASTEXITCODE -ne 0 -or $remainingClusters -contains $cluster) { throw "Disposable cluster cleanup could not be verified: $cluster" }
            Write-Host "Disposable kind cluster deleted: $cluster" -ForegroundColor Green
        }
    } finally {
        [Environment]::SetEnvironmentVariable('KUBECONFIG',$oldKubeconfig,'Process')
        [Environment]::SetEnvironmentVariable('KIND_EXPERIMENTAL_PROVIDER',$oldProvider,'Process')
        [Environment]::SetEnvironmentVariable('HELM_DRIVER',$oldHelmDriver,'Process')
        $kHeaders = $null
        $kubeValues = $null
        $grafanaPassword = $null
        $grafanaBasic = $null
        $secretJson = $null
        if ($kubeTempOwned -and (Test-Path -LiteralPath $kubeTemp)) { Remove-Item -LiteralPath $kubeTemp -Recurse -Force }
        if ($kubeTranscript) { Stop-Transcript | Out-Null }
        Write-Host "Kubernetes log: $kubeLog"
    }
}

Write-Host '=== FINAL SOURCE AND RUNTIME INVENTORY VERIFICATION ===' -ForegroundColor Cyan
Assert-SourceUnchanged
& python -B scripts/check_runtime_results.py --compose $runtimeLog --kubernetes $kubeLog
if ($LASTEXITCODE -ne 0) { throw 'Full runtime assertion inventory verification failed' }
Write-Host 'ALL PETROSBANK FULL REGRESSION CHECKS PASSED' -ForegroundColor Green
