Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$script:MorrowRepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$script:MorrowComposeFile = Join-Path $script:MorrowRepoRoot 'infra\local\docker-compose.yml'
$script:MorrowEnvFile = Join-Path $script:MorrowRepoRoot '.env'
$script:MorrowRuntimeRoot = Join-Path $script:MorrowRepoRoot 'infra\local\.runtime'

function Import-MorrowEnv {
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
    if ([string]::IsNullOrWhiteSpace($env:MORROW_MYSQL_PORT)) { $env:MORROW_MYSQL_PORT = '13306' }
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
    & docker compose --env-file $script:MorrowEnvFile -f $script:MorrowComposeFile @ComposeArgs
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
