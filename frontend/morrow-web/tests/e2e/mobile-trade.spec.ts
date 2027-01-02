import { expect, test, type Locator, type Page } from '@playwright/test'
import { fixtures, success } from './fixtures'

test.use({ isMobile: true, hasTouch: true })

const item = {
  orderItemId: '401',
  spuId: '100',
  skuId: '201',
  spuName: '轻量保温杯 500ml 随行水杯',
  skuName: '米白色 · 500ml',
  count: 2,
  price: 2990,
  paidGoodsFee: 4980,
  refundedFee: 0,
  refundedQuantity: 0,
  refundableFee: 4980,
  refundableQuantity: 2,
}
const address = {
  addrId: '501',
  consignee: '测试收件人',
  mobile: '19900000001',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '测试路一号',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  postCode: '',
  isDefault: 1,
  version: 1,
  unavailableReason: null,
}
function order(orderId = '901', status = 5) {
  return {
    orderId,
    paymentGroupId: '701',
    shopId: '1',
    shopName: '生活用品店',
    total: 5980,
    actualTotal: status === 1 ? null : 5480,
    status,
    isPayed: status === 1 ? 0 : 1,
    orderItems: [item],
    orderAddr: address,
    version: 1,
    availableActions:
      status === 5 ? ['APPLY_AFTERSALE'] : status === 1 ? ['PAY', 'CANCEL_UNPAID'] : [],
  }
}
async function mobileApi(page: Page, completed = false) {
  const changes = await fixtures(page)
  const writes: { path: string; body: unknown; key?: string }[] = []
  const quotes: unknown[] = []
  const pageErrors: string[] = []
  page.on('pageerror', (e) => pageErrors.push(e.message))
  const tokenKey = test.info().config.metadata.standaloneConsumer
    ? 'morrow.consumer.accessToken'
    : 'morrow.accessToken'
  await page.addInitScript((key) => sessionStorage.setItem(key, 'mobile-fixture'), tokenKey)
  const fees = {
    goodsFee: 5980,
    discountFee: 1000,
    pointsFee: 0,
    freightFee: 500,
    payableFee: 5480,
  }
  const trade = {
    tradeId: '601',
    paymentGroupId: '701',
    payableFee: 5480,
    status: 'PENDING',
    expiresAt: new Date(Date.now() + 300000).toISOString(),
  }
  const application = {
    aftersaleId: '9301',
    orderId: '901',
    shopId: '1',
    status: 'PENDING_REVIEW',
    type: 'REFUND_ONLY',
    items: [{ orderItemId: '401', quantity: 2, refundGoodsFee: 4980 }],
    refundGoodsFee: 4980,
    refundFreightFee: 0,
    refundTotalFee: 4980,
    reasonCode: 'QUALITY',
    description: '杯盖破损',
    evidence: [],
    createdAt: new Date().toISOString(),
    reviewDeadline: trade.expiresAt,
    returnAddress: null,
    returnInfo: null,
    timeline: [],
    refundId: null,
    availableActions: [],
    rejectionReason: null,
    version: 1,
  }
  let paid = false
  const current = () => order('901', completed ? 5 : paid ? 2 : 1)
  await page.route('**/api/**', async (route) => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    const reply = (data: unknown) => route.fulfill({ json: success(data) })
    if (path.endsWith('/user_addr/list')) return reply([address])
    if (path.endsWith('/cart/promotion-hints'))
      return reply({
        shops: [{ shopId: '1', status: 'AVAILABLE', freightFee: 500, thresholdFee: null }],
      })
    if (path.endsWith('/checkout/quote')) {
      quotes.push(req.postDataJSON())
      return reply({
        quoteId: 'mobile-1',
        expiresAt: trade.expiresAt,
        createdAt: new Date().toISOString(),
        serverTime: new Date().toISOString(),
        availableCoupons: [],
        availablePoints: 50,
        pointsUsed: 0,
        allocations: [],
        replacementOf: null,
        ...fees,
        shops: [
          {
            shopId: '1',
            shopName: '生活用品店',
            ...fees,
            items: [
              {
                skuId: '201',
                name: item.spuName,
                skuName: item.skuName,
                count: 2,
                unitPriceFee: 2990,
                itemTotalFee: 5980,
              },
            ],
          },
        ],
      })
    }
    if (req.method() === 'POST' && /\/(submit|attempts|aftersales)$/.test(path)) {
      writes.push({ path, body: req.postDataJSON(), key: req.headers()['idempotency-key'] })
      if (path.endsWith('/checkout/submit'))
        return reply({ ...trade, orders: [{ orderId: '901', shopId: '1', payableFee: 5480 }] })
      if (path.endsWith('/groups/701/attempts')) {
        paid = true
        return reply({ attemptId: '801', status: 'SUCCEEDED' })
      }
      if (path.endsWith('/a/aftersales')) return reply(application)
    }
    if (path.endsWith('/payment/attempts/801'))
      return reply({ attemptId: '801', status: 'SUCCEEDED' })
    if (path.endsWith('/payment/groups/701'))
      return reply({
        ...trade,
        status: paid ? 'SUCCEEDED' : 'PENDING',
        orderIds: ['901'],
        currency: 'CNY',
        version: 1,
        serverTime: new Date().toISOString(),
        channels: ['WECHAT', 'BALANCE'].map((code) => ({ code, enabled: true, mode: 'TEST' })),
      })
    if (path.endsWith('/myOrder/search_order'))
      return reply({ list: [current()], pages: 1, total: 1, pageSize: 10, pageNum: 1 })
    if (path.endsWith('/myOrder/order_detail')) return reply(current())
    if (path.endsWith('/orders/901/invoice'))
      return reply({ isTest: true, status: 'NOT_REQUESTED', version: 1 })
    if (path.endsWith('/orders/901/aftersale-eligibility'))
      return reply({
        orderId: '901',
        version: 7,
        serverTime: new Date().toISOString(),
        deadline: null,
        refundableFreightFee: 0,
        items: [
          {
            orderItemId: '401',
            spuId: '100',
            name: item.spuName,
            imgUrl: '',
            refundableQuantity: 2,
            refundableFee: 4980,
            allowedTypes: ['REFUND_ONLY'],
            sevenDayEligible: false,
            unavailableReason: null,
            reasonOptions: [
              {
                code: 'QUALITY',
                label: '商品质量问题',
                requiresEvidence: false,
                allowRefundFreight: false,
              },
            ],
          },
        ],
      })
    if (path.endsWith('/aftersales/9301')) return reply(application)
    return route.fallback()
  })
  return { changes, writes, quotes, pageErrors }
}

