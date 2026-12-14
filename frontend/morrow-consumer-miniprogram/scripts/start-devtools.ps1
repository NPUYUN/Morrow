param(
    [ValidateRange(1024, 65535)][int] $Port = 19420,
    [string] $CliPath = $env:WECHAT_DEVTOOLS_CLI
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if (-not (Test-Path -LiteralPath (Join-Path $projectRoot 'project.config.json'))) {
    throw 'Open this project with its local project.config.json first; see README.md.'
}
if (-not $CliPath) {
    $candidates = @('D:/微信web开发者工具/cli.bat', 'C:/Program Files (x86)/Tencent/微信web开发者工具/cli.bat')
    $CliPath = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
}
if (-not $CliPath -or -not (Test-Path -LiteralPath $CliPath)) {
    throw 'Set WECHAT_DEVTOOLS_CLI to the installed cli.bat path.'
}

$client = [Net.Sockets.TcpClient]::new()
try {
    $pending = $client.ConnectAsync('127.0.0.1', $Port)
    $alreadyListening = $pending.Wait(500) -and $client.Connected
} catch { $alreadyListening = $false } finally { $client.Dispose() }
if ($alreadyListening) {
    Write-Output "Automation endpoint already listening on 127.0.0.1:$Port; checking project identity next."
    exit 0
}

# Use PowerShell's argument passing: Node cannot directly spawn .bat files on all Windows versions.
$output = & $CliPath auto --project $projectRoot --auto-port $Port 2>&1
$exitCode = $LASTEXITCODE
foreach ($line in $output) {
    # The IDE prints the local AppID; it is not part of the shared development log.
    [string]$line -replace 'wx[0-9a-fA-F]{16}', '[local-appid]'
}
if ($exitCode -ne 0) { exit $exitCode }
