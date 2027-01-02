import { expect, test } from '@playwright/test'
import { setup, success, failure, aftersale, address } from './fixtures'

function merchantTestOrder(status: 2 | 3 = 2) {
  return {
    orderId: '5001',
    paymentGroupId: null,
    shopId: '77',
    shopName: '合成本店',
    recipientName: '合成收件人',
    recipientPhone: '19900000001',
    status,
    actualTotal: null,
    actualTotalUnavailableReason: '历史订单没有可核验的支付投影',
    paymentUnavailableReason: null,
    payableFee: null,
    total: 1998,
    totalNum: 2,
    createTime: '2026-12-03T01:00:00Z',
    orderItems: [
      {
        orderItemId: '31',
        spuId: '101',
        skuId: '201',
        spuName: '合成课程商品',
        skuName: '标准规格',
        pic: 'https://example.test/synthetic-order-product.png',
        count: 2,
        price: 999,
        spuTotalAmount: 1998,
        afterSaleEligible: false,
        refundableFee: null,
        refundableQuantity: null,
        afterSaleUnavailableReason: '当前售后投影暂不可用',
      },
    ],
    version: status === 2 ? 4 : 5,
    availableActions: status === 2 ? ['SHIP'] : ['VIEW_LOGISTICS'],
    orderAddr: {
      addrId: '71',
      consignee: '合成收件人',
      mobile: '19900000001',
      provinceId: '61',
      cityId: '6101',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '合成订单地址',
    },
    deliveryTime: null,
    payTime: null,
    finallyTime: null,
    cancelTime: null,
    logistics: null,
    unavailableReasons: {},
  }
}

test('merchant order list filters private recipient details, uses Beijing shortcuts and focuses shipping form', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  state.session.permissions.push('order:read', 'order:ship')
  await page.route('https://example.test/**', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'image/svg+xml',
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1" viewBox="0 0 1 1"><rect width="1" height="1" fill="#ddd"/></svg>',
    }),
  )
  const queries: URL[] = []
  await page.route('**/api/mall4cloud_order/m/order/page**', (route) => {
    const url = new URL(route.request().url())
    queries.push(url)
    return route.fulfill({
      json: success({
        list: [merchantTestOrder(2)],
        total: 1,
        pages: 1,
        pageNum: Number(url.searchParams.get('pageNum') || 1),
        pageSize: Number(url.searchParams.get('pageSize') || 20),
      }),
    })
  })
  await page.route('**/api/mall4cloud_order/m/order/order_info/5001', (route) =>
    route.fulfill({ json: success(merchantTestOrder(2)) }),
  )
  await page.route('**/api/mall4cloud_order/ua/logistics/carriers', (route) =>
    route.fulfill({
      json: success([
        {
          carrierCode: 'TEST_CARRIER',
          name: '合成承运商',
          trackingPattern: 'TEST[0-9]+',
          enabled: true,
        },
      ]),
    }),
  )

  await page.goto('/orders')
  const orderRow = page.getByRole('row').filter({ hasText: '合成收件人' })
  await expect(orderRow).toContainText('19900000001')
  await expect(page.getByText(/数量 2 · 成交单价 ¥9.99/)).toBeVisible()
  await expect(page.locator('.merchant-order-item img')).toHaveAttribute(
    'src',
    'https://example.test/synthetic-order-product.png',
  )
  await expect(page.locator('.merchant-order-item img')).toHaveJSProperty('complete', true)
  await expect(page.locator('.merchant-order-item img')).toHaveJSProperty('naturalWidth', 1)
  await page.getByLabel('收件人姓名').fill('合成收件人')
  await page.getByLabel('收件人手机号').fill('19900000001')
  const before = queries.length
  await page.getByRole('button', { name: '近7天', exact: true }).click()
  await expect.poll(() => queries.length).toBeGreaterThan(before)
  const applied = queries.at(-1)!
  expect(applied.searchParams.get('recipientName')).toBe('合成收件人')
  expect(applied.searchParams.get('recipientPhone')).toBe('19900000001')
  const startsAt = Date.parse(applied.searchParams.get('startsAt') || '')
  const endsAt = Date.parse(applied.searchParams.get('endsAt') || '')
  expect(endsAt - startsAt + 1).toBe(7 * 24 * 60 * 60 * 1000)
  expect(applied.searchParams.get('startsAt')).toMatch(/T16:00:00\.000Z$/)
  expect(applied.searchParams.get('endsAt')).toMatch(/T15:59:59\.999Z$/)
  expect(new URL(page.url()).searchParams.has('recipientName')).toBe(false)
  expect(new URL(page.url()).searchParams.has('recipientPhone')).toBe(false)

  await page.getByRole('link', { name: '发货', exact: true }).click()
  await expect(page).toHaveURL(/\/orders\/5001\?action=ship/)
  const tracking = page.getByLabel('运单号')
  await expect(tracking).toBeVisible()
  await expect.poll(() => tracking.evaluate((input) => document.activeElement === input)).toBe(true)
})

