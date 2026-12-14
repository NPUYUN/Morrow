[CmdletBinding()]
param([switch] $VerifyOnly)

. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

# Resolve the same literal/default expression that Spring receives from Nacos.
# This prevents the initializer and the FILE service from silently using different buckets.
function Get-MorrowMinioBucket([string] $Setting) {
    $template = Get-Content -LiteralPath (Join-Path $script:MorrowRepoRoot 'infra/local/nacos/application.yml') -Raw
    $matches = [regex]::Matches($template, ('(?m)^[ \t]+' + [regex]::Escape($Setting) + ':[ \t]*(\S+)[ \t]*\r?$'))
    if ($matches.Count -ne 1) { throw "Cannot resolve MinIO $Setting from the local Nacos template." }
    $value = $matches[0].Groups[1].Value
    if ($value -match '^\$\{([A-Z][A-Z0-9_]*):([^{}]+)\}$') {
        $configured = [Environment]::GetEnvironmentVariable($Matches[1])
        $value = if ([string]::IsNullOrWhiteSpace($configured)) { $Matches[2] } else { $configured }
    }
    $address = $null
    if ($value -notmatch '^(?!.*\.\.)(?!.*\.-)(?!.*-\.)[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$' -or
            [Net.IPAddress]::TryParse($value, [ref]$address)) {
        throw "MinIO $Setting must be a valid non-IP S3 bucket name."
    }
    return $value
}

$publicBucket = Get-MorrowMinioBucket 'bucket'
$privateBucket = Get-MorrowMinioBucket 'private-bucket'
if ($publicBucket -eq $privateBucket) { throw 'Public and private MinIO buckets must be different.' }
$originConfig = $env:MINIO_API_CORS_ALLOW_ORIGIN
if ([string]::IsNullOrWhiteSpace($originConfig)) {
    $originConfig = 'http://127.0.0.1:5180,http://127.0.0.1:5181,http://127.0.0.1:5182,http://localhost:5180,http://localhost:5181,http://localhost:5182,http://127.0.0.1:5173,http://localhost:5173'
}
$origins = @($originConfig.Split(',') | ForEach-Object { $_.Trim().TrimEnd('/') })
if ($origins.Count -lt 3 -or @($origins | Select-Object -Unique).Count -ne $origins.Count) {
    throw 'MINIO_API_CORS_ALLOW_ORIGIN must name at least the three real-site origins without duplicate entries.'
}
foreach ($origin in $origins) {
    $parsedOrigin = $null
    if (-not [Uri]::TryCreate($origin, [UriKind]::Absolute, [ref]$parsedOrigin) -or
            $parsedOrigin.Scheme -notin @('http', 'https') -or $parsedOrigin.UserInfo -or
            $parsedOrigin.Query -or $parsedOrigin.Fragment -or $parsedOrigin.AbsolutePath -ne '/' -or
            $origin -ne $parsedOrigin.GetLeftPart([UriPartial]::Authority)) {
        throw 'Each MinIO CORS entry must be an exact HTTP(S) origin without a path, credentials or wildcard.'
    }
}
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'MinIO initialization requires Docker Compose and a running minio service.' }
if ([string]::IsNullOrWhiteSpace($env:MINIO_ROOT_PASSWORD)) { throw 'MinIO root credentials are missing from the local environment.' }
$minioUser = if ([string]::IsNullOrWhiteSpace($env:MINIO_ROOT_USER)) { 'morrow-local' } else { $env:MINIO_ROOT_USER }
$mcHost = 'http://' + [Uri]::EscapeDataString($minioUser) + ':' + [Uri]::EscapeDataString($env:MINIO_ROOT_PASSWORD) + '@127.0.0.1:9000'
Wait-MorrowHttp -Name 'MinIO readiness' -Uri 'http://127.0.0.1:9000/minio/health/ready' -TimeoutSeconds 120 | Out-Null

