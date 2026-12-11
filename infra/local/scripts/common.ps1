Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-MorrowRuntimeProfile {
    param($Record)
    if ($Record -is [System.Collections.IDictionary]) {
        if ($Record.Contains('runtimeProfile') -and $Record.runtimeProfile) { return [string]$Record.runtimeProfile }
    } elseif ($Record -and $Record -isnot [ValueType] -and $Record -isnot [string]) {
        $property = $Record.PSObject.Properties['runtimeProfile']
        if ($property -and $property.Value) { return [string]$property.Value }
    }
    return 'local'
}

function Get-MorrowPaymentTestArguments {
    param([Parameter(Mandatory)][string] $RuntimeProfile)
    if ($RuntimeProfile -notmatch '^payment-test-(PENDING|SUCCEEDED|FAILED|UNKNOWN)(?:-refund-(PENDING|SUCCEEDED|FAILED|UNKNOWN))?(?:-retry-(SUCCEEDED|FAILED|UNKNOWN))?$') {
        throw 'Unknown local TEST payment runtime profile.'
    }
    $paymentOutcome = $Matches[1]
    $refundOutcome = if ($Matches.ContainsKey(2) -and $Matches[2]) { $Matches[2] } else { 'UNKNOWN' }
    $retryOutcome = if ($Matches.ContainsKey(3)) { $Matches[3] } else { '' }
    $arguments = @('--morrow.payment.adapter=test', "--morrow.payment.test-outcome=$paymentOutcome", "--morrow.payment.test-refund-outcome=$refundOutcome")
    if ($retryOutcome) { $arguments += "--morrow.payment.test-refund-retry-outcome=$retryOutcome" }
    return $arguments
}

function Get-MorrowRecordedPid {
    param($Record)
    if ($null -eq $Record) { return 0 }
    $value = $Record
    if ($Record -is [System.Collections.IDictionary]) {
        if (-not $Record.Contains('pid')) { return 0 }
        $value = $Record['pid']
    } elseif ($Record -isnot [string] -and $Record -isnot [ValueType]) {
        $property = $Record.PSObject.Properties['pid']
        if (-not $property) { return 0 }
        $value = $property.Value
    }
    $parsed = 0
    if ([int]::TryParse([string]$value, [ref]$parsed) -and $parsed -gt 0) { return $parsed }
    return 0
}