test('merchant order list never offers direct shipping without permission', async ({ page }) => {
  const state = await setup(page, 'merchant')
  state.session.permissions.push('order:read')
  await page.route('**/api/mall4cloud_order/m/order/page**', (route) =>
    route.fulfill({
      json: success({ list: [merchantTestOrder(2)], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.goto('/orders')
  await expect(page.getByRole('link', { name: '查看详情', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '发货', exact: true })).toHaveCount(0)
})

test('aftersale list filters by URL and review confirms amount before one stable-key write', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  await page.goto('/aftersales')
  await page.getByLabel('搜索售后单或订单').fill('71')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect(page).toHaveURL(/keyword=71/)
  await page.getByRole('link', { name: '查看详情', exact: true }).click()
  await expect(page.getByText('<b>合成售后说明</b>', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('¥10.00')
  expect(state.calls.filter((call) => call.path.endsWith('/review'))).toHaveLength(0)
  await page.getByRole('dialog').getByRole('button', { name: '返回核对', exact: true }).click()
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('heading', { name: '退款处理中', exact: true })).toBeVisible()
  const writes = state.calls.filter((call) => call.path.endsWith('/review'))
  expect(writes).toHaveLength(1)
  expect(writes[0]!.key).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
  expect(writes[0]!.body).toEqual({ decision: 'APPROVE', reason: '', version: 1 })
  await page.getByRole('link', { name: '返回售后列表', exact: true }).click()
  await expect(page.getByLabel('搜索售后单或订单')).toHaveValue('71')
})

test('read-only and revoked permissions cannot submit review requests', async ({ page }) => {
  const state = await setup(page, 'merchant')
  state.session.permissions = ['aftersale:read']
  await page.goto('/aftersales/81')
  await expect(page.getByText('<b>合成售后说明</b>', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
  state.session.permissions.push('aftersale:review')
  await page.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toBeVisible()
  state.session.permissions = ['aftersale:read']
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(state.calls.filter((call) => call.method === 'POST')).toHaveLength(0)
})

test('revoking permission during confirmation prevents the write', async ({ page }) => {
  const state = await setup(page, 'merchant')
  await page.goto('/aftersales/81')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toBeVisible()
  state.session.permissions = ['aftersale:read']
  await dialog.getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
  expect(state.calls.filter((call) => call.method === 'POST')).toHaveLength(0)
})

test('foreign shop records never reach the page', async ({ page }) => {
  const state = await setup(page, 'merchant')
  state.aftersale.shopId = '88'
  await page.goto('/aftersales/81')
  await expect(
    page.getByRole('heading', { name: '售后记录暂时无法查看', exact: true }),
  ).toBeVisible()
  await expect(page.getByText('<b>合成售后说明</b>', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
})

test('staff list displays only complete records for the active merchant', async ({ page }) => {
  const state = await setup(page, 'merchant')
  state.session.permissions.push('m-staff:read')
  const staff = ['甲', '乙', '丙'].map((suffix, index) => ({
    shopUserId: String(index + 1),
    nickName: '合成员工' + suffix,
    shopId: state.session.tenantId,
    status: 1,
    hasAccount: 1,
    version: 1,
  }))
  let scope: string | null | undefined = state.session.tenantId
  await page.route(
    (url) => url.pathname === '/api/mall4cloud_multishop/m/shop_user/page',
    (route) =>
      route.fulfill({
        json: success({
          list: [staff[0], staff[1], { ...staff[2], shopId: scope }],
          total: 3,
          pages: 1,
          pageNum: 1,
          pageSize: 20,
        }),
      }),
  )
  await page.goto('/employees')
  await expect(page.locator('tbody tr')).toHaveCount(3)
  await expect(page.getByText('合成员工丙')).toBeVisible()
  for (scope of [undefined, null, '88']) {
    await page.reload()
    await expect(page.getByRole('alert').filter({ hasText: '不属于当前店铺' })).toBeVisible()
    await expect(page.locator('tbody tr')).toHaveCount(0)
  }
})

test('all-status aftersale list accepts a zero-cash settlement ID without querying payment refunds', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  Object.assign(state.aftersale, {
    refundId: 'zero-3b5e673a-c671-4105-81d7-f31a0c41382b',
    status: 'COMPLETED',
    refundGoodsFee: 0,
    refundTotalFee: 0,
    items: [{ orderItemId: '31', quantity: 2, refundGoodsFee: 0 }],
  })
  const mixed = Array.from({ length: 5 }, (_, i) => ({
    ...aftersale,
    aftersaleId: String(82 + i),
    orderId: String(72 + i),
    ...(i === 0 ? { refundId: '1234567890123', status: 'COMPLETED' } : {}),
  }))
  await page.route(
    (url) => url.pathname === '/api/mall4cloud_order/m/aftersales/page',
    (route) =>
      route.fulfill({
        json: success({
          list: [...mixed, state.aftersale],
          total: 6,
          pages: 1,
          pageNum: 1,
          pageSize: 20,
        }),
      }),
  )
  await page.goto('/aftersales')
  await expect(page.locator('.management-list .management-card')).toHaveCount(6)
  await expect(page.getByText(/退款编号 1234567890123/)).toBeVisible()
  await expect(page.getByText('零金额权益结算 · 售后状态：已完成', { exact: true })).toBeVisible()
  await expect(
    page.getByRole('heading', { name: '售后记录暂时无法查看', exact: true }),
  ).toHaveCount(0)
  await page
    .locator('article')
    .filter({ hasText: '零金额权益结算' })
    .getByRole('link', { name: '查看详情', exact: true })
    .click()
  await expect(page.getByText('该记录为零现金权益结算，不会创建渠道退款单。')).toBeVisible()
  await expect(page.getByText(/当前地址 合成退货员/)).toBeVisible()
  expect(state.calls.some((call) => call.path.startsWith('/mall4cloud_payment/m/refunds/'))).toBe(
    false,
  )
})

test('return address read remains independent when the aftersale page fails', async ({ page }) => {
  await setup(page, 'merchant')
  await page.route(
    (url) => url.pathname === '/api/mall4cloud_order/m/aftersales/page',
    (route) =>
      route.fulfill({
        status: 503,
        contentType: 'application/json',
        body: JSON.stringify(failure('SERVICE_UNAVAILABLE', '售后列表暂不可用')),
      }),
  )
  await page.goto('/aftersales')
  await expect(
    page.getByRole('heading', { name: '售后记录暂时无法查看', exact: true }),
  ).toBeVisible()
  await expect(page.getByText(/当前地址 合成退货员/)).toBeVisible()
  await expect(page.getByText('本店尚未设置退货地址。', { exact: true })).toHaveCount(0)
})

test('unknown approval survives reload and recovery keeps original body and key', async ({
  page,
}) => {
  const state = await setup(page, 'merchant'),
    writes: { key?: string; body: unknown }[] = []
  await page.route('**/api/mall4cloud_order/m/aftersales/81/review', (route) => {
    writes.push({
      key: route.request().headers()['idempotency-key'],
      body: route.request().postDataJSON(),
    })
    if (writes.length === 1) {
      state.aftersale = { ...state.aftersale, status: 'REFUNDING', version: 2 }
      return route.fulfill({
        status: 503,
        json: failure('SERVICE_UNAVAILABLE', '结果未知', 'UNKNOWN'),
      })
    }
    return route.fulfill({ json: success(state.aftersale) })
  })
  await page.goto('/aftersales/81')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('button', { name: '恢复本次审核', exact: true })).toBeEnabled()
  await page.reload()
  await page.getByRole('button', { name: '恢复本次审核', exact: true }).click()
  await expect(
    page.getByText('审核结果已由服务端确认；退款状态仍以独立退款结果为准。', { exact: true }),
  ).toBeVisible()
  expect(writes).toHaveLength(2)
  expect(writes[1]).toEqual(writes[0])
})

test('inspection requires receipt confirmation and bounds every resellable quantity', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  state.aftersale.status = 'RETURNING'
  state.aftersale.type = 'RETURN_REFUND'
  await page.goto('/aftersales/81')
  const submit = page.getByRole('button', { name: '提交验货结果', exact: true })
  await expect(submit).toBeDisabled()
  await page.getByLabel('确认本次售后所列商品均已收到').check()
  await page.getByLabel('明细31可再售数量').fill('3')
  await submit.click()
  await expect(page.getByRole('alert')).toContainText('可再售数量')
  expect(state.calls.filter((call) => call.path.endsWith('/inspect'))).toHaveLength(0)
  await page.getByLabel('明细31可再售数量').fill('1')
  await submit.click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('heading', { name: '退款处理中', exact: true })).toBeVisible()
  expect(state.calls.find((call) => call.path.endsWith('/inspect'))!.body).toEqual({
    version: 1,
    received: true,
    resellable: false,
    receivedQuantities: [{ orderItemId: '31', quantity: 2, resellableQuantity: 1 }],
    evidenceFileIds: [],
    remark: '',
  })
})

test('version conflict reloads current data without automatically repeating approval', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  let writes = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/81/review', (route) => {
    writes++
    state.aftersale = { ...state.aftersale, status: 'PLATFORM_PENDING', version: 2 }
    return route.fulfill({ status: 409, json: failure('VERSION_CONFLICT', '记录已更新') })
  })
  await page.goto('/aftersales/81')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('heading', { name: '待平台处理', exact: true })).toBeVisible()
  expect(writes).toBe(1)
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
})

test('leaving a confirmation cancels it and late responses cannot replace another record', async ({
  page,
}) => {
  await setup(page, 'merchant')
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let writes = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/81/review', async (route) => {
    writes++
    await pending
    await route
      .fulfill({ json: success({ ...aftersale, status: 'REFUNDING', version: 2 }) })
      .catch(() => {})
  })
  await page.route('**/api/mall4cloud_order/m/aftersales/82', (route) =>
    route.fulfill({
      json: success({ ...aftersale, aftersaleId: '82', description: '当前售后记录' }),
    }),
  )
  await page.goto('/aftersales/81')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect.poll(() => writes).toBe(1)
  await page.goto('/aftersales/82')
  await expect(page.getByText('当前售后记录', { exact: true })).toBeVisible()
  release()
  await expect(
    page.getByText('审核结果已由服务端确认；退款状态仍以独立退款结果为准。', { exact: true }),
  ).toHaveCount(0)
  await expect(page.getByText('<b>合成售后说明</b>', { exact: true })).toHaveCount(0)
})

