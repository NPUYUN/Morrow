param(
    [switch] $SkipBuild,
    [switch] $ResetDemoInventory,
    [switch] $Restart,
    [ValidateRange(1, 3)][int] $StartupConcurrency = 1,
    [ValidateRange(128, 2048)][int] $JavaMaxHeapMb = 256,
    [ValidateRange(1, 64)][int] $JavaActiveProcessorCount = 2,
    [ValidateSet('PENDING', 'SUCCEEDED', 'FAILED', 'UNKNOWN')][string] $PaymentTestOutcome,
    [ValidateSet('PENDING', 'SUCCEEDED', 'FAILED', 'UNKNOWN')][string] $PaymentTestRefundOutcome = 'UNKNOWN',
    [ValidateSet('SUCCEEDED', 'FAILED', 'UNKNOWN')][string] $PaymentTestRefundRetryOutcome,
    [switch] $AuthTestSink
)

. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'artifact-backup.ps1')
if ($SkipBuild) {
    Write-Warning 'SkipBuild skips Maven only; infrastructure initialization, database migrations, Nacos/search setup, and demo seeding still run. This is not a read-only command.'
}
Import-MorrowEnv
if (($PSBoundParameters.ContainsKey('PaymentTestRefundOutcome') -or $PSBoundParameters.ContainsKey('PaymentTestRefundRetryOutcome')) -and -not $PaymentTestOutcome) {
    throw 'PaymentTestRefundOutcome requires an explicit PaymentTestOutcome; the normal baseline remains disabled.'
}
$javaCommand = Get-Command java -ErrorAction Stop
$script:MorrowJavaExecutable = $javaCommand.Source
$javaVersionLine = [string](& $script:MorrowJavaExecutable -version 2>&1 | Select-Object -First 1)
if ($javaVersionLine -notmatch 'version\s+"(17(?:\.[0-9]+){1,2}[^\"]*)"') {
    throw "JDK 17 is required for local backend startup; detected $javaVersionLine. Set JAVA_HOME and PATH to JDK 17."
}
$script:MorrowJavaVersion = $Matches[1]
$javaMemoryOptions = @('-Xms32m', "-Xmx${JavaMaxHeapMb}m", '-XX:ReservedCodeCacheSize=64m', "-XX:ActiveProcessorCount=$JavaActiveProcessorCount")
$mavenVersionOutput = @(& mvn -version 2>&1)
if ($LASTEXITCODE -ne 0 -or (@($mavenVersionOutput) -join "`n") -notmatch '(?m)^Java version:\s+17(?:\.|\s)') {
    throw 'Maven must run on JDK 17. Set JAVA_HOME and PATH to JDK 17 before starting the backend.'
}
New-Item -ItemType Directory -Force -Path $script:MorrowRuntimeRoot | Out-Null

