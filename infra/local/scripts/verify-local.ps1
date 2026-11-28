. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

$gateway = 'http://127.0.0.1:8000'
function Invoke-MorrowApi {
    param([string] $Method, [string] $Path, [object] $Body, [string] $Token)
    $headers = @{ locale = 'zh_CN' }
    if ($Token) { $headers.Authorization = $Token }
    $invoke = @{ Method = $Method; Uri = "$gateway$Path"; Headers = $headers; TimeoutSec = 30 }
    if ($Token -and (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    if ($null -ne $Body) { $invoke.ContentType = 'application/json'; $invoke.Body = ConvertTo-Json -InputObject $Body -Depth 20 -Compress }
    return Invoke-RestMethod @invoke
}
function Assert-MorrowSuccess {
    param([object] $Response, [string] $Label)
    if ([string]$Response.code -ne '00000') { throw "$Label failed: $($Response.msg) (code $($Response.code))." }
    return $Response.data
}
function Get-SearchData {
    param([string] $Query)
    $response = Invoke-MorrowApi -Method GET -Path "/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=20&$Query" -Body $null -Token ''
    return Assert-MorrowSuccess $response "API-01 search $Query"
}
function Wait-SearchTotal {
    param([string] $Query, [long] $Expected, [bool] $ShouldExist = $true)
    $until = [DateTime]::UtcNow.AddSeconds(180)
    do {
        $data = Get-SearchData $Query
        $valid = if ($ShouldExist) { [long]$data.total -eq $Expected } else { [long]$data.total -ne $Expected }
        if ($valid) { return $data }
        Start-Sleep -Seconds 3
    } while ([DateTime]::UtcNow -lt $until)
    throw "Search sync did not reach expected state for '$Query'; last total was $($data.total)."
}
function Get-CartItems {
    param([object] $CartData)
    $items = @()
    foreach ($shop in @($CartData.shopCarts)) { $items += @($shop.shopCartItem) }
    return $items
}

$demoSpu = [string]$env:MORROW_DEMO_SPU_ID
$demoSku = [string]$env:MORROW_DEMO_SKU_ID
$secondaryA = '9910000001102'
$secondaryB = '9910000001105'
$tertiaryA = '9910000001103'
$primary = '9910000001101'

# API-01 hierarchy, sibling isolation, off-shelf filtering, amount, stock, sort, and pagination.
$primaryResults = Wait-SearchTotal "primaryCategoryId=$primary" 3
$secondaryResults = Wait-SearchTotal "secondaryCategoryId=$secondaryA" 2
$siblingResults = Wait-SearchTotal "secondaryCategoryId=$secondaryB" 1
$tertiaryResults = Wait-SearchTotal "categoryId=$tertiaryA" 1
if (@($secondaryResults.list[0].spus | Where-Object { [string]$_.spuId -eq '9910000000115' }).Count -ne 0) { throw 'Sibling category product leaked into the secondary category result.' }
$demoSearchProduct = @($secondaryResults.list[0].spus | Where-Object { [string]$_.spuId -eq $demoSpu }) | Select-Object -First 1
if ([string]$demoSearchProduct.spuName -ne 'Java数据库基础课程') { throw 'Search index did not return the expected UTF-8 demo product name.' }
$priceResults = Get-SearchData 'minPrice=19900&maxPrice=19900&hasStock=1'
if ([long]$priceResults.total -ne 1) { throw 'Exact-cent price and in-stock filter returned an unexpected total.' }
$zeroStockResults = Get-SearchData 'minPrice=15900&maxPrice=15900&hasStock=0'
if ([long]$zeroStockResults.total -ne 1) { throw 'Zero-stock filter returned an unexpected total.' }
foreach ($sort in 1..5) {
    $sortCheck = Get-SearchData "secondaryCategoryId=$secondaryA&sort=$sort"
    if ([long]$sortCheck.total -ne 2) { throw "Sort option $sort changed the filtered result count." }
}
$sortResults = Get-SearchData "secondaryCategoryId=$secondaryA&sort=5"
$sortedPrices = @($sortResults.list[0].spus | ForEach-Object { [long]$_.priceFee })
if ($sortedPrices.Count -lt 2 -or $sortedPrices[0] -gt $sortedPrices[-1]) { throw 'Ascending price sort did not preserve the requested ordering.' }
$reversePrices = @(Get-SearchData "secondaryCategoryId=$secondaryA&sort=4" | ForEach-Object { $_.list[0].spus | ForEach-Object { [long]$_.priceFee } })
if ($reversePrices.Count -lt 2 -or $reversePrices[0] -lt $reversePrices[-1]) { throw 'Descending price sort did not preserve the requested ordering.' }
$pageResults = Invoke-MorrowApi -Method GET -Path "/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=1&primaryCategoryId=$primary" -Body $null -Token '' | ForEach-Object { Assert-MorrowSuccess $_ 'API-01 pagination' }
if (@($pageResults.list[0].spus).Count -ne 1 -or [long]$pageResults.total -ne 3 -or [long]$pageResults.pages -ne 3) { throw 'API-01 pagination response is inconsistent.' }
Write-Output 'PASS API-01: primary 3, secondary 2, sibling 1, tertiary 1; off-shelf excluded; integer-cent price, in/zero stock, sort 1–5, and pagination verified.'

$categories = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/ua/category/shop_category_list?shopId=0' $null '') 'API-02'
$platformPrimary = @($categories | Where-Object { [string]$_.categoryId -eq $primary }) | Select-Object -First 1
$platformSecondary = @($platformPrimary.categories | Where-Object { [string]$_.categoryId -eq $secondaryA }) | Select-Object -First 1
if (-not $platformSecondary -or [string]$platformSecondary.name -ne '软件开发') { throw 'API-02 did not expose the expected UTF-8 secondary category under its platform parent.' }
Write-Output 'PASS API-02: three-level platform category data is visible through the gateway.'

$hot = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_multishop/ua/app/hot_search/list?shopId=0' $null '') 'API-03'
if (@($hot | Where-Object { $_.content -eq 'Java数据库基础课程' }).Count -ne 1) { throw 'API-03 demo hot search was not returned.' }
Write-Output 'PASS API-03: demo hot search is visible through the gateway.'

$banners = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_multishop/ua/index_img/list?shopId=0' $null '') 'API-04'
if (@($banners | Where-Object { [string]$_.spuId -eq $demoSpu }).Count -ne 1) { throw 'API-04 did not return the associated demo banner.' }
Write-Output 'PASS API-04: demo index image and associated SPU are visible through the gateway.'

$product = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_product/ua/spu/prod_info?spuId=$demoSpu" $null '') 'API-05'
if ([string]$product.spuId -ne $demoSpu -or [string]$product.name -ne 'Java数据库基础课程' -or @($product.skus | Where-Object { [string]$_.skuId -eq $demoSku }).Count -ne 1) { throw 'API-05 demo product name or SKU fields are incomplete.' }
Write-Output 'PASS API-05: product detail is read from the running backend and MySQL.'

$shopPage = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_search/ua/search/page?pageNum=1&pageSize=20&shopId=$($env:MORROW_DEMO_SHOP_ID)" $null '') 'merchant category aggregation'
if (@($shopPage.list[0].categorys | Where-Object { [string]$_.categoryId -eq '9910000001202' }).Count -ne 1) { throw 'Merchant search aggregation used the platform category field instead of the merchant taxonomy.' }
Write-Output 'PASS merchant taxonomy: ES aggregation uses shopSecondaryCategoryId independently of platform categories.'

$login = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_DEMO_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'API-06 consumer phone login'
$token = [string]$login.accessToken
if (-not $token) { throw 'API-06 did not return an access token for the phone account.' }
Write-Output 'PASS API-06: synthetic consumer phone login returned an access token.'

$cartResponse = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08'
$prior = @(Get-CartItems $cartResponse | Where-Object { [string]$_.skuId -eq $demoSku })
if ($prior.Count -gt 0) {
    $oldIds = @($prior | ForEach-Object { [long]$_.cartItemId })
    Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]$oldIds) $token | Out-Null
}
$change = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 1 } $token) 'API-09'
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after add'
$added = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku })
if ($added.Count -ne 1 -or [int]$added[0].count -ne 1) { throw 'API-09 add was not reflected in API-08.' }
$cartItemId = [long]$added[0].cartItemId
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/check_items' @(@{ shopCartItemId = $cartItemId; isChecked = 0 }) $token) 'API-10' | Out-Null
$checkedCart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after check'
$checkedItem = @(Get-CartItems $checkedCart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
if ([int]$checkedItem.isChecked -ne 0) { throw 'API-10 selection change did not persist.' }
Assert-MorrowSuccess (Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]@($cartItemId)) $token) 'API-11' | Out-Null
Write-Output 'PASS API-08 to API-11: cart read, increment, checked-state write, and delete were verified.'

