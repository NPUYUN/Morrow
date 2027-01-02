import { expect, test, type Page } from '@playwright/test'
import { fixtures, success } from './fixtures'

const orderId = '1568695784'

function orderDetail() {
  return {
    orderId,
    paymentGroupId: 'test-payment-group',
    shopId: '1',
    shopName: '课程店铺',
    total: 17400,
    totalNum: 1,
    actualTotal: 17400,
    actualTotalUnavailableReason: null,
    paymentUnavailableReason: null,
    afterSaleEligible: false,
    refundableFee: 0,
    refundableQuantity: 0,
    afterSaleUnavailableReason: null,
    isPayed: 1,
    status: 2,
    version: 4,
    availableActions: ['CHANGE_ADDRESS'],
    createTime: '2026-12-01T03:00:00Z',
    orderItems: [
      {
        orderItemId: '601',
        spuId: '991',
        skuId: '992',
        spuName: 'Java数据库基础课程',
        skuName: '标准版',
        pic: '',
        count: 1,
        price: 19900,
        spuTotalAmount: 19900,
        paidGoodsFee: 17400,
        refundedFee: 0,
        refundedQuantity: 0,
        refundableFee: 17400,
        refundableQuantity: 1,
        afterSaleUnavailableReason: null,
        reviewable: false,
        appendReviewable: false,
      },
    ],
    cancelRefundStatus: null,
    fees: {
      goodsFee: 19900,
      discountFee: 2500,
      pointsFee: 0,
      freightFee: 0,
      payableFee: 17400,
    },
    allocations: [
      {
        orderItemId: '601',
        skuId: '992',
        goodsFee: 19900,
        shopCouponFee: 0,
        platformCouponFee: 2500,
        pointsFee: 0,
        payableGoodsFee: 17400,
        rewardPoints: 0,
        unavailableReason: null,
      },
    ],
    remarks: null,
    invoice: null,
    logistics: {
      carrierCode: null,
      carrierName: null,
      trackingNumber: null,
      mode: null,
      status: 'UNAVAILABLE',
      events: [],
      updatedAt: null,
      unavailableReason: '当前订单尚未发货。',
    },
    orderAddr: {
      consignee: '演示收件人',
      mobile: '19900000001',
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '演示地址一号',
      postCode: '',
      unavailableReason: null,
    },
    payTime: '2026-12-01T03:05:00Z',
    deliveryTime: null,
    finallyTime: null,
    cancelTime: null,
    unavailableReasons: { invoice: '未申请发票。', remarks: '没有订单备注。' },
  }
}

type OrderDetailFixture = Omit<
  ReturnType<typeof orderDetail>,
  'actualTotal' | 'actualTotalUnavailableReason'
> & {
  actualTotal: number | null
  actualTotalUnavailableReason: string | null
}

function orderDetailWith(changes: Partial<OrderDetailFixture>): OrderDetailFixture {
  return { ...orderDetail(), ...changes }
}

function address(addrId: string, complete: boolean, isDefault: 0 | 1 = 0) {
  return {
    addrId,
    consignee: `收件人${addrId}`,
    mobile: '19900000001',
    province: '陕西省',
    city: '西安市',
    area: '长安区',
    addr: `演示地址${addrId}`,
    provinceId: complete ? '610000' : null,
    cityId: complete ? '610100' : null,
    areaId: complete ? '610116' : null,
    postCode: '',
    isDefault,
    version: 1,
    unavailableReason: complete ? null : '历史地址未保存完整地区ID。',
  }
}

async function setup(page: Page, value: OrderDetailFixture = orderDetail()) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'order-owner'))
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(value) }),
  )
}

test('consumer order header distinguishes product amount from discounted actual payment', async ({
  page,
}) => {
  await setup(page)
  await page.goto(`/orders/${orderId}`)
  const amounts = page.locator('.order-amounts')
  await expect(amounts).toContainText('商品金额')
  await expect(amounts).toContainText('¥199.00')
  await expect(amounts).toContainText('实付金额')
  await expect(amounts).toContainText('¥174.00')
  await expect(page.locator('.order-fees')).toContainText('¥199.00')
  await expect(page.locator('.order-fees')).toContainText('¥174.00')
})

