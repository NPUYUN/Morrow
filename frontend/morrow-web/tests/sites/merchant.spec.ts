import { expect, test } from '@playwright/test'
import { readFile } from 'node:fs/promises'

const tokenKey = 'morrow.merchant.accessToken'
const time = '2026-11-30T01:00:00Z'

function envelope(data: unknown, code = '00000', msg = 'ok') {
  return { code, data, msg, requestId: 'REQ_merchant_fixture', serverTime: time }
}

function permissions(values: string[]) {
  return envelope({
    sysType: 1,
    tenantId: '2001',
    employeeId: '1001',
    roleIds: [],
    menus: [],
    permissions: values,
    permissionVersion: 3,
  })
}

function product(name = '测试商品') {
  return {
    spuId: '1001',
    shopId: '2001',
    shopName: '本店',
    name,
    categoryId: '3001',
    priceFee: 12900,
    marketPriceFee: 15900,
    mainImgUrl: 'https://example.test/product.png',
    hasStock: true,
    totalStock: 10,
    saleNum: 4,
    saleStatus: 'OFF_SHELF',
    reviewStatus: 'APPROVED',
    reviewReason: null,
    version: 2,
    updatedAt: time,
    skus: [{ skuId: '4001', skuName: '标准款', stock: 10, actualStock: 12, reservedStock: 2 }],
  }
}

function productPage(
  value: unknown = {
    spuId: 1001,
    shopId: 2001,
    shopName: '本店',
    name: '测试商品',
    categoryId: 3001,
    priceFee: 12900,
    marketPriceFee: 15900,
    mainImgUrl: 'https://example.test/product.png',
    status: 1,
    reviewStatus: 'APPROVED',
    reviewReason: null,
    version: 2,
    totalStock: 12,
    saleNum: 4,
    updateTime: 1793408400000,
  },
) {
  return { list: [value], total: 1, pages: 1, pageNum: 1, pageSize: 20 }
}

function inventory(version = 3, actualStock = 12) {
  return {
    skuId: '4001',
    spuId: '1001',
    name: '测试商品',
    skuName: '标准款',
    actualStock,
    reservedStock: 2,
    availableStock: actualStock - 2,
    version,
  }
}

function inventoryPage(row = inventory()) {
  return { list: [row], total: 1, pages: 1, pageNum: 1, pageSize: 20 }
}

function orderItem() {
  return {
    orderItemId: '6001',
    spuId: '1001',
    skuId: '4001',
    spuName: '测试商品',
    skuName: '标准款',
    pic: 'https://example.test/item.png',
    count: 1,
    price: 12900,
    spuTotalAmount: 12900,
    afterSaleEligible: false,
    refundableFee: null,
    refundableQuantity: null,
    afterSaleUnavailableReason: '售后台账尚未接入',
  }
}

function orderDetail(status: 2 | 3 = 2) {
  return {
    orderId: '5001',
    paymentGroupId: '7001',
    shopId: '2001',
    shopName: '本店',
    recipientName: '林同学',
    recipientPhone: '13800000000',
    status,
    actualTotal: null,
    actualTotalUnavailableReason: '历史订单缺少可核验的实付分摊快照',
    paymentUnavailableReason: '当前支付组已关闭或被替换，不能继续付款',
    total: 12900,
    payableFee: null,
    totalNum: 1,
    createTime: time,
    orderItems: [orderItem()],
    version: status === 2 ? 5 : 6,
    availableActions: status === 2 ? ['SHIP'] : ['VIEW_LOGISTICS'],
    orderAddr: {
      addrId: 7001,
      consignee: '林同学',
      mobile: '13800000000',
      provinceId: 320000,
      cityId: 320100,
      areaId: 320106,
      province: '江苏省',
      city: '南京市',
      area: '鼓楼区',
      addr: '测试路 1 号',
    },
    payTime: time,
    deliveryTime: status === 2 ? null : '2026-11-30T01:05:00Z',
    finallyTime: null,
    cancelTime: null,
    logistics:
      status === 2
        ? {
            carrierCode: null,
            carrierName: null,
            trackingNumber: null,
            mode: null,
            status: 'UNAVAILABLE',
            updatedAt: null,
            unavailableReason: '尚无物流发货记录',
            events: [],
          }
        : {
            carrierCode: 'YTO',
            carrierName: '圆通速递',
            trackingNumber: 'TEST20261130001',
            mode: 'MANUAL',
            status: 'CREATED',
            updatedAt: '2026-11-30T01:05:00Z',
            unavailableReason: '承运商轨迹查询尚未接入',
            events: [],
          },
    unavailableReasons: { fees: '订单表没有费用分项快照' },
  }
}

