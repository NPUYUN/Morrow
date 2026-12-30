param([switch] $SkipLiveSeed)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
& (Join-Path $PSScriptRoot 'prepare.ps1')

# Initialize named volumes before the first non-root RocketMQ process starts.
foreach ($service in @('rocketmq-namesrv', 'rocketmq-broker')) {
    Invoke-MorrowCompose -ComposeArgs @('run', '-T', '--rm', '--no-deps', '--user', '0:0', '--entrypoint', 'sh', $service, '-c', 'chown -R 3000:3000 /home/rocketmq/store')
}
if ($IsLinux) {
    # The Canal image writes replication positions alongside instance.properties.
    # Retain the deployment user's ownership for subsequent prepare runs.
    $prepareCanal = @'
set -eu
dir=/home/admin/canal-server/conf/example
group=$(id -g admin)
chgrp "$group" "$dir" "$dir/instance.properties"
chmod 0770 "$dir"
chmod 0640 "$dir/instance.properties"
'@
    Invoke-MorrowCompose -ComposeArgs @('run', '-T', '--rm', '--no-deps', '--user', '0:0', '--entrypoint', 'sh', 'canal', '-c', $prepareCanal)
}

Invoke-MorrowCompose -ComposeArgs @('up', '-d', '--wait', '--wait-timeout', '300', 'mysql', 'redis', 'elasticsearch', 'minio', 'rocketmq-namesrv')
& (Join-Path $PSScriptRoot 'initialize-minio.ps1')
Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'clamav')
Wait-MorrowComposeHealthy -ServiceName 'clamav' -TimeoutSeconds 1200
Wait-MorrowTcpPort -Name 'MySQL' -HostName 127.0.0.1 -Port ([int]$env:MORROW_MYSQL_PORT) -TimeoutSeconds 300
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', '--user', '0:0', 'mysql', 'sh', '-c', 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot < /morrow-seed/mysql-users.sql')
& (Join-Path $PSScriptRoot 'apply-migrations.ps1')
Wait-MorrowTcpPort -Name 'RocketMQ nameserver' -HostName 127.0.0.1 -Port 9876 -TimeoutSeconds 180
Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'rocketmq-broker')
$brokerHost = if ($env:MORROW_ROCKETMQ_BIND_IP) { $env:MORROW_ROCKETMQ_BIND_IP } else { '127.0.0.1' }
Wait-MorrowTcpPort -Name 'RocketMQ broker' -HostName $brokerHost -Port 10911 -TimeoutSeconds 180

Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'nacos', 'seata', 'canal')
Wait-MorrowTcpPort -Name 'Nacos' -HostName 127.0.0.1 -Port 8848 -TimeoutSeconds 300
Wait-MorrowTcpPort -Name 'Elasticsearch' -HostName 127.0.0.1 -Port ([int]$env:MORROW_ELASTIC_PORT) -TimeoutSeconds 300
Wait-MorrowTcpPort -Name 'Seata' -HostName 127.0.0.1 -Port 8091 -TimeoutSeconds 240

# In RocketMQ mode Canal disables its TCP listener. Verify that its MySQL
# replication account is actually streaming the binlog instead of probing 11111.
$canalUserHex = [Convert]::ToHexString([Text.Encoding]::UTF8.GetBytes($env:CANAL_USER))
$canalUntil = [DateTime]::UtcNow.AddSeconds(240)
do {
    $streams = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM information_schema.processlist WHERE HEX(USER)='$canalUserHex' AND COMMAND IN ('Binlog Dump','Binlog Dump GTID');"
    if ([int]$streams[0] -gt 0) { break }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $canalUntil)
if ([int]$streams[0] -eq 0) { throw 'Canal has no active MySQL binlog stream. Inspect Canal instance logs and replication grants.' }

$nacosHealth = 'http://127.0.0.1:8848/nacos/v1/console/health/liveness'
Wait-MorrowHttp -Name 'Nacos liveness' -Uri $nacosHealth -TimeoutSeconds 120 | Out-Null
$esAuth = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("elastic:$env:ELASTIC_PASSWORD"))
$esHeaders = @{ Authorization = "Basic $esAuth" }
$esUntil = [DateTime]::UtcNow.AddSeconds(180)
$esReady = $false
while (-not $esReady -and [DateTime]::UtcNow -lt $esUntil) {
    try {
        $health = Invoke-RestMethod -Uri "http://127.0.0.1:$($env:MORROW_ELASTIC_PORT)/_cluster/health" -Headers $esHeaders -TimeoutSec 5
        $esReady = $health.status -in @('yellow', 'green')
    } catch { Start-Sleep -Seconds 3 }
}
if (-not $esReady) { throw 'Elasticsearch did not become healthy; inspect docker compose logs elasticsearch.' }

& (Join-Path $PSScriptRoot 'configure-nacos.ps1')
& (Join-Path $PSScriptRoot 'initialize-search.ps1')
$liveSeed = Join-Path $PSScriptRoot 'apply-live-seed.ps1'
if (-not $SkipLiveSeed -and (Test-Path -LiteralPath $liveSeed -PathType Leaf)) {
    & $liveSeed
}
Write-Output "Infrastructure is ready. RocketMQ broker binding: ${brokerHost}:10911."
