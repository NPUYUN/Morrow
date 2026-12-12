$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../scripts/artifact-backup.ps1')
$repository = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$runtime = [System.IO.Path]::GetFullPath((Join-Path $repository 'infra/local/.runtime'))
$fixtureRoot = Join-Path $runtime ("artifact-policy-test-" + [Guid]::NewGuid().ToString('N'))
$script:MorrowRepoRoot = Join-Path $fixtureRoot 'repo'
$script:MorrowRuntimeRoot = Join-Path $script:MorrowRepoRoot 'infra/local/.runtime'
$backupRoot = Join-Path $script:MorrowRuntimeRoot 'artifact-backup'
$checks = 0
function Assert-BackupRejected([scriptblock] $Action) {
    $rejected = $false
    try { & $Action | Out-Null } catch { $rejected = $true }
    if (-not $rejected) { throw 'Unsafe/unverified backup cleanup was accepted.' }
    $script:checks++
}
try {
    New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
    $latestJar = Join-Path $script:MorrowRepoRoot 'latest.jar'
    $buildRecord = Join-Path $script:MorrowRuntimeRoot 'backend-build.json'
    Set-Content -LiteralPath $latestJar -Value 'current verified artifact'
    Set-Content -LiteralPath $buildRecord -Value '{"version":"latest"}'
    Set-Content -LiteralPath (Join-Path $backupRoot 'older.jar') -Value 'rollback candidate'

    Assert-BackupRejected { Clear-MorrowVerifiedArtifactBackups }
    if (-not (Test-Path -LiteralPath (Join-Path $backupRoot 'older.jar'))) { throw 'Unverified backup was lost.' }
    $checks++
    Clear-MorrowVerifiedArtifactBackups -VersionVerified
    if ((Test-Path -LiteralPath $backupRoot) -or -not (Test-Path -LiteralPath $latestJar) -or -not (Test-Path -LiteralPath $buildRecord)) {
        throw 'Verified cleanup did not preserve the current artifact/build record.'
    }
    $checks++
    Clear-MorrowVerifiedArtifactBackups -VersionVerified
    $checks++

    $script:MorrowRuntimeRoot = $fixtureRoot
    Assert-BackupRejected { Clear-MorrowVerifiedArtifactBackups -VersionVerified }
    $script:MorrowRuntimeRoot = Join-Path $script:MorrowRepoRoot 'infra/local/.runtime'
    New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
    $linkedTarget = Join-Path $fixtureRoot 'unrelated'
    New-Item -ItemType Directory -Path $linkedTarget | Out-Null
    $sentinel = Join-Path $linkedTarget 'keep.txt'
    Set-Content -LiteralPath $sentinel -Value 'must remain'
    $linkedEntry = Join-Path $backupRoot 'linked'
    New-Item -ItemType Junction -Path $linkedEntry -Target $linkedTarget | Out-Null
    Assert-BackupRejected { Clear-MorrowVerifiedArtifactBackups -VersionVerified }
    if (-not (Test-Path -LiteralPath $sentinel)) { throw 'Cleanup traversed a linked directory.' }
    $checks++
    Remove-Item -LiteralPath $linkedEntry -Force
    Clear-MorrowVerifiedArtifactBackups -VersionVerified
    Write-Output "$checks artifact backup lifecycle/path checks passed. Only temporary fixtures were used."
} finally {
    $fixtureAbsolute = [System.IO.Path]::GetFullPath($fixtureRoot)
    if (-not $fixtureAbsolute.StartsWith($runtime + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Refusing cleanup outside the temporary test runtime directory.'
    }
    if (Test-Path -LiteralPath $fixtureAbsolute) { Remove-Item -LiteralPath $fixtureAbsolute -Recurse -Force }
}
