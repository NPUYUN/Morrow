param([Parameter(Mandatory)][string] $RepoRoot)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $RepoRoot).Path

# Match Get-MorrowBuildFingerprint in start-backend.ps1.
$backendRoot = Join-Path $root 'backend'
$files = Get-ChildItem -LiteralPath $backendRoot -Recurse -File | Where-Object {
    $_.Name -eq 'pom.xml' -or $_.FullName.Replace('\', '/').Contains('/src/')
} | Sort-Object FullName
$lines = foreach ($file in $files) {
    $relative = [IO.Path]::GetRelativePath($backendRoot, $file.FullName).Replace('\', '/')
    "$relative`0$((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash)"
}
$backend = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes(($lines -join "`n"))))

# Match Get-SiteFingerprint in sites.ps1.
$paths = & git -C $root ls-files --cached --others --exclude-standard frontend
if ($LASTEXITCODE -ne 0) { throw 'Cannot inventory site sources.' }
$facts = foreach ($relative in ($paths | Sort-Object -Unique)) {
    $file = Join-Path $root $relative
    if (Test-Path -LiteralPath $file -PathType Leaf) {
        "$relative`0$((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash)"
    }
}
$site = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes(($facts -join "`n"))))
@{ backend = $backend; site = $site } | ConvertTo-Json -Compress