async function asMerchant(page: import('@playwright/test').Page) {
  await page.addInitScript((key) => {
    if (!sessionStorage.getItem(key)) sessionStorage.setItem(key, 'merchant-fixture-token')
  }, tokenKey)
  await page.route('**/api/mall4cloud_order/m/messages/unread-count**', (route) =>
    route.fulfill({ json: envelope({ orders: 0, aftersales: 0, total: 0 }) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/5001/internal-note', (route) => {
    if (route.request().method() !== 'GET') return route.fallback()
    return route.fulfill({
      json: envelope({ orderId: '5001', note: '', version: 0, updatedAt: null }),
    })
  })
}

test('merchant production route allowlist opens ready commerce and management pages only', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({
      json: permissions([
        'product:read',
        'inventory:read',
        'order:read',
        'aftersale:read',
        'shop:read',
        'review:read',
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) =>
    route.fulfill({ json: envelope(productPage()) }),
  )
  await page.route('**/api/mall4cloud_product/m/inventory/page**', (route) =>
    route.fulfill({ json: envelope(inventoryPage()) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/page**', (route) =>
    route.fulfill({
      json: envelope({
        list: [
          {
            orderId: '5001',
            paymentGroupId: null,
            shopId: '2001',
            shopName: '本店',
            status: 2,
            actualTotal: null,
            actualTotalUnavailableReason: '订单尚未支付',
            paymentUnavailableReason: '支付期限已过，不能继续付款',
            total: 12900,
            payableFee: null,
            totalNum: 1,
            createTime: time,
            orderItems: [orderItem()],
            version: 5,
            availableActions: [],
          },
        ],
        total: 1,
        pages: 1,
        pageNum: 1,
        pageSize: 20,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_order/m/aftersales/page**', (route) =>
    route.fulfill({ json: envelope({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 }) }),
  )
  await page.route('**/api/mall4cloud_multishop/m/return-address', (route) =>
    route.fulfill({ json: envelope(null) }),
  )
  await page.route('**/api/mall4cloud_user/area/list_by_pid**', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  await page.route('**/api/mall4cloud_product/m/reviews/page**', (route) =>
    route.fulfill({ json: envelope({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 }) }),
  )

  // The read-only merchant may open the form but has no editor reference-data grants.
  const editorOptions = [
    '/api/mall4cloud_user/m/member-levels',
    '/api/mall4cloud_product/admin/category/platform_categories',
    '/api/mall4cloud_product/admin/category/shop_categories',
  ]
  const optionReads: string[] = []
  for (const path of editorOptions) {
    await page.route(path, (route) => {
      expect(route.request().method()).toBe('GET')
      expect(route.request().headers().authorization).toBe('merchant-fixture-token')
      optionReads.push(path)
      return route.fulfill({ status: 403, json: envelope(null, 'FORBIDDEN', '没有读取权限。') })
    })
  }

  await page.goto('/products')
  await expect(page.getByRole('heading', { name: '商品管理' })).toBeVisible()
  await expect(page.getByRole('link', { name: /测试商品/ })).toBeVisible()
  await page.goto('/inventory')
  await expect(page.getByRole('heading', { name: '库存管理' })).toBeVisible()
  await page.goto('/orders')
  await expect(page.getByRole('heading', { name: '订单管理' })).toBeVisible()
  await expect(page.locator('td[data-label="金额"]')).toHaveText('实付金额暂不可用')
  await expect(page.locator('td[data-label="商品摘要"]')).toContainText(/成交单价\s*[^\d]*129\.00/)

  await page.goto('/aftersales')
  await expect(page.getByRole('heading', { name: '售后管理' })).toBeVisible()
  await expect(page.getByText('暂无售后记录。')).toBeVisible()
  await page.goto('/reviews')
  await expect(page.getByRole('heading', { name: '买家评价', exact: true })).toBeVisible()
  await expect(page.getByText('暂无已公开评价。')).toBeVisible()
  expect(optionReads).toEqual([])
  await page.goto('/products/new')
  await expect(page.getByRole('heading', { name: '新增商品', exact: true })).toBeVisible()
  await expect.poll(() => optionReads.slice().sort()).toEqual(editorOptions.slice().sort())
  await expect(page.getByText('部分分类未加载，请检查店铺分类和平台分类的读取权限。')).toBeVisible()
  await expect(page.getByText('当前账号没有编辑商品的权限。')).toBeVisible()
  await expect(page.getByRole('button', { name: '保存草稿' })).toBeDisabled()
})

test('merchant order list filters recipient privately, applies Beijing date shortcuts and opens the matching ship form', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('https://example.test/**', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'image/svg+xml',
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1" viewBox="0 0 1 1"><rect width="1" height="1" fill="#ddd"/></svg>',
    }),
  )
  const queries: URL[] = []
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read', 'order:ship']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/page**', (route) => {
    queries.push(new URL(route.request().url()))
    return route.fulfill({
      json: envelope({
        list: [orderDetail(2)],
        total: 1,
        pages: 1,
        pageNum: Number(new URL(route.request().url()).searchParams.get('pageNum') || 1),
        pageSize: Number(new URL(route.request().url()).searchParams.get('pageSize') || 20),
      }),
    })
  })
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope(orderDetail(2)) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({
      json: envelope([
        {
          carrierCode: 'YTO',
          name: '圆通速递',
          trackingPattern: '^[A-Z0-9]{8,40}$',
          enabled: true,
        },
      ]),
    }),
  )

  await page.goto('/orders')
  await expect(page.getByText('林同学', { exact: true })).toBeVisible()
  await expect(page.getByText('13800000000', { exact: true })).toBeVisible()
  await expect(page.getByText(/数量 1 · 成交单价/)).toBeVisible()
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出当前页' }).click()
  const csv = await readFile(await (await download).path(), 'utf8')
  expect(csv).toContain('5001')
  expect(csv).toContain('实付不可用')
  expect(csv).not.toMatch(/林同学|13800000000|129\.00/)
  await expect(page.locator('.merchant-order-item img')).toHaveAttribute(
    'src',
    'https://example.test/item.png',
  )
  await expect(page.locator('.merchant-order-item img')).toHaveJSProperty('complete', true)
  await expect(page.locator('.merchant-order-item img')).toHaveJSProperty('naturalWidth', 1)
  await page.getByLabel('收件人姓名').fill('林同学')
  await page.getByLabel('收件人手机号').fill('13800000000')

  const checkRange = async (label: string, expectedDays: number) => {
    const before = queries.length
    await page.getByRole('button', { name: label, exact: true }).click()
    await expect.poll(() => queries.length).toBeGreaterThan(before)
    const url = queries.at(-1)!
    expect(url.searchParams.get('recipientName')).toBe('林同学')
    expect(url.searchParams.get('recipientPhone')).toBe('13800000000')
    const start = Date.parse(url.searchParams.get('startsAt') || '')
    const end = Date.parse(url.searchParams.get('endsAt') || '')
    expect(Number.isFinite(start) && Number.isFinite(end)).toBe(true)
    expect(end - start + 1).toBe(expectedDays * 24 * 60 * 60 * 1000)
    expect(url.searchParams.get('startsAt')).toMatch(/T16:00:00\.000Z$/)
    expect(url.searchParams.get('endsAt')).toMatch(/T15:59:59\.999Z$/)
    expect(new URL(page.url()).searchParams.has('recipientName')).toBe(false)
    expect(new URL(page.url()).searchParams.has('recipientPhone')).toBe(false)
  }
  await checkRange('今日', 1)
  await checkRange('昨日', 1)
  await checkRange('近7天', 7)
  await checkRange('近30天', 30)

  const beforeReset = queries.length
  await page.getByRole('button', { name: '重置', exact: true }).click()
  await expect.poll(() => queries.length).toBeGreaterThan(beforeReset)
  const resetQuery = queries.at(-1)!.searchParams
  expect(resetQuery.has('recipientName')).toBe(false)
  expect(resetQuery.has('recipientPhone')).toBe(false)
  expect(resetQuery.has('startsAt')).toBe(false)
  expect(resetQuery.has('endsAt')).toBe(false)
  await page.getByRole('link', { name: '发货', exact: true }).click()
  await expect(page).toHaveURL(/\/orders\/5001\?action=ship/)
  const tracking = page.getByLabel('运单号')
  await expect(tracking).toBeVisible()
  await expect.poll(() => tracking.evaluate((input) => document.activeElement === input)).toBe(true)
})

test('merchant order list hides the direct ship action without order:ship permission', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [orderDetail(2)], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.goto('/orders')
  await expect(page.getByRole('link', { name: '查看详情', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '发货', exact: true })).toHaveCount(0)
})

test('product list sends accepted SpuPageSearchDTO filters and does not guess sellable stock', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  const queries: URL[] = []
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) => {
    queries.push(new URL(route.request().url()))
    return route.fulfill({ json: envelope(productPage()) })
  })
  await page.goto('/products')
  await expect(page.getByText('可售库存请查看详情')).toBeVisible()
  await expect(page.getByText(/当前服务端列表没有审核状态筛选字段/)).toBeVisible()
  await page.getByLabel('关键词').fill('1001')
  await page.getByLabel('销售和库存').selectOption('SOLD_OUT')
  await page.getByRole('button', { name: '查询' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('spuStatus')).toBe('2')
  expect(queries.at(-1)?.searchParams.get('spuId')).toBe('1001')
  expect(queries.at(-1)?.searchParams.has('keyword')).toBe(false)

  await page.getByLabel('关键词').fill('新课程')
  await page.getByLabel('销售和库存').selectOption('')
  await page.getByRole('button', { name: '查询' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('name')).toBe('新课程')
  expect(queries.at(-1)?.searchParams.has('spuId')).toBe(false)
})

test('unknown product status is recovered by reading the same product, never replaying the write', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let currentProduct = product()
  let statusWrites = 0
  let sentBody: unknown
  let sentKey = ''
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read', 'product:publish']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({ json: envelope(currentProduct) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/prod_status', async (route) => {
    statusWrites++
    sentBody = route.request().postDataJSON()
    sentKey = route.request().headers()['idempotency-key'] || ''
    currentProduct = { ...currentProduct, saleStatus: 'ON_SALE', version: 3 }
    await route.fulfill({
      status: 503,
      json: {
        ...envelope(null, 'SERVICE_UNAVAILABLE', '商品状态结果待核验'),
        details: { retryable: true, operationState: 'UNKNOWN' },
      },
    })
  })

  await page.goto('/products/1001')
  await page.getByLabel('操作原因').fill('资料已核对')
  await page.getByRole('button', { name: '上架商品' }).click()
  await expect(page.getByRole('alert')).toContainText('不会自动重发')
  expect(statusWrites).toBe(1)
  expect(sentBody).toEqual({ spuId: '1001', version: 2, status: 1, reason: '资料已核对' })
  expect(sentKey).toMatch(/^[A-Za-z0-9_-]{16,128}$/)

  await page.reload()
  await page.getByRole('button', { name: '恢复本次操作' }).click()
  await expect(page.locator('.inline-notice')).toContainText('服务器当前版本已反映该上下架目标')
  expect(statusWrites).toBe(1)
  expect(currentProduct.version).toBe(3)
  expect(
    await page.evaluate(() =>
      sessionStorage.getItem('morrow.merchant.merchantWrite.product-status.1001'),
    ),
  ).toBeNull()
})