test('return-address creation selects real region fields and sends version zero', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  state.address = null
  await page.goto('/return-address')
  await page.getByRole('button', { name: '设置退货地址', exact: true }).click()
  await page.getByLabel('收件人', { exact: true }).fill('新退货员')
  await page.getByLabel('联系电话', { exact: true }).fill('19900000002')
  await page.getByRole('combobox', { name: '省份', exact: true }).selectOption('61')
  await page.getByRole('combobox', { name: '城市', exact: true }).selectOption('6101')
  await page.getByRole('combobox', { name: '区县', exact: true }).selectOption('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('新的合成退货接收处')
  await page.getByRole('button', { name: '保存退货地址', exact: true }).click()
  await expect(page.getByRole('heading', { name: '新退货员', exact: true })).toBeVisible()
  expect(state.calls.find((call) => call.method === 'PUT')!.body).toMatchObject({
    version: 0,
    isDefault: 0,
    provinceId: '61',
    cityId: '6101',
    areaId: '610116',
    postCode: '',
  })
})

test('lost address success is confirmed by reading and never replays PUT', async ({ page }) => {
  const state = await setup(page, 'merchant')
  let writes = 0
  await page.route('**/api/mall4cloud_multishop/m/return-address', async (route) => {
    if (route.request().method() === 'GET') return route.fulfill({ json: success(state.address) })
    writes++
    state.address = { ...address, ...route.request().postDataJSON(), version: 2 }
    return route.fulfill({
      status: 503,
      json: failure('SERVICE_UNAVAILABLE', '结果未知', 'UNKNOWN'),
    })
  })
  await page.goto('/return-address')
  await page.getByRole('button', { name: '编辑退货地址', exact: true }).click()
  await expect(page.getByRole('combobox', { name: '区县', exact: true })).toHaveValue('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('更新后的合成退货接收处')
  await page.getByRole('button', { name: '保存退货地址', exact: true }).click()
  await expect(page.getByText('当前退货地址已包含本次保存内容。', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '刷新', exact: true }).click()
  expect(writes).toBe(1)
})

test('reply unknown state only reads; it never blindly repeats the reply POST', async ({
  page,
}) => {
  await setup(page, 'merchant')
  let writes = 0
  await page.route('**/api/mall4cloud_product/m/reviews/91/reply', (route) => {
    writes++
    return route.fulfill({
      status: 503,
      json: failure('SERVICE_UNAVAILABLE', '结果未知', 'UNKNOWN'),
    })
  })
  await page.goto('/reviews/91')
  await page.getByLabel('回复内容', { exact: true }).fill('合成回复内容')
  await page.getByRole('button', { name: '保存回复', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('button', { name: '重新读取评价', exact: true })).toBeEnabled()
  await page.reload()
  await page.getByRole('button', { name: '重新读取评价', exact: true }).click()
  await expect(page.getByRole('heading', { name: '操作结果待核对', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '保存回复', exact: true })).toHaveCount(0)
  expect(writes).toBe(1)
})

test('a committed reply with lost response is recognized by latest text and version', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  let writes = 0
  await page.route('**/api/mall4cloud_product/m/reviews/91/reply', (route) => {
    writes++
    state.review.merchantReply = route.request().postDataJSON().reply
    state.review.version++
    return route.fulfill({
      status: 503,
      json: failure('SERVICE_UNAVAILABLE', '结果未知', 'UNKNOWN'),
    })
  })
  await page.goto('/reviews/91')
  await page.getByLabel('回复内容', { exact: true }).fill('已保存的合成回复')
  await page.getByRole('button', { name: '保存回复', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByText('已从原评价详情确认回复成功。', { exact: true })).toBeVisible()
  await expect(page.getByText('当前回复：已保存的合成回复', { exact: true })).toBeVisible()
  expect(writes).toBe(1)
})

test('wrong role and corrupt operation records fail closed', async ({ page }) => {
  const state = await setup(page, 'merchant')
  state.session.sysType = 2
  await page.goto('/aftersales/81')
  await expect(page.getByRole('alert').filter({ hasText: '售后写入已关闭' })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
  expect(state.calls.filter((call) => call.path.includes('/aftersales'))).toHaveLength(0)
  state.session.sysType = 1
  await page.evaluate(() =>
    sessionStorage.setItem('morrow.merchant.merchantWrite.management.aftersale-review.81', '{bad'),
  )
  await page.reload()
  await expect(
    page.getByText('操作记录无法读取，请联系管理员核对此售后记录。', { exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
  await page.reload()
  await expect(
    page.getByText('操作记录无法读取，请联系管理员核对此售后记录。', { exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toHaveCount(0)
})

test('validation rejection preserves the decision and reason without a recovery write', async ({
  page,
}) => {
  await setup(page, 'merchant')
  let writes = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/81/review', async (route) => {
    writes++
    const body = failure('VALIDATION_FAILED', '理由未通过服务端校验')
    await route.fulfill({ status: 422, json: body })
  })
  await page.goto('/aftersales/81')
  await page.getByRole('combobox', { name: '审核结果', exact: true }).selectOption('REJECT')
  await page.getByLabel('驳回理由', { exact: true }).fill('需要保留的审核理由')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByText('理由未通过服务端校验', { exact: true })).toBeVisible()
  await expect(page.getByLabel('驳回理由', { exact: true })).toHaveValue('需要保留的审核理由')
  await expect(page.getByRole('combobox', { name: '审核结果', exact: true })).toHaveValue('REJECT')
  await expect(page.getByRole('button', { name: '提交审核', exact: true })).toBeEnabled()
  await expect(page.getByRole('button', { name: '恢复本次审核', exact: true })).toHaveCount(0)
  expect(writes).toBe(1)
})

test('logout clears unresolved writes and an old response cannot affect the next login', async ({
  page,
}) => {
  const state = await setup(page, 'merchant')
  let release!: () => void
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  let writes = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/81/review', async (route) => {
    writes++
    await wait
    await route.fulfill({ json: success({ ...state.aftersale, version: 2, status: 'REFUNDING' }) })
  })
  await page.goto('/aftersales/81')
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect.poll(() => writes).toBe(1)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '商家登录', exact: true })).toBeVisible()
  expect(
    await page.evaluate(() =>
      Object.keys(sessionStorage).filter((key) => key.includes('merchantWrite.')),
    ),
  ).toEqual([])
  state.aftersale.description = '下一账号的当前记录'
  await page.getByLabel('登录账号', { exact: true }).fill('next-fixture')
  await page.getByLabel('密码', { exact: true }).fill('fixture-password')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await page.getByRole('link', { name: '售后管理', exact: true }).first().click()
  await page.getByRole('link', { name: '查看详情', exact: true }).click()
  await expect(page.getByText('下一账号的当前记录', { exact: true })).toBeVisible()
  release()
  await expect(
    page.getByText('审核结果已由服务端确认；退款状态仍以独立退款结果为准。', { exact: true }),
  ).toHaveCount(0)
  await expect(page.getByRole('button', { name: '恢复本次审核', exact: true })).toHaveCount(0)
})

for (const width of [360, 1440])
  test(`new merchant pages fit ${width}px and preserve form touch targets`, async ({
    page,
  }, info) => {
    await setup(page, 'merchant')
    await page.setViewportSize({ width, height: 1000 })
    for (const path of ['/aftersales/81', '/reviews/91', '/return-address']) {
      await page.goto(path)
      await expect(page.locator('main .admin-surface, main .managed-panel').first()).toBeVisible()
      if (path === '/return-address') {
        await page.getByRole('button', { name: '编辑退货地址', exact: true }).click()
        await expect(page.getByRole('combobox', { name: '区县', exact: true })).toHaveValue(
          '610116',
        )
      }
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
        true,
      )
      for (const button of await page.locator('main .button').all()) {
        if (await button.isVisible())
          expect((await button.boundingBox())!.height).toBeGreaterThanOrEqual(43.999)
      }
      await page.screenshot({
        path: info.outputPath(`${path.split('/')[1]}-${width}.png`),
        fullPage: true,
      })
    }
  })
