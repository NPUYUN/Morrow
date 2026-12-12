[CmdletBinding()]
param(
    [string] $Gateway = 'http://127.0.0.1:8000',
    [ValidateSet('REVIEW', 'PRODUCT', 'AFTERSALE', 'SHOP_QUALIFICATION')]
    [string] $Scene = 'REVIEW',
    [switch] $KeepReadyFile,
    [switch] $IncludeInfectionCheck,
    [switch] $ValidateFixturesOnly,
    [string] $StatePath,
    [ValidatePattern('^[A-Z][A-Z0-9_]{1,64}$')] [string] $AccountEnvPrefix
)

. (Join-Path $PSScriptRoot 'common.ps1')

$ErrorActionPreference = 'Stop'
$gateway = $Gateway.TrimEnd('/')
$token = ''
$files = [System.Collections.Generic.List[object]]::new()
$http = [System.Net.Http.HttpClient]::new()
$runId = 'file-ready-' + [Guid]::NewGuid().ToString('N')
if ([string]::IsNullOrWhiteSpace($StatePath)) { $StatePath = Join-Path $script:MorrowRuntimeRoot "$runId.json" }
if (Test-Path -LiteralPath $StatePath) { throw 'File fixture state already exists; inspect it before creating new files.' }

function Save-FileFixtures {
    $parent = Split-Path -Parent $script:StatePath
    if ($parent -and -not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    $journal = @{ runId = $script:runId; scene = $script:Scene; files = @($script:files.ToArray()) }
    [IO.File]::WriteAllText("$script:StatePath.tmp", ($journal | ConvertTo-Json -Depth 10), [Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath "$script:StatePath.tmp" -Destination $script:StatePath -Force
}

function Invoke-FileApi {
    param([string] $Method, [string] $Path, [object] $Body = $null, [hashtable] $ExtraHeaders = @{})
    $headers = @{ locale = 'zh_CN' }
    if ($script:token) { $headers.Authorization = $script:token }
    foreach ($name in $ExtraHeaders.Keys) { $headers[$name] = $ExtraHeaders[$name] }
    $invoke = @{ Method = $Method; Uri = "$script:gateway$Path"; Headers = $headers; TimeoutSec = 60 }
    if ($script:token -and (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    if ($null -ne $Body) {
        $invoke.ContentType = 'application/json'
        $invoke.Body = ConvertTo-Json -InputObject $Body -Depth 20 -Compress
    }
    $response = Invoke-RestMethod @invoke
    if ([string]$response.code -ne '00000') {
        throw "FILE API $Method $Path returned $($response.code): $($response.msg)"
    }
    return $response.data
}

function Get-Sha256Hex([byte[]] $Bytes) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        return [System.BitConverter]::ToString($sha.ComputeHash($Bytes)).Replace('-', '').ToLowerInvariant()
    } finally { $sha.Dispose() }
}

function New-PngFixture([bool] $Infected) {
    $png = [Convert]::FromBase64String('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR4nGP4DwQACfsD/fteaysAAAAASUVORK5CYII=')
    if (-not $Infected) { return ,$png }
    # Explicit, harmless standard EICAR antivirus test. Build the ZIP in memory;
    # never embed an encoded test archive or write it to the Windows filesystem.
    # The endpoint's antivirus may block this optional test: do not disable it or
    # add exclusions. Run the explicit infection test in a Linux container instead.
    $eicar = [Text.Encoding]::ASCII.GetBytes('X5O!P%@AP[4\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*')
    $memory = [IO.MemoryStream]::new()
    try {
        $memory.Write($png, 0, $png.Length)
        $zip = [IO.Compression.ZipArchive]::new($memory, [IO.Compression.ZipArchiveMode]::Create, $true)
        try {
            $entry = $zip.CreateEntry('eicar.com', [IO.Compression.CompressionLevel]::Optimal)
            $entry.LastWriteTime = [DateTimeOffset]::new(2026, 12, 1, 0, 0, 0, [TimeSpan]::Zero)
            $entryStream = $entry.Open()
            try { $entryStream.Write($eicar, 0, $eicar.Length) }
            finally { $entryStream.Dispose() }
        } finally { $zip.Dispose() }
        return ,$memory.ToArray()
    } finally { $memory.Dispose() }
}

function Send-SignedPut {
    param([object] $Ticket, [byte[]] $Bytes)
    $uri = [Uri]$Ticket.uploadUrl
    if ($uri.UserInfo -or $uri.Scheme -notin @('https', 'http')) { throw 'FILE ticket URL is invalid.' }
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Put, $uri)
    $content = [System.Net.Http.ByteArrayContent]::new($Bytes)
    $content.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::Parse('image/png')
    $request.Content = $content
    $ticketHeaders = $Ticket.headers
    $entries = if ($ticketHeaders -is [System.Collections.IDictionary]) {
        $ticketHeaders.GetEnumerator() | ForEach-Object { [PSCustomObject]@{ Name = $_.Key; Value = $_.Value } }
    } else {
        $ticketHeaders.PSObject.Properties
    }
    foreach ($header in $entries) {
        if ($header.Name -ieq 'Content-Type') { continue }
        if ($header.Name -match '^(Authorization|Cookie)$') { throw 'FILE ticket included an unexpected credential header.' }
        [void]$request.Headers.TryAddWithoutValidation([string]$header.Name, [string]$header.Value)
    }
    try {
        $response = $script:http.SendAsync($request).GetAwaiter().GetResult()
        if (-not $response.IsSuccessStatusCode) { throw "Signed MinIO PUT failed with HTTP $([int]$response.StatusCode)." }
    } finally { $request.Dispose() }
}

function Wait-FileTerminal([string] $FileId) {
    $until = [DateTime]::UtcNow.AddSeconds(180)
    do {
        $state = Invoke-FileApi GET "/mall4cloud_biz/a/files/$([Uri]::EscapeDataString($FileId))"
        if ($state.status -in @('READY', 'REJECTED')) { return $state }
        if ($state.status -ne 'PROCESSING') { throw "File $FileId returned unexpected state $($state.status)." }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $until)
    throw "File $FileId remained PROCESSING; preserve it and retry GET with this same fileId."
}

function Invoke-UploadFixture([string] $Name, [byte[]] $Bytes, [string] $ExpectedStatus) {
    $hash = Get-Sha256Hex $Bytes
    $Name = "$script:runId-$Name"
    $file = [PSCustomObject]@{ fileId = $null; name = $Name; sha256 = $hash;
        completeKey = [Guid]::NewGuid().ToString(); status = 'TICKET_UNKNOWN'; keep = $false; deleted = $false }
    $script:files.Add($file)
    Save-FileFixtures
    $ticket = Invoke-FileApi POST '/mall4cloud_biz/a/files/upload-ticket' @{
        scene = $script:Scene
        fileName = $Name
        contentType = 'image/png'
        size = $Bytes.LongLength
        sha256 = $hash
    }
    $file.fileId = [string]$ticket.fileId
    $file.status = 'UPLOADING'
    Save-FileFixtures
    Send-SignedPut -Ticket $ticket -Bytes $Bytes
    $key = $file.completeKey
    $file.status = 'COMPLETE_UNKNOWN'
    Save-FileFixtures
    [void](Invoke-FileApi POST "/mall4cloud_biz/a/files/$($file.fileId)/complete" @{ sha256 = $hash } -ExtraHeaders @{ 'Idempotency-Key' = $key })
    $state = Wait-FileTerminal $file.fileId
    $file.status = [string]$state.status
    Save-FileFixtures
    if ($state.status -ne $ExpectedStatus) { throw "$Name expected $ExpectedStatus but got $($state.status)." }
    $urlProperty = $state.PSObject.Properties['url']
    $readUrl = if ($null -ne $urlProperty) { [string]$urlProperty.Value } else { '' }
    if ($state.status -eq 'READY') {
        if ([string]::IsNullOrWhiteSpace($readUrl)) { throw "$Name reached READY without a readable URL." }
        $downloaded = $script:http.GetByteArrayAsync($readUrl).GetAwaiter().GetResult()
        if ((Get-Sha256Hex $downloaded) -ne $hash) { throw "$Name downloaded bytes do not match the uploaded SHA-256." }
        if ($script:Scene -in @('AFTERSALE', 'SHOP_QUALIFICATION')) {
            $unsigned = [UriBuilder]::new([Uri]$readUrl)
            $unsigned.Query = ''
            $anonymous = $script:http.GetAsync($unsigned.Uri).GetAwaiter().GetResult()
            if ($anonymous.IsSuccessStatusCode) { throw "$Name private bucket allowed anonymous object reads." }
            Write-Host "PASS ${Name}: private URL is readable while anonymous bucket access is denied (HTTP $([int]$anonymous.StatusCode))."
        }
        Write-Host "PASS ${Name}: real MinIO PUT, FILE-002, ClamAV CLEAN, READY URL and SHA-256 verified; fileId=$($file.fileId)."
    } elseif (-not [string]::IsNullOrWhiteSpace($readUrl)) {
        throw "$Name was REJECTED but exposed a URL."
    } else {
        Write-Host "PASS ${Name}: real FILE upload reached REJECTED with no readable URL; fileId=$($file.fileId)."
    }
    return $file
}

if ($ValidateFixturesOnly) {
    try {
        $cleanBytes = New-PngFixture $false
        $testBytes = New-PngFixture $true
        $archiveMemory = [IO.MemoryStream]::new($testBytes, $false)
        try {
            $archive = [IO.Compression.ZipArchive]::new($archiveMemory, [IO.Compression.ZipArchiveMode]::Read)
            try {
                $entry = $archive.GetEntry('eicar.com')
                if ($null -eq $entry -or $entry.Length -ne 68 -or $cleanBytes.Length -ne 68) {
                    throw 'In-memory standard EICAR archive or clean PNG fixture is invalid.'
                }
            } finally { $archive.Dispose() }
        } finally { $archiveMemory.Dispose() }
        Write-Output 'Validated clean PNG and explicit standard EICAR ZIP construction in memory; no credentials, network, database or file writes.'
    } finally { $http.Dispose() }
    return
}

Import-MorrowEnv
try {
    Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'clamav', 'sh', '/usr/local/bin/morrow-clamav-healthcheck.sh') | Out-Null
    if ([string]::IsNullOrWhiteSpace($AccountEnvPrefix)) {
        $AccountEnvPrefix = if ($Scene -eq 'PRODUCT') { 'MORROW_DEMO_SHOP' } else { 'MORROW_DEMO' }
    }
    $principalSuffix = if ($Scene -eq 'PRODUCT') { 'USERNAME' } else { 'PHONE' }
    $principal = [Environment]::GetEnvironmentVariable("${AccountEnvPrefix}_$principalSuffix")
    $credentials = [Environment]::GetEnvironmentVariable("${AccountEnvPrefix}_PASSWORD")
    $sysType = if ($Scene -eq 'PRODUCT') { 1 } else { 0 }
    $login = Invoke-FileApi POST '/mall4cloud_auth/ua/login' @{
        principal = $principal
        credentials = $credentials
        sysType = $sysType
    }
    $script:token = [string]$login.accessToken
    if (-not $script:token) { throw 'Synthetic FILE login did not return an access token.' }

    $clean = Invoke-UploadFixture "morrow-ready-$($Scene.ToLowerInvariant()).png" (New-PngFixture $false) 'READY'
    if ($KeepReadyFile) {
        $clean.keep = $true
        Save-FileFixtures
        Write-Output "READY fixture retained for a separate business-reference test; fileId=$($clean.fileId)."
    }
    if ($IncludeInfectionCheck) {
        $infected = Invoke-UploadFixture "morrow-eicar-in-$($Scene.ToLowerInvariant()).png" (New-PngFixture $true) 'REJECTED'
        Write-Output 'PASS scanner: a PNG with an explicit standard EICAR ZIP passed MIME inspection and was rejected by the real scanner.'
    } else {
        Write-Output 'Infection check not requested; this run proves only CLEAN/READY behavior. Use -IncludeInfectionCheck explicitly, or run the standard test in Linux when endpoint antivirus blocks it.'
    }
} finally {
    foreach ($file in $files) {
        if ($file.keep) { continue }
        if ([string]::IsNullOrWhiteSpace([string]$file.fileId)) { continue }
        if ($file.status -in @('READY', 'REJECTED')) {
            try {
                [void](Invoke-FileApi DELETE "/mall4cloud_biz/a/files/$([Uri]::EscapeDataString($file.fileId))")
                $file.deleted = $true
                Write-Output "CLEANED terminal synthetic fileId=$($file.fileId)."
            } catch {
                Write-Warning "Terminal test file $($file.fileId) was not deleted through the API; inspect it before cleanup."
            }
        } else {
            Write-Warning "Preserving non-terminal fileId=$($file.fileId) status=$($file.status); resume by querying the same fileId."
        }
    }
    Save-FileFixtures
    Write-Output "File fixture recovery journal: $StatePath; no Token or signed URL is stored."
    if ($script:token) {
        try { [void](Invoke-FileApi POST '/mall4cloud_auth/login_out') }
        catch { Write-Warning 'Synthetic FILE session could not be revoked; no credentials were written to the journal.' }
        finally { $script:token = '' }
    }
    $http.Dispose()
}