test('switching merchant accounts does not restore or replay the previous account intent', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let statusWrites = 0
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read', 'product:publish']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({ json: envelope(product()) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/prod_status', (route) => {
    statusWrites++
    return route.fulfill({
      status: 503,
      json: {
        ...envelope(null, 'SERVICE_UNAVAILABLE', '商品状态结果待核验'),
        details: { retryable: true, operationState: 'UNKNOWN' },
      },
    })
  })

  await page.goto('/products/1001')
  await page.getByLabel('操作原因').fill('本账号发起')
  await page.getByRole('button', { name: '上架商品' }).click()
  await expect(page.getByRole('alert')).toContainText('不会自动重发')
  expect(statusWrites).toBe(1)

  await page.evaluate((key) => sessionStorage.setItem(key, 'second-merchant-token'), tokenKey)
  await page.reload()
  await expect(page.getByRole('heading', { name: '测试商品' })).toBeVisible()
  await expect(page.getByRole('button', { name: '恢复本次操作' })).toHaveCount(0)
  expect(statusWrites).toBe(1)
  expect(await page.evaluate((key) => sessionStorage.getItem(key), tokenKey)).toBe(
    'second-merchant-token',
  )
})

test('inventory rejects invalid form, recovers UNKNOWN with the same request, and preserves reservation', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let currentInventory = inventory()
  const attempts: Array<{ body: unknown; key: string; authorization: string }> = []
  let posts = 0
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['inventory:read', 'inventory:adjust']) }),
  )
  await page.route('**/api/mall4cloud_product/m/inventory/page**', (route) =>
    route.fulfill({ json: envelope(inventoryPage(currentInventory)) }),
  )
  await page.route('**/api/mall4cloud_product/m/inventory/adjustments', async (route) => {
    posts++
    attempts.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
      authorization: route.request().headers().authorization,
    })
    if (posts === 1) {
      await route.fulfill({
        status: 503,
        json: {
          ...envelope(null, 'SERVICE_UNAVAILABLE', '操作结果待查询'),
          details: { retryable: true, operationState: 'UNKNOWN' },
        },
      })
    } else {
      currentInventory = inventory(4, 17)
      await route.fulfill({ json: envelope(currentInventory) })
    }
  })

  await page.goto('/inventory')
  await expect(page.getByRole('heading', { name: '库存管理' })).toBeVisible()
  await page.getByRole('button', { name: '补库存' }).click()
  await page.getByRole('button', { name: '确认补货' }).click()
  await expect(page.getByRole('alert')).toContainText('正整数')
  expect(posts).toBe(0)
  await page.getByLabel('补货数量').fill('5')
  await page.getByLabel('补货原因').fill('新批次到货')
  await page.getByRole('button', { name: '确认补货' }).click()
  await expect(page.getByRole('alert')).toContainText('同一请求恢复')
  expect(posts).toBe(1)
  const storedKey = await page.evaluate(() =>
    sessionStorage.getItem('morrow.merchant.merchantWrite.inventory-replenish.4001'),
  )
  expect(storedKey).not.toBeNull()
  await expect(page.getByRole('button', { name: '确认补货', exact: true })).toBeDisabled()
  await expect(page.getByRole('button', { name: '恢复本次补货', exact: true })).toBeVisible()
  // Even a dispatched handler cannot replace the unresolved operation with a new key.
  await page.getByRole('button', { name: '确认补货', exact: true }).dispatchEvent('click')
  expect(posts).toBe(1)
  expect(
    await page.evaluate(() =>
      sessionStorage.getItem('morrow.merchant.merchantWrite.inventory-replenish.4001'),
    ),
  ).toBe(storedKey)

  await page.reload()
  await expect(page.getByRole('button', { name: '恢复上次操作' })).toBeVisible()
  await page.getByRole('button', { name: '恢复上次操作' }).click()
  await expect(page.locator('.inline-notice')).toContainText('补充 5 件')
  expect(posts).toBe(2)
  expect(attempts[1]).toEqual(attempts[0])
  expect(attempts[0].body).toEqual({
    skuId: '4001',
    delta: 5,
    kind: 'REPLENISH',
    reason: '新批次到货',
    version: 3,
  })
  expect(currentInventory.reservedStock).toBe(2)
  expect(currentInventory.actualStock).toBe(17)
  expect(currentInventory.availableStock).toBe(15)
  expect(
    await page.evaluate(() =>
      sessionStorage.getItem('morrow.merchant.merchantWrite.inventory-replenish.4001'),
    ),
  ).toBeNull()
})