# Use the synthetic merchant's existing upstream status action to prove MySQL binlog -> Canal -> RocketMQ -> search -> ES.
$sellerLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = 'morrow_demo_shop'; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 1 } '') 'seller login'
$sellerToken = [string]$sellerLogin.accessToken
$offShelf = Assert-MorrowSuccess (Invoke-MorrowApi PUT '/mall4cloud_product/admin/spu/prod_status' @{ spuId = [long]$demoSpu; status = 0 } $sellerToken) 'seller off-shelf action'
$offShelf | Out-Null
$afterOffShelf = Wait-SearchTotal "categoryId=$tertiaryA" 0
Invoke-MorrowApi -Method PUT -Path '/mall4cloud_product/admin/spu/prod_status' -Body @{ spuId = [long]$demoSpu; status = 1 } -Token $sellerToken | Out-Null
$restored = Wait-SearchTotal "categoryId=$tertiaryA" 1
if (@($restored.list[0].spus | Where-Object { [string]$_.spuId -eq $demoSpu }).Count -ne 1) { throw 'Re-enabled seller product did not return to the consumer search index.' }
Write-Output 'PASS sync path: merchant off-shelf/re-enable writes MySQL; Canal/RocketMQ updates ES; consumer search reflects both transitions.'

Invoke-MorrowApi -Method POST -Path '/mall4cloud_auth/login_out' -Body $null -Token $token | Out-Null
Write-Output 'PASS API-07: authenticated logout was called.'
