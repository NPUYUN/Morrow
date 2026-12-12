param(
    [string]$Gateway = 'http://127.0.0.1:8000',
    [string]$JavaHome = 'D:/Android/AS/jbr',
    [string]$SdkRoot = 'D:/Android/SDk',
    [string]$OutputDirectory,
    [string]$GradleExecutable
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$uri = [uri]$Gateway
if (-not $uri.IsAbsoluteUri -or $uri.UserInfo -or $uri.Query -or $uri.Fragment -or $uri.AbsolutePath -ne '/' -or $uri.Scheme -notin @('http','https')) { throw 'Gateway must be an HTTP(S) origin without credentials, path or query.' }
$localHost = $uri.Host -eq 'localhost'
$address = [Net.IPAddress]::None
if ([Net.IPAddress]::TryParse($uri.Host, [ref]$address) -and $address.AddressFamily -eq [Net.Sockets.AddressFamily]::InterNetwork) {
    $bytes = $address.GetAddressBytes()
    $localHost = $bytes[0] -eq 127 -or $bytes[0] -eq 10 -or ($bytes[0] -eq 192 -and $bytes[1] -eq 168) -or ($bytes[0] -eq 172 -and $bytes[1] -ge 16 -and $bytes[1] -le 31)
}
if ($uri.Scheme -eq 'http' -and -not $localHost) { throw 'HTTP debug exceptions are limited to an explicit local/private host. Use HTTPS for remote deployment.' }
if (-not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe')) -or -not (Test-Path -LiteralPath (Join-Path $SdkRoot 'platforms/android-36/android.jar'))) { throw 'JBR 21 and Android SDK 36 are required.' }
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $repo 'infra/local/.runtime/android-delivery' }
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$networkFile = Join-Path $PSScriptRoot 'android/app/src/debug/res/xml/network_security_config.xml'
$originalNetwork = [IO.File]::ReadAllText($networkFile)
$oldJava = $env:JAVA_HOME; $oldPath = $env:PATH; $oldSdk = $env:ANDROID_HOME; $oldSdkRoot = $env:ANDROID_SDK_ROOT; $oldApi = $env:VITE_API_BASE_URL; $oldLocalDebug = $env:MORROW_APP_LOCAL_DEBUG
try {
    $env:JAVA_HOME=$JavaHome; $env:ANDROID_HOME=$SdkRoot; $env:ANDROID_SDK_ROOT=$SdkRoot; $env:PATH="$JavaHome/bin;$env:PATH"
    if ((& "$JavaHome/bin/java.exe" -version 2>&1 | Out-String) -notmatch 'version "21\.') { throw 'Android build requires JBR 21. Backend Java 17 is separate.' }
    $env:VITE_API_BASE_URL=$Gateway.TrimEnd('/')
    $env:MORROW_APP_LOCAL_DEBUG=if ($uri.Scheme -eq 'http' -and $localHost) { 'true' } else { 'false' }
    $domain = [Security.SecurityElement]::Escape($uri.Host)
    [IO.File]::WriteAllText($networkFile, "<network-security-config><base-config cleartextTrafficPermitted=`"false`"><trust-anchors><certificates src=`"system`" /></trust-anchors></base-config><domain-config cleartextTrafficPermitted=`"$($uri.Scheme -eq 'http' | ForEach-Object { $_.ToString().ToLowerInvariant() })`"><domain>$domain</domain></domain-config></network-security-config>")
    [IO.File]::WriteAllText((Join-Path $PSScriptRoot 'android/local.properties'), 'sdk.dir=' + $SdkRoot.Replace('\','/') + "`n")
    Push-Location $PSScriptRoot
    try {
        & pnpm build; if ($LASTEXITCODE -ne 0) { throw 'Consumer bundle build failed.' }
        & pnpm exec cap sync android; if ($LASTEXITCODE -ne 0) { throw 'Capacitor sync failed.' }
        Push-Location android
        try {
            $gradleArgs = @('--no-daemon','--max-workers=2','-Dorg.gradle.jvmargs=-Xmx768m -Dfile.encoding=UTF-8')
            if ($env:HTTPS_PROXY) {
                $proxy = [uri]$env:HTTPS_PROXY
                if ($proxy.UserInfo) { throw 'Use an authenticated local proxy agent; credentials must not appear in Gradle arguments.' }
                $gradleArgs += @("-Dhttps.proxyHost=$($proxy.Host)","-Dhttps.proxyPort=$($proxy.Port)","-Dhttp.proxyHost=$($proxy.Host)","-Dhttp.proxyPort=$($proxy.Port)")
            }
            if (-not $GradleExecutable) { $GradleExecutable = Join-Path $PWD 'gradlew.bat' }
            & $GradleExecutable @gradleArgs assembleDebug
            if ($LASTEXITCODE -ne 0) { throw 'Android APK build failed.' }
        } finally { Pop-Location }
    } finally { Pop-Location }
    $apk = Join-Path $OutputDirectory 'morrow-consumer-0.1.0-debug.apk'
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'android/app/build/outputs/apk/debug/app-debug.apk') -Destination $apk -Force
    $record = [ordered]@{ applicationId='cn.morrow.consumer';versionName='0.1.0';versionCode=1;variant='debug';gateway=$Gateway;capacitor='8.7.1';gradle='8.14.3';agp='8.13.0';compileSdk=36;targetSdk=36;minSdk=24;buildTools='36.1.0';apk=$apk;sha256=(Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash;git=(& git -C $repo rev-parse HEAD);builtAt=[DateTime]::UtcNow.ToString('o') }
    $record | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $OutputDirectory 'android-build.json') -Encoding utf8NoBOM
    $record | ConvertTo-Json
} finally {
    [IO.File]::WriteAllText($networkFile,$originalNetwork)
    $env:JAVA_HOME=$oldJava; $env:PATH=$oldPath; $env:ANDROID_HOME=$oldSdk; $env:ANDROID_SDK_ROOT=$oldSdkRoot; $env:VITE_API_BASE_URL=$oldApi; $env:MORROW_APP_LOCAL_DEBUG=$oldLocalDebug
}