test('an old merchant write 401 cannot sign out a newly logged in account', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/**', (route) => route.fulfill({ json: envelope(null) }))
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read', 'product:publish']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({
      json: envelope(
        product(
          route.request().headers().authorization === 'merchant-b-token' ? 'B账号商品' : '测试商品',
        ),
      ),
    }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) =>
    route.fulfill({ json: envelope(productPage()) }),
  )
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({
      json: envelope({ accessToken: 'merchant-b-token', expiresIn: 1800, sysType: 1 }),
    }),
  )
  let releaseOld!: () => void
  const oldMayFinish = new Promise<void>((resolve) => (releaseOld = resolve))
  let oldFinished!: () => void
  const oldHasFinished = new Promise<void>((resolve) => (oldFinished = resolve))
  let writes = 0
  await page.route('**/api/mall4cloud_product/admin/spu/prod_status', async (route) => {
    writes++
    expect(route.request().headers().authorization).toBe('merchant-fixture-token')
    await oldMayFinish
    await route.fulfill({ status: 401, json: envelope(null, 'A00004', '旧账号登录已过期') })
    oldFinished()
  })

  await page.goto('/products/1001')
  await page.getByLabel('操作原因').fill('A账号发起')
  await page.getByRole('button', { name: '上架商品', exact: true }).click()
  await expect.poll(() => writes).toBe(1)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '商家登录', exact: true })).toBeVisible()
  await page.getByLabel('登录账号', { exact: true }).fill('merchant-b')
  await page.getByLabel('密码', { exact: true }).fill('Example_123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await page.getByLabel('管理导航').getByRole('link', { name: '商品管理', exact: true }).click()
  await page.getByRole('link', { name: '查看', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'B账号商品', exact: true })).toBeVisible()
  await page.evaluate(() =>
    sessionStorage.setItem('morrow.merchant.checkout.pendingSubmission', 'b-owned-intent'),
  )

  const expiredResponse = page.waitForResponse(
    (response) => response.url().endsWith('/spu/prod_status') && response.status() === 401,
  )
  releaseOld()
  await oldHasFinished
  await (await expiredResponse).finished()
  await page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  )
  await expect(page.getByRole('button', { name: '上架商品', exact: true })).toBeEnabled()
  await expect(page.getByRole('heading', { name: 'B账号商品', exact: true })).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), tokenKey)).toBe(
    'merchant-b-token',
  )
  expect(
    await page.evaluate(() => sessionStorage.getItem('morrow.merchant.checkout.pendingSubmission')),
  ).toBe('b-owned-intent')
  expect(writes).toBe(1)
})

