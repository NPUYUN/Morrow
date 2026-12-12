. (Join-Path $PSScriptRoot 'common.ps1')

$pidPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
if (Test-Path -LiteralPath $pidPath) {
    $pids = Get-Content -LiteralPath $pidPath -Raw | ConvertFrom-Json
    foreach ($entry in $pids.PSObject.Properties) {
        if ($entry.Name -notin @('mall4cloud-leaf', 'mall4cloud-rbac', 'mall4cloud-user', 'mall4cloud-multishop', 'mall4cloud-platform', 'mall4cloud-biz', 'mall4cloud-product', 'mall4cloud-search', 'mall4cloud-auth', 'mall4cloud-order', 'mall4cloud-payment', 'mall4cloud-gateway')) { continue }
        $processId = Get-MorrowRecordedPid $entry.Value
        if ($processId -le 0) { continue }
        $processInfo = Get-CimInstance Win32_Process -Filter "ProcessId = $processId" -ErrorAction SilentlyContinue
        $expectedJar = (Join-Path $script:MorrowRepoRoot "backend\$($entry.Name)\target\$($entry.Name).jar").Replace('/', '\')
        if ($processInfo -and $processInfo.Name -match '^java(w)?\.exe$' -and
            $processInfo.CommandLine.IndexOf($expectedJar, [StringComparison]::OrdinalIgnoreCase) -ge 0) {
            Stop-Process -Id $processId -Force
        }
    }
    Remove-Item -LiteralPath $pidPath -Force
}
if (Test-Path -LiteralPath $script:MorrowEnvFile) {
    Import-MorrowEnv
    Invoke-MorrowCompose -ComposeArgs @('stop')
}
Write-Output 'Stopped managed local Java services and project containers. Named volumes were retained.'