$script:MorrowRepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$script:MorrowComposeFile = Join-Path $script:MorrowRepoRoot 'infra\local\docker-compose.yml'
$script:MorrowEnvFile = Join-Path $script:MorrowRepoRoot '.env'
$script:MorrowRuntimeRoot = Join-Path $script:MorrowRepoRoot 'infra\local\.runtime'
if ($env:MORROW_ENV_FILE) {
    $script:MorrowEnvFile = [IO.Path]::GetFullPath($env:MORROW_ENV_FILE, $script:MorrowRepoRoot)
}
if ($env:MORROW_RUNTIME_ROOT) {
    $runtimeBase = [IO.Path]::GetFullPath((Join-Path $script:MorrowRepoRoot 'infra/local/.runtime'))
    $runtimeCandidate = [IO.Path]::GetFullPath($env:MORROW_RUNTIME_ROOT, $script:MorrowRepoRoot)
    $linuxDeploymentRuntime = $IsLinux -and $env:MORROW_DEPLOYMENT_RUNTIME_ROOT -eq $runtimeCandidate -and
        $runtimeCandidate.StartsWith('/srv/morrow/', [StringComparison]::Ordinal) -and
        -not ([IO.DirectoryInfo]::new($runtimeCandidate)).LinkTarget
    if (-not $linuxDeploymentRuntime -and -not $runtimeCandidate.StartsWith($runtimeBase + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'A dedicated runtime must remain below infra/local/.runtime.'
    }
    $script:MorrowRuntimeRoot = $runtimeCandidate
}

function Import-MorrowEnv {
    $localDefaults = @{
        MORROW_PAYMENT_ADAPTER = 'disabled'
        MORROW_AUTH_SMS_TEST_SINK_ENABLED = 'false'
        MORROW_INSIDE_EVENTS_SECRET = ''
        MORROW_PAYMENT_TEST_OUTCOME = 'PENDING'
        MORROW_TEST_PHONE = '19900000004'
        MORROW_TEST_SHOP_ID = '9910000000008'
        MORROW_TEST_SHOP_USER_ID = '9910000000009'
        MORROW_TEST_SHOP_AUTH_UID = '9910000000010'
        MORROW_DEMO_SHOP_AUTH_UID = '9910000000003'
        MORROW_DEMO_SHOP_USERNAME = 'morrow_demo_shop'
        MORROW_TEST_SHOP_USERNAME = 'morrow_shop2'
        MORROW_PLATFORM_USER_ID = '9910000000013'
        MORROW_PLATFORM_AUTH_UID = '9910000000014'
        MORROW_PLATFORM_USERNAME = 'morrow_platform'
    }
    foreach ($key in $localDefaults.Keys) {
        Set-Item -Path "Env:$key" -Value $localDefaults[$key]
    }
    if (-not (Test-Path -LiteralPath $script:MorrowEnvFile)) {
        throw 'Missing .env. Copy .env.example to .env and set local credentials first.'
    }
    foreach ($line in Get-Content -LiteralPath $script:MorrowEnvFile) {
        if ([string]::IsNullOrWhiteSpace($line) -or $line.TrimStart().StartsWith('#')) { continue }
        $splitAt = $line.IndexOf('=')
        if ($splitAt -lt 1) { continue }
        $key = $line.Substring(0, $splitAt).Trim()
        $value = $line.Substring($splitAt + 1).Trim()
        if ($value -match 'replace-me') { throw "Set $key in .env before starting local services." }
        Set-Item -Path "Env:$key" -Value $value
    }
    if ([string]::IsNullOrWhiteSpace($env:NACOS_HOST)) { $env:NACOS_HOST = '127.0.0.1' }
    if ([string]::IsNullOrWhiteSpace($env:NACOS_PORT)) { $env:NACOS_PORT = '8848' }
    if ([string]::IsNullOrWhiteSpace($env:MORROW_ELASTIC_PORT)) { $env:MORROW_ELASTIC_PORT = '9200' }
    if ($env:MORROW_ELASTIC_PORT -notmatch '^\d+$' -or [int]$env:MORROW_ELASTIC_PORT -lt 1 -or [int]$env:MORROW_ELASTIC_PORT -gt 65535) { throw 'MORROW_ELASTIC_PORT must be a valid TCP port.' }
    if ([string]::IsNullOrWhiteSpace($env:MORROW_MYSQL_PORT)) { $env:MORROW_MYSQL_PORT = '13306' }
    if ([string]::IsNullOrWhiteSpace($env:CLAMAV_HOST)) { $env:CLAMAV_HOST = '127.0.0.1' }
    if ([string]::IsNullOrWhiteSpace($env:CLAMAV_PORT)) { $env:CLAMAV_PORT = '3310' }
    if ($env:MORROW_PAYMENT_ADAPTER -notin @('disabled', 'test')) {
        throw 'MORROW_PAYMENT_ADAPTER must be disabled or test in the local .env.'
    }
    if ($env:MORROW_PAYMENT_TEST_OUTCOME -notin @('PENDING', 'SUCCEEDED', 'FAILED', 'UNKNOWN')) {
        throw 'MORROW_PAYMENT_TEST_OUTCOME must be PENDING, SUCCEEDED, FAILED, or UNKNOWN.'
    }
    if ($env:MORROW_TEST_PHONE -notmatch '^1[3-9]\d{9}$') {
        throw 'MORROW_TEST_PHONE must be a synthetic 11-digit mainland mobile number.'
    }
    if ($env:MORROW_TEST_SHOP_USERNAME -notmatch '^[A-Za-z0-9_]{4,16}$') {
        throw 'MORROW_TEST_SHOP_USERNAME must be 4–16 letters, numbers, or underscores.'
    }
    if ([string]::IsNullOrWhiteSpace($env:MORROW_HOST_IP) -or $env:MORROW_HOST_IP -eq 'auto') {
        $hostIp = [System.Net.Dns]::GetHostAddresses('host.docker.internal') |
            Where-Object { $_.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork } |
            Select-Object -First 1
        if (-not $hostIp) { throw 'Could not resolve host.docker.internal to the local Windows host IPv4 address.' }
        $env:MORROW_HOST_IP = $hostIp.IPAddressToString
    }
}

function Invoke-MorrowCompose {
    param([string[]] $ComposeArgs)
    $unixArgs = @($ComposeArgs | ForEach-Object { $_.Replace("`r`n", "`n") })
    $projectArgs = @()
    if ($env:MORROW_COMPOSE_PROJECT) {
        if ($env:MORROW_COMPOSE_PROJECT -notmatch '^[a-z0-9][a-z0-9_-]+$') { throw 'Invalid dedicated Compose project.' }
        $projectArgs = @('--project-name', $env:MORROW_COMPOSE_PROJECT)
    }
    & docker compose --env-file $script:MorrowEnvFile -f $script:MorrowComposeFile @projectArgs @unixArgs
    if ($LASTEXITCODE -ne 0) { throw "docker compose failed (exit $LASTEXITCODE)." }
}

function Wait-MorrowTcpPort {
    param([string] $Name, [string] $HostName, [int] $Port, [int] $TimeoutSeconds = 180)
    $until = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $until) {
        $client = [System.Net.Sockets.TcpClient]::new()
        try {
            $task = $client.ConnectAsync($HostName, $Port)
            if ($task.Wait(1000) -and $client.Connected) { return }
        } catch { }
        finally { $client.Dispose() }
        Start-Sleep -Seconds 2
    }
    throw "Timed out waiting for $Name at ${HostName}:$Port."
}