test('consumer amount summary uses all item prices and keeps freight outside the product amount', async ({
  page,
}) => {
  const base = orderDetail()
  const secondItem = {
    ...base.orderItems[0],
    orderItemId: '602',
    skuId: '993',
    spuName: '配套教材',
    skuName: '纸质版',
    price: 5000,
    spuTotalAmount: 5000,
    paidGoodsFee: 5000,
    refundableFee: 5000,
  }
  await setup(
    page,
    orderDetailWith({
      total: 25400,
      actualTotal: 25400,
      orderItems: [...base.orderItems, secondItem],
      fees: {
        goodsFee: 24900,
        discountFee: 0,
        pointsFee: 0,
        freightFee: 500,
        payableFee: 25400,
      },
      allocations: [
        ...base.allocations,
        {
          ...base.allocations[0],
          orderItemId: '602',
          skuId: '993',
          goodsFee: 5000,
          platformCouponFee: 0,
          payableGoodsFee: 5000,
        },
      ],
    }),
  )
  await page.goto(`/orders/${orderId}`)
  const amounts = page.locator('.order-amounts')
  await expect(amounts).toContainText('商品金额')
  await expect(amounts).toContainText('¥249.00')
  await expect(amounts).toContainText('实付金额')
  await expect(amounts).toContainText('¥254.00')
  await expect(page.locator('.order-fees')).toContainText('运费')
  await expect(page.locator('.order-fees')).toContainText('¥5.00')
})

test('consumer order list sums complete product lines instead of treating payable total as goods amount', async ({
  page,
}) => {
  const value = orderDetail()
  let listReads = 0
  let detailReads = 0
  page.on('request', (request) => {
    if (request.url().includes('/p/myOrder/order_detail')) detailReads++
  })
  await setup(page)
  await page.route('**/api/mall4cloud_order/p/myOrder/search_order*', (route) => {
    listReads++
    return route.fulfill({
      json: success({ list: [value], total: 1, pages: 1, pageNum: 1, pageSize: 10 }),
    })
  })
  await page.goto('/orders')
  const card = page.locator('.cx-order-card')
  await expect(card.locator('.order-amounts')).toContainText('商品金额')
  await expect(card.locator('.order-amounts')).toContainText('¥199.00')
  await expect(card.locator('.order-amounts')).toContainText('实付金额')
  await expect(card.locator('.order-amounts')).toContainText('¥174.00')
  expect(listReads).toBe(1)
  expect(detailReads).toBe(0)
})

test('consumer order list keeps freight out of summed goods and displays a legitimate zero amount', async ({
  page,
}) => {
  const base = orderDetail()
  const secondItem = {
    ...base.orderItems[0],
    orderItemId: '602',
    spuId: '993',
    skuId: '994',
    spuName: '配套教材',
    skuName: '纸质版',
    count: 1,
    price: 5000,
    spuTotalAmount: 5000,
  }
  const withFreight = orderDetailWith({
    total: 25400,
    totalNum: 2,
    actualTotal: 25400,
    orderItems: [...base.orderItems, secondItem],
  })
  const zero = orderDetailWith({
    total: 0,
    totalNum: 1,
    actualTotal: 0,
    orderItems: [
      {
        ...base.orderItems[0],
        price: 0,
        spuTotalAmount: 0,
        paidGoodsFee: 0,
        refundableFee: 0,
      },
    ],
  })
  await setup(page)
  let current = withFreight
  await page.route('**/api/mall4cloud_order/p/myOrder/search_order*', (route) =>
    route.fulfill({
      json: success({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 10 }),
    }),
  )
  await page.goto('/orders')
  let amounts = page.locator('.cx-order-card .order-amounts')
  await expect(amounts).toContainText('商品金额')
  await expect(amounts).toContainText('¥249.00')
  await expect(amounts).toContainText('实付金额')
  await expect(amounts).toContainText('¥254.00')

  current = zero
  await page.reload()
  amounts = page.locator('.cx-order-card .order-amounts')
  await expect(amounts).toContainText('商品金额')
  await expect(amounts).toContainText('¥0.00')
  await expect(amounts).toContainText('实付金额')
  await expect(amounts).toContainText('¥0.00')
})

