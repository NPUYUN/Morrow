[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [ValidateSet('Begin', 'Resume')] [string] $Phase,
    [string] $Gateway = 'http://127.0.0.1:8000',
    [string] $StatePath = (Join-Path $PSScriptRoot '..\.runtime\file-scan-recovery.json')
)

. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
$ErrorActionPreference = 'Stop'
$script:gateway = $Gateway.TrimEnd('/')
$script:token = ''
$http = [System.Net.Http.HttpClient]::new()

function Invoke-RecoveryApi {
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
        $invoke.Body = ConvertTo-Json -InputObject $Body -Depth 10 -Compress
    }
    $response = Invoke-RestMethod @invoke
    if ([string]$response.code -ne '00000') { throw "Recovery API $Method $Path returned $($response.code): $($response.msg)" }
    return $response.data
}

function Login-RecoveryConsumer {
    $login = Invoke-RecoveryApi POST '/mall4cloud_auth/ua/login' @{
        principal = $env:MORROW_DEMO_PHONE
        credentials = $env:MORROW_DEMO_PASSWORD
        sysType = 0
    }
    $script:token = [string]$login.accessToken
    if (-not $script:token) { throw 'Synthetic consumer login did not return an access token.' }
}

function Get-BytesHash([byte[]] $Bytes) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { return [System.BitConverter]::ToString($sha.ComputeHash($Bytes)).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
}

function Send-RecoveryPut([string] $Url, [object] $Headers, [byte[]] $Bytes) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Put, [Uri]$Url)
    $request.Content = [System.Net.Http.ByteArrayContent]::new($Bytes)
    $request.Content.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::Parse('image/png')
    foreach ($header in $Headers.PSObject.Properties) {
        if ($header.Name -ieq 'Content-Type') { continue }
        if ($header.Name -match '^(Authorization|Cookie)$') { throw 'Storage ticket included an unexpected credential header.' }
        [void]$request.Headers.TryAddWithoutValidation([string]$header.Name, [string]$header.Value)
    }
    try {
        $response = $script:http.SendAsync($request).GetAwaiter().GetResult()
        if (-not $response.IsSuccessStatusCode) { throw "Signed MinIO PUT failed with HTTP $([int]$response.StatusCode)." }
    } finally { $request.Dispose() }
}

try {
    if ($Phase -eq 'Begin') {
        if (Test-Path -LiteralPath $StatePath) { throw "A recovery fixture already exists at $StatePath; resume or inspect it first." }
        $scanner = [System.Net.Sockets.TcpClient]::new()
        try {
            $connection = $scanner.ConnectAsync('127.0.0.1', [int]$env:CLAMAV_PORT)
            $reachable = $false
            try { $reachable = $connection.Wait(750) -and $scanner.Connected }
            catch {
                # Connection-refused is the expected stopped-scanner condition.
                # Preserve unrelated failures rather than treating every error as unavailable.
                if ($_.Exception.GetBaseException() -isnot [System.Net.Sockets.SocketException]) { throw }
            }
            if ($reachable) {
                throw 'Begin phase requires the coordinator to stop only ClamAV first; scanner is currently reachable.'
            }
        } finally { $scanner.Dispose() }

        Login-RecoveryConsumer
        $png = [Convert]::FromBase64String('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/bXcAAAAASUVORK5CYII=')
        $hash = Get-BytesHash $png
        $ticket = Invoke-RecoveryApi POST '/mall4cloud_biz/a/files/upload-ticket' @{
            scene = 'REVIEW'
            fileName = 'morrow-processing-recovery.png'
            contentType = 'image/png'
            size = $png.LongLength
            sha256 = $hash
        }
        $state = [PSCustomObject]@{
            fileId = [string]$ticket.fileId
            completeKey = [Guid]::NewGuid().ToString()
            sha256 = $hash
            scene = 'REVIEW'
            createdAt = [DateTime]::UtcNow.ToString('o')
        }
        $stateDirectory = Split-Path -Parent $StatePath
        if (-not (Test-Path -LiteralPath $stateDirectory)) { New-Item -ItemType Directory -Path $stateDirectory -Force | Out-Null }
        $state | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $StatePath -Encoding utf8
        # Persist the only recoverable file ID and complete key before any storage/API write.
        # A failed PUT can then be inspected and cleaned without allocating an unrelated file.
        Send-RecoveryPut -Url $ticket.uploadUrl -Headers $ticket.headers -Bytes $png
        $completed = Invoke-RecoveryApi POST "/mall4cloud_biz/a/files/$($state.fileId)/complete" `
            @{ sha256 = $state.sha256 } @{ 'Idempotency-Key' = $state.completeKey }
        if ($completed.status -ne 'PROCESSING') {
            throw "Expected PROCESSING while ClamAV is stopped, got $($completed.status); preserve fileId=$($state.fileId)."
        }
        Write-Output "PASS begin: scanner-unavailable completion remains PROCESSING; fileId=$($state.fileId). State saved without credentials to $StatePath."
    } else {
        if (-not (Test-Path -LiteralPath $StatePath)) { throw "No recovery state exists at $StatePath." }
        Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'clamav', 'sh', '/usr/local/bin/morrow-clamav-healthcheck.sh') | Out-Null
        $state = Get-Content -LiteralPath $StatePath -Raw | ConvertFrom-Json
        if ([string]$state.fileId -notmatch '^[1-9][0-9]{0,18}$' -or
                [string]$state.completeKey -notmatch '^[A-Za-z0-9_-]{16,128}$' -or
                [string]$state.sha256 -notmatch '^[0-9a-f]{64}$' -or
                [string]$state.scene -ne 'REVIEW') {
            throw 'Recovery state is not a valid FILE fixture; inspect it without sending requests.'
        }
        Login-RecoveryConsumer
        # Re-submit FILE-002 with the saved key/hash before querying; no ticket or file ID is replaced.
        [void](Invoke-RecoveryApi POST "/mall4cloud_biz/a/files/$($state.fileId)/complete" `
            @{ sha256 = [string]$state.sha256 } @{ 'Idempotency-Key' = [string]$state.completeKey })
        $until = [DateTime]::UtcNow.AddSeconds(180)
        do {
            $info = Invoke-RecoveryApi GET "/mall4cloud_biz/a/files/$($state.fileId)"
            if ($info.status -in @('READY', 'REJECTED')) { break }
            Start-Sleep -Seconds 2
        } while ([DateTime]::UtcNow -lt $until)
        if ($info.status -ne 'READY') { throw "File $($state.fileId) did not recover to READY; current status=$($info.status). Preserve the state file and retry."
        }
        $download = $script:http.GetByteArrayAsync([string]$info.url).GetAwaiter().GetResult()
        if ((Get-BytesHash $download) -ne [string]$state.sha256) { throw 'Recovered READY URL bytes do not match the original upload digest.' }
        Write-Output "PASS resume: the original fileId, completion key and SHA-256 recovered to READY; fileId=$($state.fileId). No new ticket was issued."
        Write-Output 'The terminal unreferenced file is retained for the coordinator to verify undo-log state and delete through FILE-004.'
    }
} finally {
    if ($script:token) {
        try { [void](Invoke-RecoveryApi POST '/mall4cloud_auth/login_out') }
        catch { Write-Warning 'Synthetic FILE recovery session could not be revoked.' }
        finally { $script:token = '' }
    }
    $http.Dispose()
}