test('inventory version conflict refreshes current stock without replaying old replenishment', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let listRequests = 0
  let posts = 0
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['inventory:read', 'inventory:adjust']) }),
  )
  await page.route('**/api/mall4cloud_product/m/inventory/page**', (route) => {
    listRequests++
    return route.fulfill({
      json: envelope(inventoryPage(listRequests === 1 ? inventory(3) : inventory(4, 14))),
    })
  })
  await page.route('**/api/mall4cloud_product/m/inventory/adjustments', (route) => {
    posts++
    return route.fulfill({
      status: 409,
      json: {
        ...envelope(null, 'VERSION_CONFLICT', '库存版本已变化'),
        details: { retryable: false, operationState: 'REJECTED' },
      },
    })
  })
  await page.goto('/inventory')
  await page.getByRole('button', { name: '补库存' }).click()
  await page.getByLabel('补货数量').fill('3')
  await page.getByLabel('补货原因').fill('到货')
  await page.getByRole('button', { name: '确认补货' }).click()
  await expect(page.getByRole('alert')).toContainText('不会自动重试旧版本')
  await page.getByRole('button', { name: '取消' }).click()
  await expect(page.getByText('4', { exact: true }).last()).toBeVisible()
  expect(posts).toBe(1)
  expect(listRequests).toBeGreaterThanOrEqual(2)
})

