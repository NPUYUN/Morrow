$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$scripts = @(
    'infra/local/scripts/prepare.ps1',
    'infra/local/scripts/apply-migrations.ps1',
    'infra/local/scripts/start-backend.ps1'
)
$count = 0
foreach ($relative in $scripts) {
    $path = Join-Path $repoRoot $relative
    $tokens = $null
    $errors = $null
    [System.Management.Automation.Language.Parser]::ParseFile($path, [ref]$tokens, [ref]$errors) | Out-Null
    if ($errors.Count -gt 0) {
        $messages = @($errors | ForEach-Object { "{0}: {1}" -f $_.Extent.StartLineNumber, $_.Message })
        throw "PowerShell parse failed for $relative`n$($messages -join "`n")"
    }
    $count++
}
Write-Output "$count local startup/migration PowerShell scripts parse cleanly. No services were started."