test('consumer order list keeps unavailable totals unknown and follows server aftersale qualification', async ({
  page,
}) => {
  const base = orderDetail()
  const incomplete = orderDetailWith({
    totalNum: 2,
    actualTotal: null,
    actualTotalUnavailableReason: '历史订单没有可确认的实付快照。',
    orderItems: [base.orderItems[0]],
  })
  const eligible = orderDetailWith({
    availableActions: ['APPLY_AFTERSALE'],
    afterSaleEligible: true,
  })
  await setup(page)
  let current = incomplete
  await page.route('**/api/mall4cloud_order/p/myOrder/search_order*', (route) =>
    route.fulfill({
      json: success({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 10 }),
    }),
  )
  await page.goto('/orders')
  const card = page.locator('.cx-order-card')
  await expect(card.locator('.order-amounts')).toContainText('商品金额暂不可用')
  await expect(card.locator('.order-amounts')).toContainText('实付金额暂不可用')
  await expect(card.getByRole('link', { name: '申请此明细售后' })).toHaveCount(0)

  current = eligible
  await page.reload()
  await expect(
    page.locator('.cx-order-card').getByRole('link', { name: '申请此明细售后' }),
  ).toHaveAttribute('href', `/aftersales/apply/${orderId}?item=601`)
})

test('paid cancellation from the order list opens the same order detail and keeps confirmation', async ({
  page,
}) => {
  const value = orderDetailWith({ status: 2, isPayed: 1, availableActions: ['CANCEL_PAID'] })
  const writes: Array<{ body: unknown; key: string | undefined }> = []
  await setup(page)
  await page.route('**/api/mall4cloud_order/p/myOrder/search_order*', (route) =>
    route.fulfill({
      json: success({ list: [value], total: 1, pages: 1, pageNum: 1, pageSize: 10 }),
    }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(value) }),
  )
  await page.route(`**/api/mall4cloud_order/a/orders/${orderId}/cancel-paid`, (route) => {
    writes.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    return route.fulfill({
      json: success({
        orderId,
        status: 2,
        refundId: '7011',
        paymentGroupId: 'test-payment-group',
        requiresRequote: false,
        replacementQuoteId: null,
        operationState: 'PROCESSING',
      }),
    })
  })
  await page.goto('/orders')
  const listLink = page.getByRole('link', { name: '前往详情取消并退款', exact: true })
  await expect(listLink).toHaveAttribute('href', `/orders/${orderId}`)
  await listLink.click()
  const cancel = page.getByRole('button', { name: '取消并退款', exact: true })
  await expect(cancel).toBeVisible()
  await cancel.click()
  await expect(page.getByRole('dialog')).toContainText('取消全部未发货商品')
  expect(writes).toEqual([])
  await page.getByRole('dialog').getByRole('button', { name: '返回', exact: true }).click()
  expect(writes).toEqual([])
  await cancel.click()
  await page.getByRole('dialog').getByRole('button', { name: '确认取消', exact: true }).click()
  await expect(page.getByText('取消申请已受理', { exact: false })).toBeVisible()
  expect(writes).toHaveLength(1)
  expect(writes[0]).toMatchObject({ body: { version: 4, reason: '消费者取消已付未发货订单' } })
  expect(writes[0].key).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
})

