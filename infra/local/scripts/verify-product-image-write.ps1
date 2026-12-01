[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [ValidatePattern('^[1-9][0-9]{0,18}$')] [string] $CategoryId,
    [Parameter(Mandatory = $true)] [ValidatePattern('^[1-9][0-9]{0,18}$')] [string] $ShopCategoryId,
    [ValidatePattern('^[1-9][0-9]{0,18}$')] [string] $SaleAttributeId,
    [Parameter(Mandatory = $true)] [ValidatePattern('^[1-9][0-9]{0,18}$')] [string] $FileId,
    [Parameter(Mandatory = $true)] [ValidatePattern('^[1-9][0-9]{0,18}$')] [string] $ReplacementFileId,
    [string] $Gateway = 'http://127.0.0.1:8000',
    [string] $StatePath,
    [ValidatePattern('^[A-Z][A-Z0-9_]{1,64}$')] [string] $AccountEnvPrefix = 'MORROW_DEMO_SHOP'
)

. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
$ErrorActionPreference = 'Stop'
$script:gateway = $Gateway.TrimEnd('/')
$script:token = ''
$fixtureCode = 'FILETEST' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
if ([string]::IsNullOrWhiteSpace($StatePath)) {
    $StatePath = Join-Path $script:MorrowRuntimeRoot "product-image-write-$fixtureCode.json"
}
if (Test-Path -LiteralPath $StatePath) { throw 'Product fixture state already exists; inspect it before creating another product.' }
$journal = [ordered]@{ fixtureCode = $fixtureCode; phase = 'PREPARED'; fileId = $FileId;
    replacementFileId = $ReplacementFileId; categoryId = $CategoryId; shopCategoryId = $ShopCategoryId; saleAttributeId = $SaleAttributeId;
    spuId = $null; version = $null; cleanupRequired = $true }

