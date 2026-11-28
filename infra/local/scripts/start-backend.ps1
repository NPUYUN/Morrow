param([switch] $SkipBuild)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

& (Join-Path $PSScriptRoot 'start-infra.ps1')

if (-not $SkipBuild) {
    Push-Location (Join-Path $script:MorrowRepoRoot 'backend')
    try {
        & mvn -ntp -B -pl mall4cloud-gateway,mall4cloud-auth,mall4cloud-rbac,mall4cloud-leaf,mall4cloud-multishop,mall4cloud-product,mall4cloud-search,mall4cloud-user -am -DskipTests '-Dprofiles.active=local' clean package
        if ($LASTEXITCODE -ne 0) { throw "Maven package failed (exit $LASTEXITCODE)." }
    } finally { Pop-Location }
}

$services = @(
    @{ name = 'mall4cloud-leaf'; port = 9100 },
    @{ name = 'mall4cloud-rbac'; port = 9102 },
    @{ name = 'mall4cloud-user'; port = 9105 },
    @{ name = 'mall4cloud-multishop'; port = 9103 },
    @{ name = 'mall4cloud-product'; port = 9104 },
    @{ name = 'mall4cloud-search'; port = 9108 },
    @{ name = 'mall4cloud-auth'; port = 9101 },
    @{ name = 'mall4cloud-gateway'; port = 8000 }
)
$pids = [ordered]@{}
foreach ($service in $services) {
    $port = [int]$service.port
    $existing = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($existing) { throw "Port $port for $($service.name) is already in use by PID $($existing.OwningProcess). Stop it before starting this local stack." }
    $jar = Join-Path $script:MorrowRepoRoot "backend\$($service.name)\target\$($service.name).jar"
    if (-not (Test-Path -LiteralPath $jar)) { throw "Built jar not found: $jar" }
    $out = Join-Path $script:MorrowRuntimeRoot "$($service.name).out.log"
    $err = Join-Path $script:MorrowRuntimeRoot "$($service.name).err.log"
    $hostsFile = Join-Path $script:MorrowRuntimeRoot 'java.hosts'
    $process = Start-Process -FilePath 'java' -ArgumentList @(
        "-Djdk.net.hosts.file=$hostsFile", '-jar', $jar,
        '--spring.profiles.active=local', '--server.address=127.0.0.1',
        '--spring.cloud.nacos.discovery.ip=127.0.0.1'
    ) -WorkingDirectory $script:MorrowRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
    $pids[$service.name] = $process.Id
    Wait-MorrowTcpPort -Name $service.name -HostName 127.0.0.1 -Port $port -TimeoutSeconds 240
    if ($process.HasExited) {
        $tail = if (Test-Path $err) { (Get-Content $err -Tail 30) -join "`n" } else { '' }
        throw "$($service.name) exited during startup. See $err`n$tail"
    }
    Write-Output "$($service.name) ready on 127.0.0.1:$port (pid $($process.Id))."
}
$pidPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
Set-Content -LiteralPath $pidPath -Value ($pids | ConvertTo-Json -Depth 5) -Encoding utf8
& (Join-Path $PSScriptRoot 'seed-demo.ps1')
Write-Output 'Backend is listening through the local gateway at http://127.0.0.1:8000.'
