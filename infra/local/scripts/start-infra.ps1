param([switch] $SkipLiveSeed)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
& (Join-Path $PSScriptRoot 'prepare.ps1')

Invoke-MorrowCompose -ComposeArgs @('up', '-d', '--wait', '--wait-timeout', '300', 'mysql', 'redis', 'elasticsearch', 'minio', 'rocketmq-namesrv')
& (Join-Path $PSScriptRoot 'initialize-minio.ps1')
Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'clamav')
Wait-MorrowComposeHealthy -ServiceName 'clamav' -TimeoutSeconds 1200
Wait-MorrowTcpPort -Name 'MySQL' -HostName 127.0.0.1 -Port ([int]$env:MORROW_MYSQL_PORT) -TimeoutSeconds 300
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'mysql', 'sh', '-c', 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < /morrow-seed/mysql-users.sql')
& (Join-Path $PSScriptRoot 'apply-migrations.ps1')
Invoke-MorrowCompose -ComposeArgs @('run', '--rm', '--no-deps', '--user', '0:0', '--entrypoint', 'sh', 'rocketmq-namesrv', '-c', 'chown -R 3000:3000 /home/rocketmq/store')
Invoke-MorrowCompose -ComposeArgs @('run', '--rm', '--no-deps', '--user', '0:0', '--entrypoint', 'sh', 'rocketmq-broker', '-c', 'chown -R 3000:3000 /home/rocketmq/store')
Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'rocketmq-broker')

Invoke-MorrowCompose -ComposeArgs @('up', '-d', 'nacos', 'seata', 'canal')
Wait-MorrowTcpPort -Name 'Nacos' -HostName 127.0.0.1 -Port 8848 -TimeoutSeconds 300
Wait-MorrowTcpPort -Name 'Elasticsearch' -HostName 127.0.0.1 -Port ([int]$env:MORROW_ELASTIC_PORT) -TimeoutSeconds 300
Wait-MorrowTcpPort -Name 'RocketMQ nameserver' -HostName 127.0.0.1 -Port 9876 -TimeoutSeconds 180
Wait-MorrowTcpPort -Name 'RocketMQ broker' -HostName 127.0.0.1 -Port 10911 -TimeoutSeconds 180
Wait-MorrowTcpPort -Name 'Canal' -HostName 127.0.0.1 -Port 11111 -TimeoutSeconds 240
Wait-MorrowTcpPort -Name 'Seata' -HostName 127.0.0.1 -Port 8091 -TimeoutSeconds 240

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
Write-Output 'Local infrastructure is ready. All host ports are loopback-only.'