test('order address change hides legacy addresses without all region IDs and keeps complete addresses usable', async ({
  page,
}) => {
  await setup(page)
  const changes: unknown[] = []
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({ json: success([address('502', false, 1), address('503', true)]) }),
  )
  await page.route(`**/api/mall4cloud_order/a/orders/${orderId}/address`, (route) => {
    changes.push(route.request().postDataJSON())
    return route.fulfill({ json: success(null) })
  })
  await page.goto(`/orders/${orderId}`)
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()

  const selector = page
    .locator('section.trade-section')
    .filter({ hasText: '仅限未发货且不改变已付运费的订单。' })
    .locator('form select')
  await expect(selector.locator('option')).toHaveCount(2)
  await expect(selector.locator('option[value="502"]')).toHaveCount(0)
  await expect(page.getByText('已隐藏 1 条地区信息不完整的历史地址。')).toBeVisible()
  await expect(page.getByRole('link', { name: '补全地址' })).toHaveAttribute(
    'href',
    '/account/addresses?from=order-change',
  )

  await page.getByPlaceholder('修改原因').fill('完整地区地址联调')
  await page.getByRole('button', { name: '确认修改', exact: true }).click()
  await expect.poll(() => changes.length).toBe(1)
  expect(changes[0]).toEqual({ addressId: '503', reason: '完整地区地址联调', version: 4 })
})

test('no usable address, permission rejection and address-service failure remain distinguishable', async ({
  page,
}) => {
  await setup(page)
  let changes = 0
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({ json: success([address('502', false, 1)]) }),
  )
  await page.route(`**/api/mall4cloud_order/a/orders/${orderId}/address`, (route) => {
    changes++
    return route.fulfill({
      status: 403,
      json: { code: 'FORBIDDEN', msg: '当前账号无权修改该订单地址。', data: null },
    })
  })
  await page.goto(`/orders/${orderId}`)
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()
  await expect(
    page.getByText('地址簿中的地址都缺少完整地区信息，暂不能用于改址。请补全后返回。'),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: '确认修改', exact: true })).toBeDisabled()
  expect(changes).toBe(0)

  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({ json: success([]) }),
  )
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()
  await expect(page.getByText('地址簿为空，请先添加完整地区地址。')).toBeVisible()
  await expect(page.getByRole('link', { name: '前往地址管理' })).toHaveAttribute(
    'href',
    '/account/addresses?from=order-change',
  )
  expect(changes).toBe(0)

  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({
      status: 503,
      json: { code: 'SERVICE_UNAVAILABLE', msg: '地址服务暂不可用，请稍后重试。', data: null },
    }),
  )
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()
  await expect(page.getByText('地址服务暂不可用，请稍后重试。')).toBeVisible()
  expect(changes).toBe(0)
})

test('permission and stale-address rejections preserve the original order and address', async ({
  page,
}) => {
  await setup(page)
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({ json: success([address('503', true, 1)]) }),
  )
  await page.route(`**/api/mall4cloud_order/a/orders/${orderId}/address`, (route) =>
    route.fulfill({
      status: 403,
      json: { code: 'FORBIDDEN', msg: '当前账号无权修改该订单地址。', data: null },
    }),
  )
  await page.goto(`/orders/${orderId}`)
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()
  await page.getByPlaceholder('修改原因').fill('权限检查')
  await page.getByRole('button', { name: '确认修改', exact: true }).click()
  await expect(page.getByText('当前账号无权修改该订单地址。')).toBeVisible()
  await expect(page.getByText('演示地址一号')).toBeVisible()

  await page.route(`**/api/mall4cloud_order/a/orders/${orderId}/address`, (route) =>
    route.fulfill({
      status: 404,
      json: { code: 'NOT_FOUND', msg: '内容不存在或不可访问。', data: null },
    }),
  )
  await page.getByRole('button', { name: '修改收货地址', exact: true }).click()
  await page.getByPlaceholder('修改原因').fill('地址失效检查')
  await page.getByRole('button', { name: '确认修改', exact: true }).click()
  await expect(
    page.getByText('所选地址已失效或不可访问，请刷新地址后重新选择；订单未修改。'),
  ).toBeVisible()
  await expect(page.getByText('演示地址一号')).toBeVisible()
})
