# Stop only manifest-owned Java applications; middleware and volumes are retained.
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
$path = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
if (-not (Test-Path -LiteralPath $path)) { throw 'No owned backend manifest to quiesce.' }
$records = Get-Content -LiteralPath $path -Raw | ConvertFrom-Json -AsHashtable
function Stop-OwnedJava([string] $name) {
    if (-not $records.ContainsKey($name)) { return }
    $record = $records[$name]
    $process = Get-CimInstance Win32_Process -Filter "ProcessId = $([int]$record.pid)" -ErrorAction SilentlyContinue
    if (-not $process) { return }
    $jar = [IO.Path]::GetFullPath([string]$record.jarPath).Replace('\','/')
    $command = ([string]$process.CommandLine).Replace('\','/')
    if ($process.Name -notmatch '^java(w)?\.exe$' -or -not $command.Contains($jar)) { throw "PID ownership differs for $name." }
    Stop-Process -Id ([int]$record.pid) -Force
}
Stop-OwnedJava 'mall4cloud-gateway'
$mysql = @(docker ps --filter "label=com.docker.compose.project=$env:MORROW_COMPOSE_PROJECT" --filter 'label=com.docker.compose.service=mysql' --format '{{.ID}}')
if ($mysql.Count -ne 1) { throw 'Expected one project-owned database.' }
for ($attempt=0; $attempt -lt 30; $attempt++) {
    $active = docker exec $mysql[0] sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "SELECT (SELECT COUNT(*) FROM mall4cloud_seata.global_table)+(SELECT COUNT(*) FROM mall4cloud_seata.branch_table)"'
    if ($LASTEXITCODE -ne 0) { throw 'Unable to verify Seata drain.' }
    if ([string]$active -eq '0') { break }
    Start-Sleep -Seconds 1
}
if ([string]$active -ne '0') { throw 'Seata still has active transactions; other applications retained.' }
foreach ($name in $records.Keys) { if ($name -ne 'mall4cloud-gateway') { Stop-OwnedJava $name } }
$active = docker exec $mysql[0] sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "SELECT (SELECT COUNT(*) FROM mall4cloud_seata.global_table)+(SELECT COUNT(*) FROM mall4cloud_seata.branch_table)"'
if ($LASTEXITCODE -ne 0 -or [string]$active -ne '0') { throw 'Post-stop Seata drain not proven; do not snapshot yet.' }
Move-Item -LiteralPath $path -Destination (Join-Path $script:MorrowRuntimeRoot 'quiesced-backend-pids.json') -Force
Write-Output 'Owned gateway/applications stopped with zero Seata sessions; middleware and data retained.'