test('delivery UNKNOWN is recovered with the same idempotency key and full body', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let currentOrder = orderDetail(2)
  let deliveryCalls = 0
  const attempts: Array<{ body: unknown; key: string }> = []
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read', 'order:ship']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope(currentOrder) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({
      json: envelope([
        {
          carrierCode: 'YTO',
          name: '圆通速递',
          trackingPattern: '^[A-Z0-9]{8,40}$',
          enabled: true,
        },
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_order/m/order/delivery', async (route) => {
    deliveryCalls++
    attempts.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    if (deliveryCalls === 1) {
      await route.fulfill({
        status: 503,
        json: {
          ...envelope(null, 'SERVICE_UNAVAILABLE', '发货结果待查询'),
          details: { retryable: true, operationState: 'UNKNOWN' },
        },
      })
    } else {
      currentOrder = orderDetail(3)
      await route.fulfill({ json: envelope(currentOrder) })
    }
  })

  await page.goto('/orders/5001')
  await expect(page.getByRole('heading', { name: '订单 5001' })).toBeVisible()
  await expect(page.getByText('实付金额暂不可用')).toBeVisible()
  await page.getByLabel('运单号').fill('TEST20261130001')
  const deliver = page.getByRole('button', { name: /确认发货|正在发货/ })
  await deliver.click()
  await expect(page.getByRole('alert')).toContainText('同一请求恢复')
  await page.reload()
  await expect(page.getByRole('button', { name: '恢复本次发货' })).toBeVisible()
  await page.getByRole('button', { name: '恢复本次发货' }).click()
  await expect.poll(() => deliveryCalls).toBe(2)
  await expect(page.getByText(/已更新为待收货/)).toBeVisible()
  expect(deliveryCalls).toBe(2)
  expect(attempts[1]).toEqual(attempts[0])
  expect(attempts[0].body).toEqual({
    orderId: '5001',
    carrierCode: 'YTO',
    trackingNumber: 'TEST20261130001',
    version: 5,
  })
})

test('rapid duplicate delivery clicks send one request and reconcile a definitive 409 without replay', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let currentOrder = orderDetail(2)
  let deliveryCalls = 0
  let releaseDelivery: (() => void) | undefined
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read', 'order:ship']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope(currentOrder) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({
      json: envelope([
        {
          carrierCode: 'YTO',
          name: '圆通速递',
          trackingPattern: '^[A-Z0-9]{8,40}$',
          enabled: true,
        },
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_order/m/order/delivery', async (route) => {
    deliveryCalls++
    currentOrder = orderDetail(3)
    await new Promise<void>((resolve) => (releaseDelivery = resolve))
    await route.fulfill({
      status: 409,
      json: {
        ...envelope(null, 'VERSION_CONFLICT', '订单状态已变化'),
        details: { retryable: false, operationState: 'REJECTED' },
      },
    })
  })

  await page.goto('/orders/5001')
  await page.getByLabel('运单号').fill('TEST20261130001')
  const deliver = page.getByRole('button', { name: /确认发货|正在发货/ })
  const firstClick = deliver.click()
  await expect.poll(() => deliveryCalls).toBe(1)
  await expect(deliver).toBeDisabled()
  releaseDelivery?.()
  await firstClick
  await expect(page.getByRole('alert')).toContainText('不会自动重复发货')
  await expect(page.getByText('待收货').first()).toBeVisible()
  expect(deliveryCalls).toBe(1)
  await expect(page.getByRole('button', { name: '确认发货' })).toHaveCount(0)
})

test('carrier format errors do not create a shipment request', async ({ page }, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let deliveryCalls = 0
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read', 'order:ship']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope(orderDetail(2)) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({
      json: envelope([
        { carrierCode: 'YTO', name: '圆通速递', trackingPattern: '^YT[0-9]{10}$', enabled: true },
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_order/m/order/delivery', (route) => {
    deliveryCalls++
    return route.fulfill({ json: envelope(orderDetail(3)) })
  })

  await page.goto('/orders/5001')
  await page.getByLabel('运单号').fill('INVALID12345')
  await page.getByRole('button', { name: '确认发货' }).click()
  await expect(page.getByRole('alert')).toContainText('不符合承运商提供的格式提示')
  expect(deliveryCalls).toBe(0)
})

