# Windows entry for the isolated complete-local candidate. Existing .env/volumes are retained.
param(
    [ValidateSet('start','stop','status','logs')][string] $Action = 'status',
    [switch] $SkipBuild,
    [string] $Service = 'mall4cloud-order'
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
if (-not $env:MORROW_RUNTIME_ROOT) { $env:MORROW_RUNTIME_ROOT = Join-Path $PSScriptRoot '.runtime/complete-local' }
if (-not $env:MORROW_ENV_FILE) { $env:MORROW_ENV_FILE = Join-Path $env:MORROW_RUNTIME_ROOT 'local.env' }
if (-not $env:MORROW_COMPOSE_PROJECT) { $env:MORROW_COMPOSE_PROJECT = 'morrow-complete' }
. (Join-Path $PSScriptRoot 'scripts/common.ps1')
if (-not (Test-Path -LiteralPath $script:MorrowEnvFile)) { throw 'Create the dedicated ignored local.env using scripts/new-env.ps1 before starting.' }
Import-MorrowEnv
$ports = [ordered]@{'mall4cloud-leaf'=9100;'mall4cloud-rbac'=9102;'mall4cloud-user'=9105;'mall4cloud-multishop'=9103;'mall4cloud-platform'=9112;'mall4cloud-biz'=9114;'mall4cloud-product'=9104;'mall4cloud-search'=9108;'mall4cloud-auth'=9101;'mall4cloud-payment'=9113;'mall4cloud-order'=9106;'mall4cloud-gateway'=8000}
if ($Action -eq 'logs') {
    if ($Service -notin @($ports.Keys) + @('site-consumer','site-merchant','site-platform')) { throw 'Choose a managed backend or site service.' }
    Get-Content -LiteralPath (Join-Path $script:MorrowRuntimeRoot "$Service.out.log") -Tail 80
    return
}
if ($Action -eq 'stop') {
    & (Join-Path $PSScriptRoot 'scripts/sites.ps1') -Action stop
    & (Join-Path $PSScriptRoot 'scripts/stop-backend.ps1')
    return
}
if ($Action -eq 'start') {
    $configuredJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    $javaVersion = if (Get-Command $configuredJava -ErrorAction SilentlyContinue) { (& $configuredJava -version 2>&1 | Out-String) } else { '' }
    if ($javaVersion -notmatch 'version\s+"17\.' -and (Test-Path -LiteralPath 'D:/JAVA/JDK17/bin/java.exe')) { $env:JAVA_HOME='D:/JAVA/JDK17' }
    if ($env:JAVA_HOME) { $env:PATH = (Join-Path $env:JAVA_HOME 'bin') + [IO.Path]::PathSeparator + $env:PATH }
    & (Join-Path $PSScriptRoot 'scripts/start-backend.ps1') -StartupConcurrency 2 -SkipBuild:$SkipBuild
    if ($LASTEXITCODE -ne 0) { throw 'Backend candidate did not start.' }
    & python (Join-Path $PSScriptRoot 'scripts/seed-complete-access.py') --env-file $script:MorrowEnvFile --project $env:MORROW_COMPOSE_PROJECT
    if ($LASTEXITCODE -ne 0) { throw 'Dedicated manager fixture preparation failed.' }
    & python (Join-Path $PSScriptRoot 'scripts/seed-complete-site.py') --env-file $script:MorrowEnvFile --project $env:MORROW_COMPOSE_PROJECT
    if ($LASTEXITCODE -ne 0) { throw 'Dedicated public/legal configuration preparation failed.' }
    & python (Join-Path $PSScriptRoot 'scripts/write-local-access.py') --env-file $script:MorrowEnvFile
    if ($LASTEXITCODE -ne 0) { throw 'Private access file could not be written.' }
    & (Join-Path $PSScriptRoot 'scripts/sites.ps1') -Action start -SkipBuild:$SkipBuild
    return
}
$records = @{}
$pidPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
if (Test-Path -LiteralPath $pidPath) { $records = Get-Content -LiteralPath $pidPath -Raw | ConvertFrom-Json -AsHashtable }
foreach ($name in $ports.Keys) {
    $record = $records[$name]
    $owned = $false
    if ($record -and $record.pid -and $record.jarPath) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId = $([int]$record.pid)" -ErrorAction SilentlyContinue
        $owned = [bool]($process -and $process.Name -match '^java(w)?\.exe$' -and $process.CommandLine.Contains([string]$record.jarPath))
    }
    $health = 'STOPPED'
    if ($owned) {
        try {
            if ($name -eq 'mall4cloud-gateway') { $value=Invoke-RestMethod -Uri "http://127.0.0.1:$($ports[$name])/actuator/health" -TimeoutSec 3; $health=$value.status }
            else {
                $value=Invoke-RestMethod -Uri "http://127.0.0.1:$($ports[$name])/feign/insider/health" -Headers @{$env:MORROW_FEIGN_KEY=$env:MORROW_FEIGN_SECRET} -TimeoutSec 3
                $health=if($value.code -eq '00000' -and $value.data.service -eq $name){$value.data.status}else{'UNKNOWN'}
            }
        } catch { $health='UNREACHABLE' }
    }
    [pscustomobject]@{service=$name;port=$ports[$name];owned=$owned;health=$health;source=if($record){$record.sourceFingerprint}else{$null}}
}
& (Join-Path $PSScriptRoot 'scripts/sites.ps1') -Action status