function Wait-MorrowHttp {
    param([string] $Name, [string] $Uri, [int] $TimeoutSeconds = 240, [scriptblock] $Accept = { param($response) $true })
    $until = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    $lastError = $null
    while ([DateTime]::UtcNow -lt $until) {
        try {
            $response = Invoke-RestMethod -Uri $Uri -TimeoutSec 5
            if (& $Accept $response) { return $response }
        } catch { $lastError = $_.Exception.Message }
        Start-Sleep -Seconds 3
    }
    throw "Timed out waiting for $Name at $Uri. $lastError"
}

function Get-MorrowMysqlQueryResult {
    param([string] $Sql)
    $output = Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -N -uroot -e "$1"',
        'sh', $Sql
    )
    return ,((@($output) -join "`n").Trim() -split '\s+')
}

function Wait-MorrowComposeHealthy {
    param([string] $ServiceName, [int] $TimeoutSeconds = 1200)
    $containerIds = & docker compose --env-file $script:MorrowEnvFile -f $script:MorrowComposeFile ps -q $ServiceName
    if ($LASTEXITCODE -ne 0) { throw "Could not inspect Compose service $ServiceName." }
    $containerId = [string](@($containerIds | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }) | Select-Object -First 1)
    if ([string]::IsNullOrWhiteSpace($containerId)) { throw "Compose service $ServiceName has no container." }

    $until = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $until) {
        $health = & docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}no-healthcheck{{end}}' $containerId
        if ($LASTEXITCODE -eq 0 -and [string]$health -eq 'healthy') { return }
        $state = & docker inspect --format '{{.State.Status}}' $containerId
        if ($LASTEXITCODE -eq 0 -and [string]$state -in @('exited', 'dead')) {
            throw "Compose service $ServiceName entered state $state before becoming healthy."
        }
        Start-Sleep -Seconds 5
    }
    throw "Timed out waiting for Compose service $ServiceName health check."
}