async function fits(page: Page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    .toBe(true)
}

async function touch(control: Locator) {
  await expect(control).toBeEnabled()
  await control.evaluate((node) =>
    node.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }),
  )
  await expect
    .poll(
      () =>
        control.evaluate((node) => {
          const box = node.getBoundingClientRect()
          return {
            largeEnough: box.width >= 44 && box.height >= 44,
            unobstructed: node.contains(
              document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2),
            ),
          }
        }),
      { message: control.toString() },
    )
    .toEqual({ largeEnough: true, unobstructed: true })
  await control.tap()
}

async function typeWithReducedViewport(page: Page, input: Locator, text: string) {
  const size = page.viewportSize()!
  await expect(input).toHaveCSS('font-size', '16px')
  await touch(input)
  // Approximate keyboard occlusion by shrinking the viewport while the control has focus.
  await page.setViewportSize({ ...size, height: Math.max(300, size.height - 300) })
  await input.fill(text)
  await expect(input).toBeFocused()
  await expect(input).toBeInViewport()
  await fits(page)
  await page.setViewportSize(size)
  await input.blur()
}

test(
  'touch order history swipes between products, retries the same page and resets the filter',
  { tag: '@cdp' },
  async ({ page }, info) => {
    await page.setViewportSize({ width: 320, height: 568 })
    await mobileApi(page, true)
    const calls: string[] = []
    let failed = false
    await page.route('**/api/**/myOrder/search_order*', async (route) => {
      const query = new URL(route.request().url()).searchParams
      const pageNum = Number(query.get('pageNum'))
      const status = query.get('status')
      calls.push(`${status || 'all'}:${pageNum}`)
      if (pageNum === 2 && !failed) {
        failed = true
        return route.fulfill({ status: 503, json: { code: 'A00001', msg: '第二页暂时无法读取' } })
      }
      const rows = status
        ? [order()]
        : pageNum === 1
          ? Array.from({ length: 10 }, (_, index) => order(String(901 + index)))
          : [order('910'), order('911')]
      if (!status && pageNum === 1) {
        rows[0].orderItems = [
          { ...item, count: 1 },
          {
            ...item,
            orderItemId: '402',
            spuId: '102',
            skuId: '202',
            count: 1,
            spuName: '第二款商品',
          },
        ]
      }
      return route.fulfill({
        json: success({
          list: rows,
          pages: status ? 1 : 2,
          total: status ? 1 : 12,
          pageNum,
          pageSize: 10,
        }),
      })
    })
    await page.goto('/orders')
    const cards = page.locator('.cx-order-card')
    await expect(cards).toHaveCount(10)
    const tabs = page.getByRole('navigation', { name: '订单状态' })
    expect(await tabs.evaluate((node) => node.scrollWidth <= node.clientWidth)).toBe(true)
    const goods = page.getByRole('region', { name: '订单 901 商品' })
    await goods.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }))
    const box = (await goods.boundingBox())!
    const cdp = await page.context().newCDPSession(page)
    try {
      for (let i = 0; i <= 8; i++) {
        await cdp.send('Input.dispatchTouchEvent', {
          type: i ? 'touchMove' : 'touchStart',
          touchPoints: [{ x: box.x + box.width * (0.9 - i * 0.1), y: box.y + box.height / 2 }],
        })
      }
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    } finally {
      await cdp.detach()
    }
    await expect.poll(() => goods.evaluate((el) => el.scrollLeft)).toBeGreaterThan(80)
    await expect(goods.getByRole('heading', { name: '第二款商品' })).toBeInViewport()
    await fits(page)
    await page.screenshot({ path: info.outputPath('swipe.png') })
    await page.evaluate(() => scrollTo(0, document.documentElement.scrollHeight))
    const retry = page.getByRole('button', { name: '重试加载更多订单' })
    await expect(retry).toBeVisible()
    await expect(cards).toHaveCount(10)
    await touch(retry)
    await expect(cards).toHaveCount(11)
    await expect(page.getByText('已显示全部订单')).toBeVisible()
    await touch(tabs.getByRole('button', { name: '已完成', exact: true }))
    await expect(cards).toHaveCount(1)
    expect(calls).toEqual(['all:1', 'all:2', 'all:2', '5:1'])
  },
)