test('empty product results remain usable and fit phone widths', async ({ page }, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) =>
    route.fulfill({ json: envelope({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 }) }),
  )
  await page.goto('/products')
  await expect(page.locator('.empty-state')).toContainText('暂无符合条件的商品')
  await expect(page.getByRole('button', { name: '导出当前页' })).toBeEnabled()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), tokenKey)).toBe(
    'merchant-fixture-token',
  )

  for (const width of [320, 390, 1440]) {
    await page.setViewportSize({ width, height: 850 })
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
      `document should not overflow horizontally at ${width}px`,
    ).toBe(true)
  }
})

test('long product text wraps without horizontal overflow at phone and desktop widths', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  const longName = '超长课程商品名称'.repeat(16)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({
      json: envelope({
        ...product(longName),
        reviewStatus: 'REJECTED',
        reviewReason: '审核说明与修订要求'.repeat(80),
      }),
    }),
  )

  await page.goto('/products/1001')
  await expect(page.getByText(/审核说明：/)).toBeVisible()
  for (const width of [320, 390, 1440]) {
    await page.setViewportSize({ width, height: 850 })
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
      `document should not overflow horizontally at ${width}px`,
    ).toBe(true)
  }
})

test('missing product read permission hides response data and keeps merchant session', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions([]) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) =>
    route.fulfill({ json: envelope(productPage()) }),
  )
  await page.goto('/products')
  await expect(page.getByRole('alert')).toContainText('当前商品页面的读取权限')
  await expect(page.getByRole('link', { name: /测试商品/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '导出当前页' })).toBeDisabled()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), tokenKey)).toBe(
    'merchant-fixture-token',
  )
})

test('legacy product page permission alias is read only and scoped to the actual page permission', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:product:page']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', (route) =>
    route.fulfill({ json: envelope(productPage()) }),
  )
  await page.goto('/products')
  await expect(page.getByRole('link', { name: /测试商品/ })).toBeVisible()
  await expect(page.getByRole('button', { name: '导出当前页' })).toBeEnabled()
})

test('products from a different shop are hidden after trusted tenant scope loads', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read', 'product:publish']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/page**', async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 30))
    await route.fulfill({ json: envelope(productPage({ ...product(), shopId: '9001' })) })
  })
  await page.goto('/products')
  await expect(page.getByRole('alert')).toContainText('不属于当前店铺')
  await expect(page.getByRole('link', { name: /测试商品/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '导出当前页' })).toBeDisabled()
})

test('orders from a different shop are hidden after trusted tenant scope loads', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['order:read', 'order:ship']) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope({ ...orderDetail(2), shopId: '9001' }) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  await page.goto('/orders/5001')
  await expect(page.getByRole('alert')).toContainText('不属于当前店铺')
  await expect(page.getByText('13800000000')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '确认发货' })).toHaveCount(0)
})

test('a product permission 403 keeps the session and blocks the write action', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(['product:read', 'product:publish']) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({ json: envelope(product()) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/prod_status', (route) =>
    route.fulfill({
      status: 403,
      json: envelope(null, 'FORBIDDEN', '当前店铺无权操作'),
    }),
  )
  await page.goto('/products/1001')
  await expect(page.getByRole('heading', { name: '测试商品' })).toBeVisible()
  await page.getByLabel('操作原因').fill('恢复上架')
  await page.getByRole('button', { name: '上架商品' }).click()
  await expect(page.getByRole('alert')).toContainText('当前店铺无权操作')
  expect(await page.evaluate((key) => sessionStorage.getItem(key), tokenKey)).toBe(
    'merchant-fixture-token',
  )
})

test('permission revocation before status submission prevents the write', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let permissionReads = 0
  let statusWrites = 0
  let canPublish = true
  await page.route('**/api/mall4cloud_rbac/session', (route) => {
    permissionReads++
    return route.fulfill({
      json: permissions(canPublish ? ['product:read', 'product:publish'] : ['product:read']),
    })
  })
  await page.route('**/api/mall4cloud_product/admin/spu?*', (route) =>
    route.fulfill({ json: envelope(product()) }),
  )
  await page.route('**/api/mall4cloud_product/admin/spu/prod_status', (route) => {
    statusWrites++
    return route.fulfill({ json: envelope(product()) })
  })

  await page.goto('/products/1001')
  await page.getByLabel('操作原因').fill('提交前撤权')
  await expect(page.getByRole('button', { name: '上架商品' })).toBeEnabled()
  const readsBeforeWrite = permissionReads
  canPublish = false
  await page.getByRole('button', { name: '上架商品' }).click()
  await expect(page.getByRole('alert')).toContainText('没有商品上下架权限')
  expect(permissionReads).toBeGreaterThan(readsBeforeWrite)
  expect(statusWrites).toBe(0)
  await expect(page.getByRole('button', { name: '上架商品' })).toBeDisabled()
})