function Save-ProductFixture {
    $parent = Split-Path -Parent $script:StatePath
    if ($parent -and -not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    [IO.File]::WriteAllText("$script:StatePath.tmp", ($script:journal | ConvertTo-Json -Depth 12), [Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath "$script:StatePath.tmp" -Destination $script:StatePath -Force
}

function Invoke-ProductApi {
    param([string] $Method, [string] $Path, [object] $Body = $null, [switch] $AllowHttpError)
    $headers = @{ locale = 'zh_CN' }
    if ($script:token) { $headers.Authorization = $script:token }
    $invoke = @{ Method = $Method; Uri = "$script:gateway$Path"; Headers = $headers; TimeoutSec = 60 }
    if ($script:token -and (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    if ($AllowHttpError) {
        if (-not (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHttpErrorCheck')) {
            throw 'This verification script requires PowerShell 7 Invoke-RestMethod SkipHttpErrorCheck support.'
        }
        $invoke.SkipHttpErrorCheck = $true
        $invoke.StatusCodeVariable = 'morrowProductStatusCode'
    }
    if ($null -ne $Body) {
        $invoke.ContentType = 'application/json'
        $invoke.Body = ConvertTo-Json -InputObject $Body -Depth 20 -Compress
    }
    $response = Invoke-RestMethod @invoke
    $statusCode = if ($AllowHttpError) { [int]$morrowProductStatusCode } else { 200 }
    return [PSCustomObject]@{ statusCode = $statusCode; body = $response }
}

function Assert-ProductSuccess([object] $Response, [string] $Label) {
    if ($Response.statusCode -lt 200 -or $Response.statusCode -ge 300 -or [string]$Response.body.code -ne '00000') {
        throw "$Label returned HTTP $($Response.statusCode), code $($Response.body.code): $($Response.body.msg)"
    }
    return $Response.body.data
}

function Assert-FileReferenceConflict([string] $TargetFileId) {
    $result = Invoke-ProductApi DELETE "/mall4cloud_biz/a/files/$TargetFileId" -AllowHttpError
    if ($result.statusCode -ne 409 -or [string]$result.body.code -ne 'RESOURCE_IN_USE') {
        throw "Referenced file $TargetFileId expected HTTP 409 RESOURCE_IN_USE, got HTTP $($result.statusCode) code $($result.body.code)."
    }
    Write-Output "PASS fileId=$TargetFileId remains protected while a product reference is active."
}

$product = $null
try {
    $loginResponse = Invoke-ProductApi POST '/mall4cloud_auth/ua/login' @{
        principal = [Environment]::GetEnvironmentVariable("${AccountEnvPrefix}_USERNAME")
        credentials = [Environment]::GetEnvironmentVariable("${AccountEnvPrefix}_PASSWORD")
        sysType = 1
    }
    $login = Assert-ProductSuccess $loginResponse 'synthetic merchant login'
    $script:token = [string]$login.accessToken
    if (-not $script:token) { throw 'Synthetic merchant login did not return an access token.' }

    $code = $fixtureCode
    $saleAttributes = @()
    $skuProperties = '默认规格'
    if (-not [string]::IsNullOrWhiteSpace($SaleAttributeId)) {
        $saleAttributes = @(@{ attrId = $SaleAttributeId; name = '规格'; value = '标准'; saleAttribute = $true })
        $skuProperties = '规格:标准'
    }
    $create = @{
        name = "扫描器图片验收 $($code)"
        sellingPoint = '仅用于本机商品图片引用验收'
        categoryId = $CategoryId
        shopCategoryId = $ShopCategoryId
        brandId = $null
        mainImgFileId = $FileId
        imageFileIds = @($FileId)
        detail = '完成后由验收人员通过商家商品接口删除此测试草稿。'
        spuAttrValues = $saleAttributes
        skuList = @(@{
            skuName = '标准课程'
            properties = $skuProperties
            priceFee = 100
            marketPriceFee = 100
            initialStock = 1
            imgFileId = $FileId
            merchantCode = $code
            memberPrices = @()
        })
        seq = 0
        supportsSevenDay = $true
    }
    $journal.phase = 'CREATE_DISPATCHED_UNKNOWN'
    Save-ProductFixture
    Write-Output "Product fixture recovery journal: $StatePath; merchantCode=$fixtureCode. Do not repeat an UNKNOWN create."
    $product = Assert-ProductSuccess (Invoke-ProductApi POST '/mall4cloud_product/admin/spu' $create) 'HTTP product create with READY image'
    $journal.spuId = [string]$product.spuId
    $journal.version = $product.version
    $journal.phase = 'CREATED'
    Save-ProductFixture
    if (-not $product.spuId -or -not $product.version -or -not $product.editable.skuList[0].skuId) {
        throw 'Product create response omitted the authoritative SPU version or SKU id needed for update.'
    }
    Write-Output "PASS product create claimed READY image through the actual HTTP endpoint; spuId=$($product.spuId), skuId=$($product.editable.skuList[0].skuId)."
    Assert-FileReferenceConflict $FileId

    $replacementCode = $code
    $update = @{
        spuId = [string]$product.spuId
        version = [int]$product.version
        name = $create.name
        sellingPoint = $create.sellingPoint
        categoryId = $CategoryId
        shopCategoryId = $ShopCategoryId
        brandId = $null
        mainImgFileId = $ReplacementFileId
        imageFileIds = @($ReplacementFileId)
        detail = $create.detail
        spuAttrValues = $create.spuAttrValues
        skuList = @(@{
            skuId = [string]$product.editable.skuList[0].skuId
            skuName = '标准课程'
            properties = $skuProperties
            priceFee = 100
            marketPriceFee = 100
            initialStock = 0
            imgFileId = $ReplacementFileId
            merchantCode = $replacementCode
            memberPrices = @()
        })
        seq = 0
        supportsSevenDay = $true
    }
    $journal.phase = 'UPDATE_DISPATCHED_UNKNOWN'
    Save-ProductFixture
    $updated = Assert-ProductSuccess (Invoke-ProductApi PUT '/mall4cloud_product/admin/spu' $update) 'HTTP product update with replacement READY image'
    $journal.version = $updated.version
    $journal.phase = 'UPDATED'
    Save-ProductFixture
    if ([int]$updated.version -ne ([int]$product.version + 1)) { throw 'Product update did not advance its version exactly once.' }
    Write-Output "PASS product update replaced the image under optimistic version control; spuId=$($updated.spuId), version=$($updated.version)."

    Assert-FileReferenceConflict $ReplacementFileId
    $journal.phase = 'VERIFIED_RETAINED'
    Save-ProductFixture
    Write-Output "PRODUCT FIXTURE retained for post-transaction verification and API cleanup; spuId=$($product.spuId), releasedCandidateFileId=$FileId, activeFileId=$ReplacementFileId."
    Write-Output 'The coordinator must verify the product transaction is terminal and its undo log is clear before testing FILE-004 on the replaced image; UNKNOWN transactions must retain both files.'
} finally {
    if ($script:token) {
        try { [void](Invoke-ProductApi POST '/mall4cloud_auth/login_out') }
        catch { Write-Warning 'Synthetic product verification session could not be revoked.' }
        finally { $script:token = '' }
    }
}