test('touch order history loads on actual scroll without IntersectionObserver', async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.addInitScript(() => {
    Reflect.deleteProperty(window, 'IntersectionObserver')
  })
  await mobileApi(page, true)
  const calls: number[] = []
  await page.route('**/api/**/myOrder/search_order*', (route) => {
    const pageNum = Number(new URL(route.request().url()).searchParams.get('pageNum'))
    calls.push(pageNum)
    const list =
      pageNum === 1
        ? Array.from({ length: 10 }, (_, index) => order(String(901 + index)))
        : [order('911')]
    return route.fulfill({ json: success({ list, pages: 2, total: 11, pageNum, pageSize: 10 }) })
  })
  await page.goto('/orders')
  const cards = page.locator('.cx-order-card')
  await expect(cards).toHaveCount(10)
  await expect(page.getByRole('button', { name: '加载更多订单' })).toBeVisible()
  expect(await page.evaluate(() => typeof IntersectionObserver)).toBe('undefined')
  expect(calls).toEqual([1])
  await page.evaluate(() => scrollTo(0, document.documentElement.scrollHeight))
  await expect(cards).toHaveCount(11)
  await expect(page.getByText('已显示全部订单')).toBeVisible()
  expect(calls).toEqual([1, 2])
})

test('compact confirmations allow backing out of both cart deletion and order cancellation', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 568 })
  await mobileApi(page)
  let mutations = 0
  page.on('request', (req) => {
    if (/delete_item|\/cancel\//.test(req.url())) mutations++
  })
  const dialog = page.getByRole('dialog')
  for (const [path, action, back] of [
    ['/cart', '删除所选', '保留'],
    ['/orders', '取消订单', '返回'],
    ['/orders/901', '取消订单', '返回'],
  ]) {
    await page.goto(path)
    await touch(page.getByRole('button', { name: action, exact: true }))
    await expect(dialog).toBeVisible()
    await fits(page)
    await touch(dialog.getByRole('button', { name: back, exact: true }))
    await expect(dialog).toHaveCount(0)
  }
  expect(mutations).toBe(0)
})

test('a compact keyboard viewport keeps the cart editor above the actions and navigation', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 568 })
  await mobileApi(page)
  await page.goto('/cart')
  const quantity = page.locator('.el-input-number input')
  await touch(quantity)
  await page.setViewportSize({ width: 320, height: 290 })
  await expect(page.locator('.cart-summary')).toHaveCSS('position', 'static')
  await expect(quantity).toBeFocused()
  await quantity.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }))
  await expect(quantity).toBeInViewport({ ratio: 1 })
  await fits(page)
  await page.setViewportSize({ width: 320, height: 568 })
  await quantity.blur()
  await expect(page.locator('.cart-summary')).toHaveCSS('position', 'sticky')
  const checkout = page.getByRole('button', { name: '去结算', exact: true })
  const nav = page.locator('nav.xd-mobile')
  await expect(nav).toBeVisible()
  const buttonBox = (await checkout.boundingBox())!
  expect(buttonBox.y + buttonBox.height).toBeLessThanOrEqual((await nav.boundingBox())!.y)
})