test('merchant order detail labels merchandise sum separately from order total', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  const paidDetail = {
    ...orderDetail(3),
    total: 25400,
    actualTotal: 25400,
    actualTotalUnavailableReason: null,
    orderItems: [
      { ...orderItem(), price: 19900, spuTotalAmount: 19900 },
      {
        ...orderItem(),
        orderItemId: '6002',
        skuId: '4002',
        spuName: '配套教材',
        price: 5000,
        spuTotalAmount: 5000,
      },
    ],
  }
  await page.route('**/mall4cloud_rbac/session**', (route) =>
    route.fulfill({ json: permissions(['order:read']) }),
  )
  await page.route('**/mall4cloud_order/m/messages/unread-count**', (route) =>
    route.fulfill({ json: envelope({ orders: 0, aftersales: 0, total: 0 }) }),
  )
  await page.route('**/mall4cloud_order/m/order/order_info/5001**', (route) =>
    route.fulfill({ json: envelope(paidDetail) }),
  )
  await page.route('**/mall4cloud_order/ua/logistics/carriers**', (route) =>
    route.fulfill({ json: envelope([]) }),
  )

  await page.goto('/orders/5001')
  await expect(page.getByRole('heading', { name: '订单 5001' })).toBeVisible()
  const facts = page.locator('.merchant-facts')
  await expect(facts).toContainText('商品金额')
  await expect(facts).toContainText('¥249.00')
  await expect(facts).toContainText('实付 ¥254.00')
})

test('order detail separates buyer messages, shipment facts and staff-only versioned notes', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asMerchant(page)
  let grants = ['order:read', 'order:note:write']
  let saved = { orderId: '5001', version: 1, note: '打包复核', updatedAt: time }
  const writes: unknown[] = []
  const base = orderDetail(3)
  const detail = {
    ...base,
    status: 5,
    remarks: '请在下午送达 <b>谢谢</b>',
    logistics: {
      ...base.logistics,
      status: 'DELIVERED',
      mode: 'TEST',
      events: [
        { status: 'CREATED', time, description: '已确认发货', location: '' },
        {
          status: 'DELIVERED',
          time: '2026-12-01T12:00:00Z',
          description: '买家确认收货',
          location: '',
        },
      ],
    },
  }
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: permissions(grants) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: envelope(detail) }),
  )
  await page.route('**/api/mall4cloud_order/m/order/5001/internal-note', (route) => {
    if (route.request().method() === 'PUT') {
      const body = route.request().postDataJSON()
      writes.push(body)
      if (body.version !== saved.version) {
        return route.fulfill({
          status: 409,
          json: {
            ...envelope(null, 'VERSION_CONFLICT', '备注已更新'),
            details: { retryable: false, operationState: 'REJECTED' },
          },
        })
      }
      saved = { ...saved, note: body.note, version: saved.version + 1 }
      if (writes.length === 2) return route.abort('connectionreset')
    }
    return route.fulfill({ json: envelope(saved) })
  })
  await page.goto('/orders/5001')
  await expect(page.getByTestId('buyer-message')).toHaveText(detail.remarks)
  await expect(page.getByTestId('buyer-message').locator('b')).toHaveCount(0)
  const events = page.getByTestId('shipment-events').locator('li')
  await expect(events).toHaveCount(2)
  await expect(events.first()).toContainText('买家确认收货')
  await expect(events.last()).toContainText('已确认发货')
  const draft = page.getByTestId('merchant-internal-note')
  await expect(draft).toHaveValue('打包复核')
  await draft.fill('内部核对完成')
  await page.getByRole('button', { name: '保存内部备注' }).click()
  await expect(page.getByText('内部备注已保存。')).toBeVisible()
  await expect(page.getByTestId('buyer-message')).toHaveText(detail.remarks)
  await draft.fill('已核对包装')
  await page.getByRole('button', { name: '保存内部备注' }).click()
  await expect(draft).toBeDisabled()
  await page.getByRole('button', { name: '查询保存结果' }).click()
  await expect(page.getByText('已确认原请求保存成功。')).toBeVisible()
  expect(writes).toHaveLength(2)
  saved = { ...saved, note: '另一位员工已复核', version: 4 }
  await draft.fill('旧页面的修改')
  await page.getByRole('button', { name: '保存内部备注' }).click()
  await expect(page.getByText(/备注已被其他页面更新/)).toBeVisible()
  await expect(draft).toHaveValue('另一位员工已复核')
  await expect(page.getByTestId('buyer-message')).toHaveText(detail.remarks)
  grants = ['order:read']
  await page.reload()
  await expect(draft).toHaveValue('另一位员工已复核')
  await expect(draft).toBeDisabled()
  await expect(page.getByRole('button', { name: '保存内部备注' })).toHaveCount(0)
  expect(writes).toEqual([
    { version: 1, note: '内部核对完成' },
    { version: 2, note: '已核对包装' },
    { version: 3, note: '旧页面的修改' },
  ])
})