$lockPath = Join-Path $script:MorrowRuntimeRoot 'backend-start.lock'
try {
    $startupLock = [System.IO.File]::Open($lockPath, [System.IO.FileMode]::OpenOrCreate,
        [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
} catch {
    throw 'Another local backend startup is already running; wait for it to finish before retrying.'
}

$pidPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
$pids = [ordered]@{}
$startedThisRun = [ordered]@{}
$stoppedBeforeBuild = [ordered]@{}

function Save-MorrowBackendPids {
    $json = $pids | ConvertTo-Json -Depth 5
    $temporary = "$pidPath.tmp"
    [System.IO.File]::WriteAllText($temporary, $json, [System.Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath $temporary -Destination $pidPath -Force
}

function Get-MorrowBuildFingerprint {
    $backendRoot = Join-Path $script:MorrowRepoRoot 'backend'
    $files = Get-ChildItem -LiteralPath $backendRoot -Recurse -File | Where-Object {
        $_.Name -eq 'pom.xml' -or $_.FullName.Replace('\', '/').Contains('/src/')
    } | Sort-Object FullName
    $lines = foreach ($file in $files) {
        $relative = [System.IO.Path]::GetRelativePath($backendRoot, $file.FullName).Replace('\', '/')
        $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
        "$relative`0$hash"
    }
    $input = [System.Text.Encoding]::UTF8.GetBytes(($lines -join "`n"))
    return [Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData($input))
}

function Get-MorrowJarHash {
    param([string] $Name)
    $jarPath = Join-Path $script:MorrowRepoRoot "backend\$Name\target\$Name.jar"
    if (-not (Test-Path -LiteralPath $jarPath)) { return $null }
    return (Get-FileHash -LiteralPath $jarPath -Algorithm SHA256).Hash
}

function Test-MorrowServiceProcess {
    param([string] $Name, [int] $ProcessId)
    $processInfo = Get-CimInstance Win32_Process -Filter "ProcessId = $ProcessId" -ErrorAction SilentlyContinue
    if (-not $processInfo -or $processInfo.Name -notmatch '^java(w)?\.exe$') { return $false }
    $expectedJar = (Join-Path $script:MorrowRepoRoot "backend\$Name\target\$Name.jar").Replace('/', '\')
    return $processInfo.CommandLine.IndexOf($expectedJar, [StringComparison]::OrdinalIgnoreCase) -ge 0
}

function Get-MorrowPortListener {
    param([int] $Port)
    return Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
}

function Remove-MorrowManagedPid {
    param([string] $Name, [int] $ProcessId)
    $recordedPid = if ($pids.Contains($Name) -and $pids[$Name] -is [System.Collections.IDictionary]) { [int]$pids[$Name].pid } elseif ($pids.Contains($Name)) { [int]$pids[$Name] } else { 0 }
    if ($recordedPid -eq $ProcessId) {
        $pids.Remove($Name)
        Save-MorrowBackendPids
    }
}

if (Test-Path -LiteralPath $pidPath) {
    $oldManifest = Get-Content -LiteralPath $pidPath -Raw | ConvertFrom-Json
    foreach ($entry in $oldManifest.PSObject.Properties) {
        if ($entry.Value -is [System.Management.Automation.PSCustomObject] -and $entry.Value.pid) {
            $pids[$entry.Name] = [ordered]@{ pid = [int]$entry.Value.pid; jarSha256 = [string]$entry.Value.jarSha256; jarPath = [string]$entry.Value.jarPath; sourceFingerprint = [string]$entry.Value.sourceFingerprint; javaExecutable = [string]$entry.Value.javaExecutable; javaVersion = [string]$entry.Value.javaVersion; runtimeProfile = (Get-MorrowRuntimeProfile $entry.Value) }
            if ($entry.Value.PSObject.Properties['javaMaxHeapMb']) {
                $pids[$entry.Name]['javaMaxHeapMb'] = [int]$entry.Value.javaMaxHeapMb
            }
        } elseif ([string]$entry.Value -match '^\d+$') { $pids[$entry.Name] = [int]$entry.Value }
    }
}

$services = @(
    @{ name = 'mall4cloud-leaf'; port = 9100 },
    @{ name = 'mall4cloud-rbac'; port = 9102 },
    @{ name = 'mall4cloud-user'; port = 9105 },
    @{ name = 'mall4cloud-multishop'; port = 9103 },
    @{ name = 'mall4cloud-platform'; port = 9112 },
    @{ name = 'mall4cloud-biz'; port = 9114 },
    @{ name = 'mall4cloud-product'; port = 9104 },
    @{ name = 'mall4cloud-search'; port = 9108 },
    @{ name = 'mall4cloud-auth'; port = 9101 },
    @{ name = 'mall4cloud-payment'; port = 9113 },
    @{ name = 'mall4cloud-order'; port = 9106 },
    @{ name = 'mall4cloud-gateway'; port = 8000 }
)

$pendingStarts = [System.Collections.Generic.List[object]]::new()
function Wait-MorrowStartedServices {
    foreach ($item in $pendingStarts) {
        $name = $item.name; $port = $item.port; $child = $item.process
        $listener = $null
        while ([DateTime]::UtcNow -lt $item.deadline) {
            if ($child.HasExited) { throw "$name exited during startup. Inspect its local error log." }
            $listener = Get-MorrowPortListener $port
            if ($listener) { break }
            Start-Sleep -Seconds 2
        }
        if (-not $listener) { throw "Timed out waiting for $name at 127.0.0.1:$port." }
        if ($child.HasExited -or [int]$listener.OwningProcess -ne $child.Id) {
            throw "$name did not own its expected port $port after startup."
        }
        Write-Output "$name ready on 127.0.0.1:$port (pid $($child.Id), jar SHA256 $($item.jarHash))."
    }
    $pendingStarts.Clear()
}

try {
    & (Join-Path $PSScriptRoot 'start-infra.ps1')
    if ($AuthTestSink -and ($env:MORROW_AUTH_SMS_TEST_SINK_ENABLED -ne 'false' -or $env:MORROW_TEST_PHONE -notmatch '^199' -or $env:MORROW_PAYMENT_ADAPTER -ne 'disabled')) {
        throw 'Temporary SMS tests require a disabled baseline sink/payment adapter and synthetic 199 consumer.'
    }
    if ($PaymentTestOutcome) {
        if ($env:MORROW_PAYMENT_ADAPTER -ne 'disabled') { throw 'Temporary payment tests require the saved baseline adapter to be disabled.' }
        $openAttempts = Get-MorrowMysqlQueryResult -Sql "SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt WHERE status IN ('PENDING','PROCESSING','UNKNOWN');"
        if ([int]$openAttempts[0] -ne 0) { throw 'Unresolved payment attempts exist; temporary test outcomes were not enabled.' }
    }
    $buildManifestPath = Join-Path $script:MorrowRuntimeRoot 'backend-build.json'
    $currentFingerprint = Get-MorrowBuildFingerprint
    $previousBuild = if (Test-Path -LiteralPath $buildManifestPath) { Get-Content -LiteralPath $buildManifestPath -Raw | ConvertFrom-Json } else { $null }
    $needsBuild = -not $previousBuild -or $previousBuild.sourceFingerprint -ne $currentFingerprint -or
        [IO.Path]::GetFullPath($previousBuild.javaExecutable) -ne [IO.Path]::GetFullPath($script:MorrowJavaExecutable) -or $previousBuild.javaVersion -ne $script:MorrowJavaVersion
    foreach ($service in $services) {
        $name = [string]$service.name
        $currentJarHash = Get-MorrowJarHash $name
        $previousJarHash = ''
        if ($previousBuild -and $previousBuild.jarSha256) {
            $jarHashProperty = $previousBuild.jarSha256.PSObject.Properties[$name]
            if ($jarHashProperty) { $previousJarHash = [string]$jarHashProperty.Value }
        }
        if (-not $currentJarHash -or -not $previousJarHash -or $currentJarHash -ne $previousJarHash) { $needsBuild = $true }
    }
    if ($SkipBuild -and $needsBuild) {
        throw 'SkipBuild was requested, but source or packaged JAR fingerprints differ from the last verified build. Run without -SkipBuild.'
    }
    if ($needsBuild) {
        $buildInputFingerprint = $currentFingerprint
        $backupRoot = Get-MorrowArtifactBackupRoot
        New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
        foreach ($service in $services) {
            $name = [string]$service.name
            $port = [int]$service.port
            $knownEntry = if ($pids.Contains($name)) { $pids[$name] } else { $null }
            $knownPid = if ($knownEntry -is [System.Collections.IDictionary]) { [int]$knownEntry.pid } elseif ($knownEntry) { [int]$knownEntry } else { 0 }
            $listener = Get-MorrowPortListener $port
            if ($listener -and ($knownPid -le 0 -or [int]$listener.OwningProcess -ne $knownPid -or -not (Test-MorrowServiceProcess $name $knownPid))) {
                throw "Port $port for $name is occupied by an unmanaged process (PID $($listener.OwningProcess)); it was not stopped and no build was started."
            }
            if ($knownPid -gt 0 -and (Test-MorrowServiceProcess $name $knownPid)) {
                $backupRecord = $null
                $jarPath = Join-Path $script:MorrowRepoRoot "backend\$name\target\$name.jar"
                if (Test-Path -LiteralPath $jarPath) {
                    $oldJarHash = Get-MorrowJarHash $name
                    $backupPath = Join-Path $backupRoot "$name-$oldJarHash.jar"
                    if (Test-Path -LiteralPath $backupPath) {
                        $backupItem = Get-Item -LiteralPath $backupPath -Force
                        if ($backupItem.PSIsContainer -or ($backupItem.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) { throw "Refusing non-file artifact backup: $backupPath" }
                    }
                    Copy-Item -LiteralPath $jarPath -Destination $backupPath -Force
                    if ((Get-FileHash -LiteralPath $backupPath -Algorithm SHA256).Hash -ne $oldJarHash) { throw "Artifact backup verification failed for $name." }
                    $structuredEntry = $knownEntry -is [System.Collections.IDictionary]
                    $oldSourceFingerprint = if ($structuredEntry) { [string]$knownEntry.sourceFingerprint } elseif ($previousBuild) { [string]$previousBuild.sourceFingerprint } else { '' }
                    $oldJavaExecutable = if ($structuredEntry -and $knownEntry.javaExecutable) { [string]$knownEntry.javaExecutable } else { $script:MorrowJavaExecutable }
                    $oldJavaVersion = if ($structuredEntry -and $knownEntry.javaVersion) { [string]$knownEntry.javaVersion } else { $script:MorrowJavaVersion }
                    $backupRecord = [ordered]@{ port = $port; jarPath = $jarPath; backupPath = $backupPath; jarSha256 = $oldJarHash; sourceFingerprint = $oldSourceFingerprint; javaExecutable = $oldJavaExecutable; javaVersion = $oldJavaVersion; runtimeProfile = (Get-MorrowRuntimeProfile $knownEntry) }
                }
                Stop-Process -Id $knownPid -Force -ErrorAction SilentlyContinue
                $untilStopped = [DateTime]::UtcNow.AddSeconds(15)
                while ([DateTime]::UtcNow -lt $untilStopped -and (Get-Process -Id $knownPid -ErrorAction SilentlyContinue)) { Start-Sleep -Milliseconds 250 }
                if (Get-Process -Id $knownPid -ErrorAction SilentlyContinue) { throw "Managed service $name (PID $knownPid) did not stop before rebuild." }
                if ($backupRecord) { $stoppedBeforeBuild[$name] = $backupRecord }
                Remove-MorrowManagedPid $name $knownPid
            } elseif ($knownPid -gt 0) {
                Remove-MorrowManagedPid $name $knownPid
            }
        }
        Push-Location (Join-Path $script:MorrowRepoRoot 'backend')
        try {
            & mvn -ntp -B -pl mall4cloud-gateway,mall4cloud-auth,mall4cloud-rbac,mall4cloud-leaf,mall4cloud-multishop,mall4cloud-platform,mall4cloud-biz,mall4cloud-product,mall4cloud-search,mall4cloud-user,mall4cloud-order,mall4cloud-payment -am '-Dmaven.test.skip=true' '-Dprofiles.active=local' package
            if ($LASTEXITCODE -ne 0) { throw "Maven package failed (exit $LASTEXITCODE)." }
        } finally {
            # Boot repackage leaves a thin-JAR .original; keep only the current runnable JAR.
            foreach ($service in $services) {
                $original = Join-Path $script:MorrowRepoRoot "backend\$($service.name)\target\$($service.name).jar.original"
                if (Test-Path -LiteralPath $original -PathType Leaf) {
                    Remove-Item -LiteralPath $original -Force
                }
            }
            Pop-Location
        }
        $currentFingerprint = Get-MorrowBuildFingerprint
        if ($currentFingerprint -ne $buildInputFingerprint) {
            throw 'Backend source changed during the Maven build. The build was not recorded as current; wait for source edits to finish and rerun start-backend.ps1.'
        }
        $jarHashes = [ordered]@{}
        foreach ($service in $services) {
            $name = [string]$service.name
            $jarHashes[$name] = Get-MorrowJarHash $name
            if (-not $jarHashes[$name]) { throw "Built JAR missing for $name." }
        }
        $buildRecord = [ordered]@{ sourceFingerprint = $currentFingerprint; javaExecutable = $script:MorrowJavaExecutable; javaVersion = $script:MorrowJavaVersion; jarSha256 = $jarHashes; verifiedAt = [DateTime]::UtcNow.ToString('o') }
        $temporaryBuildPath = "$buildManifestPath.tmp"
        [System.IO.File]::WriteAllText($temporaryBuildPath, ($buildRecord | ConvertTo-Json -Depth 5), [System.Text.UTF8Encoding]::new($false))
        Move-Item -LiteralPath $temporaryBuildPath -Destination $buildManifestPath -Force
        Write-Output "Built current backend source fingerprint $currentFingerprint."
    } else {
        Write-Output "Reusing verified build fingerprint $currentFingerprint."
    }

    foreach ($service in $services) {
        $name = [string]$service.name
        $port = [int]$service.port
        $knownEntry = if ($pids.Contains($name)) { $pids[$name] } else { $null }
        $knownPid = if ($knownEntry -is [System.Collections.IDictionary]) { [int]$knownEntry.pid } elseif ($knownEntry) { [int]$knownEntry } else { 0 }
        $jar = Join-Path $script:MorrowRepoRoot "backend\$name\target\$name.jar"
        $jarHash = Get-MorrowJarHash $name
        $desiredProfile = if ($name -eq 'mall4cloud-payment' -and $PaymentTestOutcome) { "payment-test-$PaymentTestOutcome" } else { 'local' }
        if ($name -eq 'mall4cloud-payment' -and $PaymentTestOutcome -and $PaymentTestRefundOutcome -ne 'UNKNOWN') {
            $desiredProfile += "-refund-$PaymentTestRefundOutcome"
        }
        if ($name -eq 'mall4cloud-payment' -and $PaymentTestOutcome -and $PaymentTestRefundRetryOutcome) {
            $desiredProfile += "-retry-$PaymentTestRefundRetryOutcome"
        }
        if ($name -eq 'mall4cloud-auth' -and $AuthTestSink) { $desiredProfile = 'auth-test-sink' }
        $existingListener = Get-MorrowPortListener $port

        if ($knownPid -gt 0 -and (Test-MorrowServiceProcess $name $knownPid)) {
            if ($existingListener -and [int]$existingListener.OwningProcess -ne $knownPid) {
                throw "Port $port for $name is occupied by PID $($existingListener.OwningProcess), not its recorded PID $knownPid; no process was stopped."
            }
            if (-not $existingListener) {
                try {
                    Wait-MorrowTcpPort -Name $name -HostName 127.0.0.1 -Port $port -TimeoutSeconds 60
                } catch {
                    Stop-Process -Id $knownPid -Force -ErrorAction SilentlyContinue
                    Remove-MorrowManagedPid $name $knownPid
                    throw
                }
                $existingListener = Get-MorrowPortListener $port
            }
            $sameArtifact = $knownEntry -is [System.Collections.IDictionary] -and
                $knownEntry.jarSha256 -eq $jarHash -and
                $knownEntry.javaExecutable -eq $script:MorrowJavaExecutable -and
                $knownEntry.javaVersion -eq $script:MorrowJavaVersion -and
                $knownEntry.Contains('javaMaxHeapMb') -and [int]$knownEntry['javaMaxHeapMb'] -eq $JavaMaxHeapMb -and (Test-Path -LiteralPath $jar)
            if ($existingListener -and [int]$existingListener.OwningProcess -eq $knownPid -and $sameArtifact -and -not $Restart -and (Get-MorrowRuntimeProfile $knownEntry) -eq $desiredProfile) {
                Write-Output "$name already ready on 127.0.0.1:$port (pid $knownPid); reusing managed process."
                continue
            }

            # Replace only a recorded Java process whose command line still names this service JAR.
            Stop-Process -Id $knownPid -Force -ErrorAction SilentlyContinue
            $stopDeadline = [DateTime]::UtcNow.AddSeconds(15)
            while ([DateTime]::UtcNow -lt $stopDeadline -and (Get-Process -Id $knownPid -ErrorAction SilentlyContinue)) { Start-Sleep -Milliseconds 250 }
            if (Get-Process -Id $knownPid -ErrorAction SilentlyContinue) { throw "Managed service $name did not stop before replacement." }
            Remove-MorrowManagedPid $name $knownPid
            $existingListener = Get-MorrowPortListener $port
            while ($existingListener -and [int]$existingListener.OwningProcess -eq $knownPid -and [DateTime]::UtcNow -lt $stopDeadline) {
                Start-Sleep -Milliseconds 250
                $existingListener = Get-MorrowPortListener $port
            }
        } elseif ($knownPid -gt 0) {
            Remove-MorrowManagedPid $name $knownPid
        }

        if ($existingListener) {
            throw "Port $port for $name is already in use by PID $($existingListener.OwningProcess), which is not managed by this backend manifest."
        }

        if (-not (Test-Path -LiteralPath $jar)) { throw "Built jar not found: $jar" }
        $out = Join-Path $script:MorrowRuntimeRoot "$name.out.log"
        $err = Join-Path $script:MorrowRuntimeRoot "$name.err.log"
        $hostsFile = Join-Path $script:MorrowRuntimeRoot 'java.hosts'
        $javaArguments = @(
            $javaMemoryOptions
            '-Duser.timezone=UTC', "-Djdk.net.hosts.file=$hostsFile", '-jar', $jar,
            '--spring.profiles.active=local', '--server.address=127.0.0.1',
            '--spring.cloud.nacos.discovery.ip=127.0.0.1'
        )
        if ($name -eq 'mall4cloud-payment' -and $PaymentTestOutcome) {
            $javaArguments += @(Get-MorrowPaymentTestArguments $desiredProfile)
        }
        if ($name -eq 'mall4cloud-auth' -and $AuthTestSink) {
            $javaArguments += '--morrow.auth.sms.test-sink.enabled=true'
        }
        $process = Start-Process -FilePath $script:MorrowJavaExecutable -ArgumentList $javaArguments -WorkingDirectory $script:MorrowRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err

        $pids[$name] = [ordered]@{ pid = $process.Id; jarSha256 = $jarHash; jarPath = $jar; sourceFingerprint = $currentFingerprint; javaExecutable = $script:MorrowJavaExecutable; javaVersion = $script:MorrowJavaVersion; runtimeProfile = $desiredProfile; javaMaxHeapMb = $JavaMaxHeapMb }
        $startedThisRun[$name] = $process.Id
        Save-MorrowBackendPids

        $pendingStarts.Add(@{ name = $name; port = $port; process = $process; jarHash = $jarHash; deadline = [DateTime]::UtcNow.AddSeconds(360) })
        if ($pendingStarts.Count -ge $StartupConcurrency) { Wait-MorrowStartedServices }
    }
    Wait-MorrowStartedServices

    if ($ResetDemoInventory) {
        & (Join-Path $PSScriptRoot 'seed-demo.ps1') -ResetDemoInventory
    } else {
        & (Join-Path $PSScriptRoot 'seed-demo.ps1')
    }
    foreach ($service in $services) {
        $name = [string]$service.name
        $processId = Get-MorrowRecordedPid $pids[$name]
        $listener = Get-MorrowPortListener ([int]$service.port)
        if (-not $listener -or [int]$listener.OwningProcess -ne $processId -or -not (Test-MorrowServiceProcess $name $processId)) {
            throw "Service $name did not remain ready; artifact backups were retained."
        }
    }
    # Cleanup failure must not roll back a successfully started version.
    try {
        if ((Get-MorrowBuildFingerprint) -ne $currentFingerprint) { throw 'Source changed during startup; artifact backups were retained.' }
        Clear-MorrowVerifiedArtifactBackups -VersionVerified
    } catch {
        Write-Warning "Artifact backups were retained: $($_.Exception.Message)" -WarningAction Continue
    }
    Write-Output 'Backend is listening through the local gateway at http://127.0.0.1:8000.'
} catch {
    $startupFailure = $_
    Write-Warning "Backend startup failed: $($startupFailure.Exception.Message)" -WarningAction Continue
    # Rollback reuses service log paths; retain the failed version's diagnostics first.
    try {
        $failureLogs = Join-Path $script:MorrowRuntimeRoot ('failed-start-' + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss-fff'))
        New-Item -ItemType Directory -Path $failureLogs -Force | Out-Null
        foreach ($failedName in $startedThisRun.Keys) {
            foreach ($suffix in @('out', 'err')) {
                $failedLog = Join-Path $script:MorrowRuntimeRoot "$failedName.$suffix.log"
                if (Test-Path -LiteralPath $failedLog -PathType Leaf) { Copy-Item -LiteralPath $failedLog -Destination $failureLogs }
            }
        }
    } catch { Write-Warning 'Could not preserve startup logs; rollback will continue.' -WarningAction Continue }
    foreach ($entry in $startedThisRun.GetEnumerator()) {
        $name = [string]$entry.Key
        $processId = [int]$entry.Value
        if (Test-MorrowServiceProcess $name $processId) {
            Stop-Process -Id $processId -Force -ErrorAction SilentlyContinue
        }
        Remove-MorrowManagedPid $name $processId
    }
    foreach ($entry in $stoppedBeforeBuild.GetEnumerator()) {
        $name = [string]$entry.Key
        $record = $entry.Value
        $restoreProcess = $null
        try {
            if ((Get-FileHash -LiteralPath $record.backupPath -Algorithm SHA256).Hash -ne $record.jarSha256) { throw "Rollback backup hash mismatch for $name." }
            Copy-Item -LiteralPath $record.backupPath -Destination $record.jarPath -Force
            $out = Join-Path $script:MorrowRuntimeRoot "$name.out.log"
            $err = Join-Path $script:MorrowRuntimeRoot "$name.err.log"
            $hostsFile = Join-Path $script:MorrowRuntimeRoot 'java.hosts'
            $restoreArguments = @(
                $javaMemoryOptions
                "-Djdk.net.hosts.file=$hostsFile", '-jar', $record.jarPath,
                '--spring.profiles.active=local', '--server.address=127.0.0.1',
                '--spring.cloud.nacos.discovery.ip=127.0.0.1'
            )
            if ($record.runtimeProfile.StartsWith('payment-test-')) {
                $restoreArguments += @(Get-MorrowPaymentTestArguments $record.runtimeProfile)
            } elseif ($record.runtimeProfile -eq 'auth-test-sink') {
                $restoreArguments += '--morrow.auth.sms.test-sink.enabled=true'
            } elseif ($record.runtimeProfile -ne 'local') { throw "Unknown rollback runtime profile for $name." }
            $restoreProcess = Start-Process -FilePath $record.javaExecutable -ArgumentList $restoreArguments -WorkingDirectory $script:MorrowRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
            $pids[$name] = [ordered]@{ pid = $restoreProcess.Id; jarSha256 = $record.jarSha256; jarPath = $record.jarPath; sourceFingerprint = $record.sourceFingerprint; javaExecutable = $record.javaExecutable; javaVersion = $record.javaVersion; runtimeProfile = $record.runtimeProfile; javaMaxHeapMb = $JavaMaxHeapMb }
            Save-MorrowBackendPids
            Wait-MorrowTcpPort -Name $name -HostName 127.0.0.1 -Port ([int]$record.port) -TimeoutSeconds 360
            $listener = Get-MorrowPortListener ([int]$record.port)
            if (-not $listener -or [int]$listener.OwningProcess -ne $restoreProcess.Id) { throw "Restored process did not own port $($record.port)." }
            Write-Output "$name restored after failed build/startup; artifact backup retained."
        } catch {
            if ($restoreProcess -and (Test-MorrowServiceProcess $name $restoreProcess.Id)) {
                Stop-Process -Id $restoreProcess.Id -Force -ErrorAction SilentlyContinue
                Remove-MorrowManagedPid $name $restoreProcess.Id
            }
            Write-Warning "Could not restore prior $name service; artifact backups retained: $($_.Exception.Message)" -WarningAction Continue
        }
    }
    throw $startupFailure
} finally {
    if ($startupLock) { $startupLock.Dispose() }
}