for (const [width, height] of [
  [320, 568],
  [390, 844],
  [768, 1024],
]) {
  test(`mobile cart, checkout and TEST payment at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height })
    const api = await mobileApi(page)
    await page.goto('/cart')
    const quantity = page.locator('.cart-row .el-input-number input')
    await expect(quantity).toHaveValue('2')
    await expect(quantity).toHaveCSS('font-size', '16px')
    await touch(page.locator('.cart-row .el-input-number__increase'))
    await expect(quantity).toHaveValue('3')
    await touch(page.locator('.cart-row .el-input-number__decrease'))
    await expect(quantity).toHaveValue('2')
    expect(api.changes.map((c) => c.count)).toEqual([1, -1])
    const checkout = page.getByRole('button', { name: '去结算', exact: true })
    await touch(page.locator('.cart-item-choice'))
    await expect(checkout).toBeDisabled()
    await touch(page.locator('.cart-item-choice'))
    await expect(page.locator('.cart-total')).toContainText('¥59.80')
    await fits(page)
    await touch(checkout)
    await expect(page.locator('.quote-total')).toContainText('¥54.80')
    await fits(page)
    expect(
      (await page.locator('.checkout-shop .trade-item h3').boundingBox())!.width,
    ).toBeGreaterThan(110)
    await typeWithReducedViewport(page, page.getByLabel(/生活用品店 备注/), '轻放')
    await expect.poll(() => api.quotes.at(-1)).toMatchObject({ remarksByShop: { '1': '轻放' } })
    await touch(page.getByRole('button', { name: '提交订单', exact: true }))
    await expect(page).toHaveURL(/\/payment\/701$/)
    await expect(page.locator('.payment-order-summary')).toContainText(item.spuName)
    await touch(page.locator('.channel-list label').filter({ hasText: '余额支付' }))
    await expect(page.getByLabel('余额支付密码')).toHaveCSS('font-size', '16px')
    await touch(page.locator('.channel-list label').filter({ hasText: '微信支付' }))
    await fits(page)
    await page.screenshot({ path: info.outputPath('payment.png'), fullPage: true })
    await touch(page.getByRole('button', { name: '确认支付', exact: true }))
    await expect(page.locator('.success-message')).toContainText('支付服务已确认成功')
    await touch(page.locator('.payment-panel > a.button'))
    await expect(page.locator('.order-state')).toHaveText('待发货')
    expect(api.writes.map((w) => w.body)).toEqual([{ quoteId: 'mobile-1' }, { channel: 'WECHAT' }])
    expect(api.writes.every((w) => w.key)).toBe(true)
    expect(api.pageErrors).toEqual([])
  })

  test(`mobile order details and line-specific refund at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height })
    const api = await mobileApi(page, true)
    await page.goto('/orders')
    await touch(page.getByRole('button', { name: '已完成', exact: true }))
    await expect(page).toHaveURL(/status=5/)
    await fits(page)
    await touch(page.getByRole('link', { name: '订单详情', exact: true }))
    await expect(page).toHaveURL(/\/orders\/901$/)
    const title = page.locator('.trade-item h3')
    await expect(title).toHaveText(item.spuName)
    expect((await title.boundingBox())!.width).toBeGreaterThan(110)
    await fits(page)
    await page.screenshot({ path: info.outputPath('detail.png'), fullPage: true })
    await touch(page.getByRole('link', { name: '申请此明细售后' }))
    await expect(page.getByRole('combobox', { name: /申请明细/ })).toHaveValue('401')
    await expect(page.getByLabel('申请退款（元）')).toHaveValue('49.80')
    await typeWithReducedViewport(page, page.getByLabel('问题说明'), '杯盖破损')
    await touch(page.getByRole('button', { name: '提交售后申请' }))
    await expect(page.getByText('售后单 9301 · 订单 901', { exact: true })).toBeVisible()
    await fits(page)
    expect(api.writes).toHaveLength(1)
    expect(api.writes[0].body).toMatchObject({
      version: 7,
      description: '杯盖破损',
      items: [{ orderItemId: '401', quantity: 2, refundGoodsFee: 4980 }],
    })
    expect(api.pageErrors).toEqual([])
  })
}
