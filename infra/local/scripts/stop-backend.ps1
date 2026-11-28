. (Join-Path $PSScriptRoot 'common.ps1')

$pidPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
if (Test-Path -LiteralPath $pidPath) {
    $pids = Get-Content -LiteralPath $pidPath -Raw | ConvertFrom-Json
    foreach ($entry in $pids.PSObject.Properties) {
        $process = Get-Process -Id ([int]$entry.Value) -ErrorAction SilentlyContinue
        if ($process -and $process.ProcessName -eq 'java') { Stop-Process -Id $process.Id -Force }
    }
    Remove-Item -LiteralPath $pidPath -Force
}
if (Test-Path -LiteralPath $script:MorrowEnvFile) {
    Import-MorrowEnv
    Invoke-MorrowCompose -ComposeArgs @('stop')
}
Write-Output 'Stopped local Java services and containers. Named volumes were retained.'