function Invoke-MorrowMinioCli([string[]] $CliArgs, [string] $Label) {
    # Use MC_HOST rather than writing an alias containing credentials to disk.
    # Capture both streams: CLI failures may contain request details and must not be echoed.
    $output = @(& docker compose --env-file $script:MorrowEnvFile -f $script:MorrowComposeFile `
        exec -T -e "MC_HOST_morrowinit=$script:mcHost" minio /usr/bin/mc --json @CliArgs 2>&1)
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        throw "MinIO $Label failed. A running local minio service, official /usr/bin/mc, and valid local root credentials are required; raw output was withheld."
    }
    try {
        $records = @($output | ForEach-Object { ConvertFrom-Json -InputObject ([string]$_) -ErrorAction Stop })
        if ($records.Count -ne 1 -or $records[0].status -ne 'success') { throw 'Unexpected mc result.' }
        return $records[0]
    } catch { throw "MinIO $Label returned no verifiable successful JSON result; raw output was withheld." }
}

foreach ($bucket in @($publicBucket, $privateBucket)) {
    if (-not $VerifyOnly) {
        [void](Invoke-MorrowMinioCli -CliArgs @('mb', '--ignore-existing', "morrowinit/$bucket") -Label "ensure bucket $bucket")
    }
    [void](Invoke-MorrowMinioCli -CliArgs @('stat', "morrowinit/$bucket") -Label "inspect bucket $bucket")
}
if (-not $VerifyOnly) {
    [void](Invoke-MorrowMinioCli -CliArgs @('anonymous', 'set', 'download', "morrowinit/$publicBucket") -Label 'set public download policy')
    [void](Invoke-MorrowMinioCli -CliArgs @('anonymous', 'set', 'private', "morrowinit/$privateBucket") -Label 'remove private anonymous policy')
}
$publicPolicy = Invoke-MorrowMinioCli -CliArgs @('anonymous', 'get', "morrowinit/$publicBucket") -Label 'read public policy'
$privatePolicy = Invoke-MorrowMinioCli -CliArgs @('anonymous', 'get', "morrowinit/$privateBucket") -Label 'read private policy'
if ($publicPolicy.permission -ne 'download' -or $privatePolicy.permission -ne 'private') {
    throw 'MinIO policy verification failed: public must be download-only and private must have no anonymous access.'
}

$http = [Net.Http.HttpClient]::new()
$http.Timeout = [TimeSpan]::FromSeconds(10)
function Assert-MorrowMinioCors([string] $Origin, [bool] $Allowed) {
    $request = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Options,
        "http://127.0.0.1:9000/$script:privateBucket/morrow-cors-preflight")
    [void]$request.Headers.TryAddWithoutValidation('Origin', $Origin)
    [void]$request.Headers.TryAddWithoutValidation('Access-Control-Request-Method', 'PUT')
    [void]$request.Headers.TryAddWithoutValidation('Access-Control-Request-Headers', 'content-type')
    $response = $null
    try {
        $response = $script:http.SendAsync($request).GetAwaiter().GetResult()
        $returnedOrigin = if ($response.Headers.Contains('Access-Control-Allow-Origin')) {
            [string]::Join(',', $response.Headers.GetValues('Access-Control-Allow-Origin'))
        } else { '' }
        if ($Allowed) {
            $methods = if ($response.Headers.Contains('Access-Control-Allow-Methods')) {
                [string]::Join(',', $response.Headers.GetValues('Access-Control-Allow-Methods'))
            } else { '' }
            $headers = if ($response.Headers.Contains('Access-Control-Allow-Headers')) {
                [string]::Join(',', $response.Headers.GetValues('Access-Control-Allow-Headers'))
            } else { '' }
            if (-not $response.IsSuccessStatusCode -or $returnedOrigin -ne $Origin -or
                    $methods -notmatch '(?i)(^|[,\s])PUT([,\s]|$)' -or
                    $headers -notmatch '(?i)(^|[,\s])(content-type|\*)([,\s]|$)') {
                throw 'Allowed-site MinIO CORS preflight did not match the configured origin, PUT and content-type.'
            }
        } elseif ($returnedOrigin -eq '*' -or $returnedOrigin -eq $Origin) {
            throw 'MinIO still allows an unconfigured browser origin.'
        }
    } finally {
        if ($null -ne $response) { $response.Dispose() }
        $request.Dispose()
    }
}
try {
    foreach ($origin in $origins) { Assert-MorrowMinioCors -Origin $origin -Allowed $true }
    Assert-MorrowMinioCors -Origin 'http://morrow-unconfigured.invalid:59999' -Allowed $false
} catch {
    throw 'MinIO CORS verification failed. Recreate minio with the Compose MINIO_API_CORS_ALLOW_ORIGIN setting, then rerun initialization; existing objects were preserved.'
} finally { $http.Dispose(); $mcHost = $null }

Write-Output 'Verified MinIO public download/private policies and configured real-site/development CORS origins; existing objects and other buckets were preserved.'
