param([ValidateSet('start','stop','status')][string] $Action = 'status', [switch] $SkipBuild)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
$manifestPath = Join-Path $script:MorrowRuntimeRoot 'site-pids.json'
$records = @{}
if (Test-Path -LiteralPath $manifestPath) {
    $loaded = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json -AsHashtable
    foreach ($name in @('consumer','merchant','platform')) { if ($loaded.ContainsKey($name)) { $records[$name] = $loaded[$name] } }
}
function Test-SiteOwner($Record) {
    if (-not $Record -or -not $Record.pid -or -not $Record.vitePath) { return $false }
    $process = Get-CimInstance Win32_Process -Filter "ProcessId = $([int]$Record.pid)" -ErrorAction SilentlyContinue
    return $process -and $process.Name -eq 'node.exe' -and $process.CommandLine.Contains([string]$Record.vitePath) -and $process.CommandLine.Contains([string]$Record.dist)
}
if ($Action -eq 'status') {
    foreach ($name in @('consumer','merchant','platform')) {
        $record = $records[$name]
        [pscustomobject]@{ site=$name; running=[bool](Test-SiteOwner $record); url=if($record){$record.url}else{$null}; source=if($record){$record.sourceFingerprint}else{$null} }
    }
    return
}
foreach ($record in @($records.Values)) { if (Test-SiteOwner $record) { Stop-Process -Id ([int]$record.pid) -Force } }
if (Test-Path -LiteralPath $manifestPath) { Remove-Item -LiteralPath $manifestPath }
if ($Action -eq 'stop') { Write-Output 'Stopped only recorded Morrow site processes.'; return }
$ports = @(5180,5181,5182)
foreach ($port in $ports) { if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) { throw "Port $port is occupied by an unowned process. No process was stopped." } }
function Get-SiteFingerprint {
    $paths = & git -C $script:MorrowRepoRoot ls-files --cached --others --exclude-standard frontend
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inventory site sources.' }
    $facts = foreach ($relative in ($paths | Sort-Object -Unique)) {
        $file = Join-Path $script:MorrowRepoRoot $relative
        if (Test-Path -LiteralPath $file -PathType Leaf) { "$relative`0$((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash)" }
    }
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes(($facts -join "`n"))))
}
function Get-SiteArtifactFacts {
    $facts = @{}
    foreach ($name in @('consumer','merchant','platform')) {
        $dist = Join-Path $script:MorrowRepoRoot "frontend/morrow-$name/dist"
        foreach ($file in (Get-ChildItem -LiteralPath $dist -File -Recurse | Sort-Object FullName)) {
            $facts["$name/$([IO.Path]::GetRelativePath($dist,$file.FullName))"] = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
        }
    }
    return $facts
}
$fingerprint = Get-SiteFingerprint
$buildPath = Join-Path $script:MorrowRuntimeRoot 'site-build.json'
if (-not $SkipBuild) {
    Push-Location $script:MorrowRepoRoot
    try { & pnpm build:sites; if ($LASTEXITCODE -ne 0) { throw 'Production site build failed.' } }
    finally { Pop-Location }
    if ((Get-SiteFingerprint) -ne $fingerprint) { throw 'Site sources changed during build; rebuild the candidate.' }
    [IO.File]::WriteAllText($buildPath,(@{sourceFingerprint=$fingerprint;artifacts=(Get-SiteArtifactFacts)} | ConvertTo-Json -Depth 5),[Text.UTF8Encoding]::new($false))
} else {
    if (-not (Test-Path -LiteralPath $buildPath)) { throw 'SkipBuild requires a recorded site build.' }
    $build = Get-Content -LiteralPath $buildPath -Raw | ConvertFrom-Json -AsHashtable
    if ($build.sourceFingerprint -ne $fingerprint) { throw 'Site sources differ from the recorded build; rebuild.' }
    $artifacts = Get-SiteArtifactFacts
    if ($artifacts.Count -ne $build.artifacts.Count) { throw 'Site artifacts differ from the recorded build.' }
    foreach ($key in $artifacts.Keys) { if ($artifacts[$key] -ne $build.artifacts[$key]) { throw 'Site artifacts differ from the recorded build.' } }
}
$records = @{}
try {
    $index = 0
    foreach ($name in @('consumer','merchant','platform')) {
        $siteRoot = Join-Path $script:MorrowRepoRoot "frontend/morrow-$name"
        $dist = Join-Path $script:MorrowRuntimeRoot "sites/$fingerprint/$name"
        $built = Join-Path $siteRoot 'dist'
        $siteManifest = Get-Content -LiteralPath (Join-Path $built 'site-manifest.json') -Raw | ConvertFrom-Json
        if ($siteManifest.prototype -ne $false -or $siteManifest.site -ne $name -or $siteManifest.mode -ne 'production') { throw "Refusing nonproduction site artifact: $name" }
        New-Item -ItemType Directory -Path $dist -Force | Out-Null
        Copy-Item -Path (Join-Path $built '*') -Destination $dist -Recurse -Force
        $vite = (Resolve-Path -LiteralPath (Join-Path $siteRoot 'node_modules/vite/bin/vite.js')).Path
        $node = (Get-Command node -ErrorAction Stop).Source
        $port = $ports[$index++]
        $process = Start-Process -FilePath $node -ArgumentList @("`"$vite`"",'preview','--host','127.0.0.1','--port',"$port",'--strictPort','--outDir',"`"$dist`"") -WorkingDirectory $siteRoot -WindowStyle Hidden -RedirectStandardOutput (Join-Path $script:MorrowRuntimeRoot "site-$name.out.log") -RedirectStandardError (Join-Path $script:MorrowRuntimeRoot "site-$name.err.log") -PassThru
        $records[$name] = @{pid=$process.Id;vitePath=$vite;dist=$dist;url="http://127.0.0.1:$port";sourceFingerprint=$fingerprint;mode='production'}
        [IO.File]::WriteAllText($manifestPath,($records | ConvertTo-Json -Depth 5),[Text.UTF8Encoding]::new($false))
    }
    foreach ($name in @('consumer','merchant','platform')) {
        $record = $records[$name]
        $ready = $false
        for ($i=0; $i -lt 30; $i++) {
            try {
                $response = Invoke-RestMethod -Uri ($record.url + '/site-manifest.json') -TimeoutSec 2
                if ($response.site -eq $name -and $response.prototype -eq $false) { $ready=$true;break }
            } catch { Start-Sleep -Milliseconds 500 }
        }
        if (-not $ready) { throw "$name did not become ready. See site logs in the dedicated runtime." }
        Write-Output "$name ready: $($record.url) ($fingerprint)"
    }
} catch {
    foreach ($record in @($records.Values)) { if (Test-SiteOwner $record) { Stop-Process -Id ([int]$record.pid) -Force } }
    if (Test-Path -LiteralPath $manifestPath) { Remove-Item -LiteralPath $manifestPath }
    throw
}
