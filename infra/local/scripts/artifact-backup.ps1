function Get-MorrowArtifactBackupRoot {
    $repoRoot = [System.IO.Path]::GetFullPath($script:MorrowRepoRoot)
    $expectedRuntime = [System.IO.Path]::GetFullPath((Join-Path $repoRoot 'infra/local/.runtime'))
    $actualRuntime = [System.IO.Path]::GetFullPath($script:MorrowRuntimeRoot).TrimEnd('\', '/')
    if (-not $actualRuntime.Equals($expectedRuntime, [StringComparison]::OrdinalIgnoreCase) -and
        -not $actualRuntime.StartsWith($expectedRuntime + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Artifact backups must stay inside this repository infra/local/.runtime directory.'
    }
    $backupRoot = Join-Path $actualRuntime 'artifact-backup'
    $parents = @(); $cursor = $actualRuntime
    while (-not $cursor.Equals($expectedRuntime, [StringComparison]::OrdinalIgnoreCase)) { $parents += $cursor; $cursor = [IO.Path]::GetDirectoryName($cursor) }
    foreach ($path in (@($repoRoot, (Join-Path $repoRoot 'infra'), (Join-Path $repoRoot 'infra/local'), $expectedRuntime, $backupRoot) + $parents)) {
        if (Test-Path -LiteralPath $path) {
            $item = Get-Item -LiteralPath $path -Force
            if (-not $item.PSIsContainer -or ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
                throw "Artifact backup directory is not an ordinary repository directory: $path"
            }
        }
    }
    return $backupRoot
}

function Clear-MorrowVerifiedArtifactBackups {
    param([switch] $VersionVerified)
    if (-not $VersionVerified) { throw 'Artifact backups must be retained until the new version has passed startup verification.' }
    $backupRoot = Get-MorrowArtifactBackupRoot
    if (-not (Test-Path -LiteralPath $backupRoot)) { return }
    $links = @(Get-ChildItem -LiteralPath $backupRoot -Recurse -Force -ErrorAction Stop | Where-Object {
        $_.Attributes -band [System.IO.FileAttributes]::ReparsePoint
    })
    if ($links.Count -gt 0) { throw 'Artifact backup cleanup refused a linked entry; backups were retained.' }
    Remove-Item -LiteralPath $backupRoot -Recurse -Force -ErrorAction Stop
    Write-Output 'Removed historical artifact backups after successful backend startup verification.'
}
