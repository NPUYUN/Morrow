import { expect, test, type Page } from '@playwright/test'
import type { Quote, QuoteInput, QuoteRecoveryStatus } from '../../src/api/trade'
import { fixtures, success } from './fixtures'

async function checkoutFixtures(
  page: Page,
  options: { availablePoints?: number; shopCount?: 1 | 2 } = {},
) {
  const availablePoints = options.availablePoints ?? 0
  const shopCount = options.shopCount ?? 1
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  const quotes: QuoteInput[] = []
  const submissions: { quoteId: string; key: string }[] = []
  let recovery: QuoteRecoveryStatus = 'VALID'
  let lastQuote: Quote
  let delayedQuoteNumber = 0
  let quoteDelay = 0
  let latestQuoteNumber = 0
  const heldQuotes = new Map<number, Promise<void>>()
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({
      status: 200,
      json: success([
        {
          addrId: '501',
          consignee: '演示收件人甲',
          mobile: '19900000001',
          province: '陕西省',
          city: '西安市',
          area: '长安区',
          addr: '演示地址甲',
          provinceId: '610000',
          cityId: '610100',
          areaId: '610116',
          postCode: '',
          isDefault: 1,
          version: 2,
          unavailableReason: null,
        },
        {
          addrId: '502',
          consignee: '演示收件人乙',
          mobile: '19900000002',
          province: '陕西省',
          city: '西安市',
          area: '雁塔区',
          addr: '演示地址乙',
          provinceId: '610000',
          cityId: '610100',
          areaId: '610113',
          postCode: '',
          isDefault: 0,
          version: 4,
          unavailableReason: null,
        },
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_product/a/shop_cart/info', (route) =>
    route.fulfill({
      status: 200,
      json: success({
        shopCarts: Array.from({ length: shopCount }, (_, index) => ({
          shopId: String(index + 1),
          shopName: `结算店铺${index + 1}`,
          shopCartItem: [
            {
              cartItemId: String(401 + index),
              spuId: '100',
              skuId: '201',
              spuName: '轻量保温杯',
              skuName: '米白色 · 500ml',
              imgUrl: '',
              count: 1,
              isChecked: 1,
              skuPriceFee: 2990,
              totalAmount: 2990,
              available: true,
              availableStock: 8,
              unavailableReason: null,
            },
          ],
        })),
        totalMoney: 2990 * shopCount,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_order/a/checkout/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/quote')) {
      quotes.push(route.request().postDataJSON() as QuoteInput)
      const quoteNumber = quotes.length
      await heldQuotes.get(quoteNumber)
      if (quoteNumber === delayedQuoteNumber && quoteDelay)
        await new Promise((resolve) => setTimeout(resolve, quoteDelay))
      const input = route.request().postDataJSON() as QuoteInput & {
        skuId?: string
        count?: number
      }
      const skuId = input.skuId || '201'
      const count = input.count || 2
      const unitPriceFee = skuId === '202' ? 3990 : 2990
      const goodsFeePerShop = count * unitPriceFee
      const pointsUsed = input.points || 0
      const fees = {
        goodsFee: goodsFeePerShop * shopCount,
        discountFee: 0,
        pointsFee: pointsUsed,
        freightFee: 0,
        payableFee: goodsFeePerShop * shopCount - pointsUsed,
      }
      const response: Quote = {
        ...fees,
        quoteId: `quote-${quoteNumber}`,
        createdAt: '2026-11-29T02:00:00Z',
        expiresAt: '2026-11-29T02:05:00Z',
        serverTime: '2026-11-29T02:00:00Z',
        availableCoupons: [],
        availablePoints,
        pointsUsed,
        allocations: Array.from({ length: shopCount }, (_, index) => {
          const allocatedPoints = index === 0 ? pointsUsed : 0
          return {
            shopId: String(index + 1),
            goodsFee: goodsFeePerShop,
            discountFee: 0,
            pointsFee: allocatedPoints,
            freightFee: 0,
            payableFee: goodsFeePerShop - allocatedPoints,
          }
        }),
        replacementOf: null,
        shops: Array.from({ length: shopCount }, (_, index) => {
          const allocatedPoints = index === 0 ? pointsUsed : 0
          return {
            shopId: String(index + 1),
            shopName: `结算店铺${index + 1}`,
            goodsFee: goodsFeePerShop,
            discountFee: 0,
            pointsFee: allocatedPoints,
            freightFee: 0,
            payableFee: goodsFeePerShop - allocatedPoints,
            items: [
              {
                skuId,
                name: '轻量保温杯',
                skuName: '米白色',
                count,
                unitPriceFee,
                itemTotalFee: count * unitPriceFee,
                imgUrl: '',
              },
            ],
          }
        }),
      }
      if (quoteNumber >= latestQuoteNumber) {
        latestQuoteNumber = quoteNumber
        lastQuote = response
      }
      try {
        await route.fulfill({ status: 200, json: success(response) })
      } catch {
        // The consumer may have aborted a stale request after a newer input arrived.
      }
    } else if (path.endsWith('/submit')) {
      submissions.push({
        quoteId: route.request().postDataJSON().quoteId,
        key: route.request().headers()['idempotency-key'],
      })
      await route.abort('failed')
    } else if (path.includes('/quotes/')) {
      await route.fulfill({
        status: 200,
        json: success({
          quote: recovery === 'VALID' ? lastQuote : null,
          status: recovery,
          trade: null,
        }),
      })
    } else throw new Error(`Unexpected checkout test request ${path}`)
  })
  return {
    quotes,
    submissions,
    setRecovery: (value: QuoteRecoveryStatus) => {
      recovery = value
    },
    delayQuote: (number: number, milliseconds: number) => {
      delayedQuoteNumber = number
      quoteDelay = milliseconds
    },
    holdQuote: (number: number) => {
      let release!: () => void
      heldQuotes.set(
        number,
        new Promise<void>((resolve) => {
          release = resolve
        }),
      )
      return () => {
        heldQuotes.delete(number)
        release()
      }
    },
  }
}

for (const shopCount of [1, 2] as const) {
  test(`points input stays usable for ${shopCount === 1 ? 'single-store' : 'cross-store'} checkout on mobile`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    const api = await checkoutFixtures(page, { availablePoints: 99, shopCount })
    await page.goto('/checkout')
    await expect.poll(() => api.quotes.length).toBe(1)
    const points = page.getByLabel('使用积分')
    await expect(points).toBeEnabled()
    await expect(page.locator('.cx-checkout-main')).toBeVisible()

    await points.fill('50')
    await expect.poll(() => api.quotes.length).toBe(2)
    expect(api.quotes[1].points).toBe(50)
    await expect(page.locator('[data-quote-id="quote-2"]')).toContainText('积分抵扣')
    await expect(page.locator('[data-quote-id="quote-2"]')).toContainText('¥0.50')
    await expect(page.locator('.cx-checkout-main')).toBeVisible()
    await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()

    await points.fill('')
    await expect.poll(() => api.quotes.length).toBe(3)
    expect(api.quotes[2]).not.toHaveProperty('points')

    await points.fill('0')
    await expect.poll(() => api.quotes.length).toBe(4)
    expect(api.quotes[3].points).toBe(0)

    await points.fill('99')
    await expect.poll(() => api.quotes.length).toBe(5)
    expect(api.quotes[4].points).toBe(99)
    await expect(page.locator('[data-quote-id="quote-5"]')).toContainText('¥0.99')

    for (const invalid of ['100', '-1', '1.5']) {
      await points.fill(invalid)
      await expect(page.locator('p.field-error[role="alert"]')).toHaveCount(1)
      await expect(points).toHaveAttribute('aria-describedby', 'checkout-points-error')
      await expect(page.locator('#checkout-points-error')).toContainText(
        invalid === '100' ? '最多可使用 99 积分' : '积分必须是非负整数',
      )
      await page.waitForTimeout(450)
      expect(api.quotes).toHaveLength(5)
      await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
    }
  })
}

test('rapid points edits ignore an older quote response and submit only the current snapshot', async ({
  page,
}) => {
  const api = await checkoutFixtures(page, { availablePoints: 99, shopCount: 2 })
  await page.goto('/checkout')
  await expect.poll(() => api.quotes.length).toBe(1)

  api.delayQuote(2, 1000)
  const points = page.getByLabel('使用积分')
  await points.fill('50')
  await expect.poll(() => api.quotes.length).toBe(2)
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()

  await points.fill('51')
  await expect.poll(() => api.quotes.length).toBe(3)
  expect(api.quotes[2].points).toBe(51)
  await expect(page.locator('[data-quote-id="quote-3"]')).toBeVisible()
  await page.waitForTimeout(1100)
  await expect(page.locator('[data-quote-id="quote-3"]')).toBeVisible()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(1)
  expect(api.submissions[0].quoteId).toBe('quote-3')
})

test('checkout invalidates changed input and sends complete ordinary/VAT invoice fields', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await expect.poll(() => api.quotes.length).toBe(1)
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeVisible()

  await page.getByRole('radio').nth(1).check()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await page.getByLabel('发票类型').selectOption('ORDINARY')
  await page.getByLabel('发票抬头', { exact: true }).fill('演示企业')
  await page.getByLabel('纳税人识别号', { exact: true }).fill('EXAMPLE123456789')
  await expect.poll(() => api.quotes.length).toBe(2)
  expect(api.quotes[1]).toMatchObject({
    addressId: '502',
    invoice: { type: 'ORDINARY', title: '演示企业', taxNumber: 'EXAMPLE123456789' },
  })
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeVisible()

  await page.getByLabel('发票类型').selectOption('VAT')
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await page.waitForTimeout(450)
  expect(api.quotes).toHaveLength(2)
  await page.getByLabel('开户银行', { exact: true }).fill('演示银行')
  await page.getByLabel('银行账户', { exact: true }).fill('000123456')
  await page.getByLabel('企业地址', { exact: true }).fill('演示注册地址')
  await page.getByLabel('企业电话', { exact: true }).fill('01000000000')
  await expect.poll(() => api.quotes.length).toBe(3)
  expect(api.quotes[2].invoice).toEqual({
    type: 'VAT',
    title: '演示企业',
    taxNumber: 'EXAMPLE123456789',
    bankName: '演示银行',
    bankAccount: '000123456',
    companyAddress: '演示注册地址',
    companyPhone: '01000000000',
  })
})

test('auto quote debounces edits, keeps the old amount disabled, and ignores a late response', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await expect.poll(() => api.quotes.length).toBe(1)
  await expect(page.locator('[data-quote-id="quote-1"]')).toBeVisible()

  api.delayQuote(2, 1300)
  await page.getByRole('radio').nth(1).check()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await expect.poll(() => api.quotes.length).toBe(2)
  await expect(page.getByText('当前金额来自上一份输入')).toBeVisible()
  await page.getByRole('radio').nth(0).check()
  await expect.poll(() => api.quotes.length).toBe(3)
  await expect(page.locator('[data-quote-id="quote-3"]')).toBeVisible()
  await page.waitForTimeout(900)
  await expect(page.locator('[data-quote-id="quote-3"]')).toBeVisible()
  expect(api.quotes[0].addressId).toBe('501')
  expect(api.quotes[1].addressId).toBe('502')
  expect(api.quotes[2].addressId).toBe('501')
})

test('unknown submission freezes new quotes and input, survives reload and retries the same key', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await expect.poll(() => api.quotes.length).toBe(1)
  await page.getByRole('radio').nth(1).check()
  await expect.poll(() => api.quotes.length).toBe(2)
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeDisabled()
  await expect(page.getByRole('radio').nth(1)).toBeDisabled()
  await expect(page.getByLabel('发票类型')).toBeDisabled()
  await expect(page.getByLabel('优惠券', { exact: true })).toBeDisabled()
  expect(api.quotes).toHaveLength(2)
  expect(api.submissions).toHaveLength(1)

  await page.reload()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeEnabled()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeDisabled()
  await expect(page.getByRole('radio').nth(1)).toBeChecked()
  await expect(page.getByRole('radio').nth(1)).toBeDisabled()
  await page.getByRole('button', { name: '重试原提交', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(2)
  expect(api.submissions[1]).toEqual(api.submissions[0])
  expect(api.quotes).toHaveLength(2)

  api.setRecovery('REJECTED')
  await page.getByRole('button', { name: '查询订单结果', exact: true }).click()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeEnabled()
  await expect(page.getByRole('radio').nth(1)).toBeEnabled()
  expect(
    await page.evaluate(() => sessionStorage.getItem('morrow.checkout.pendingSubmission')),
  ).toBeNull()
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await expect.poll(() => api.quotes.length).toBe(3)
})

test('direct quote recovery keeps its original source snapshot and same submit key after reload', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.addInitScript(() =>
    sessionStorage.setItem(
      'morrow.checkout.buyNow',
      JSON.stringify({ spuId: '100', skuId: '201', count: 3 }),
    ),
  )
  await page.goto('/checkout?source=buy-now')
  await expect.poll(() => api.quotes.length).toBe(1)
  expect(api.quotes[0]).toMatchObject({ skuId: '201', count: 3, addressId: '501' })
  expect(api.quotes[0]).not.toHaveProperty('cartItemIds')
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
  const firstKey = api.submissions[0].key

  await page.reload()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeEnabled()
  await expect(page.getByRole('heading', { name: '轻量保温杯 500ml 随行水杯' })).toBeVisible()
  await page.getByRole('button', { name: '重试原提交', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(2)
  expect(api.submissions[1].key).toBe(firstKey)
  expect(api.submissions[1].quoteId).toBe(api.submissions[0].quoteId)
  expect(api.quotes).toHaveLength(1)
})

test('an unsubmitted quote for another address is never rebound to the reloaded form', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await expect(page.locator('[data-quote-id="quote-1"]')).toBeVisible()
  await page.getByRole('radio').nth(1).check()
  await expect(page.locator('[data-quote-id="quote-2"]')).toBeVisible()
  expect(api.quotes[1].addressId).toBe('502')

  const releaseQuote = api.holdQuote(3)
  await page.reload()
  await expect.poll(() => api.quotes.length).toBe(3)
  await expect(page.getByRole('radio').nth(0)).toBeChecked()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  expect(api.quotes[2].addressId).toBe('501')
  releaseQuote()
  await expect(page.locator('[data-quote-id="quote-3"]')).toBeVisible()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(1)
  expect(api.submissions[0].quoteId).toBe('quote-3')
})

test('a late address response from the previous account cannot replace the new checkout selection', async ({
  page,
}) => {
  await checkoutFixtures(page)
  let releaseFirstAddress = () => {}
  let markFirstAddressStarted = () => {}
  const firstAddressGate = new Promise<void>((resolve) => {
    releaseFirstAddress = resolve
  })
  const firstAddressStarted = new Promise<void>((resolve) => {
    markFirstAddressStarted = resolve
  })
  let addressCalls = 0
  await page.route('**/api/mall4cloud_user/user_addr/list', async (route) => {
    addressCalls++
    if (addressCalls === 1) {
      markFirstAddressStarted()
      await firstAddressGate
      await route.fulfill({
        json: success([
          {
            addrId: '501',
            consignee: '旧账号收件人',
            mobile: '19900000001',
            province: '陕西省',
            city: '西安市',
            area: '长安区',
            addr: '旧账号地址',
            provinceId: '610000',
            cityId: '610100',
            areaId: '610116',
            postCode: '',
            isDefault: 1,
            version: 2,
            unavailableReason: null,
          },
        ]),
      })
      return
    }
    await route.fulfill({
      json: success([
        {
          addrId: '901',
          consignee: '新账号收件人',
          mobile: '19900000002',
          province: '浙江省',
          city: '杭州市',
          area: '西湖区',
          addr: '新账号地址',
          provinceId: '330000',
          cityId: '330100',
          areaId: '330106',
          postCode: '',
          isDefault: 1,
          version: 1,
          unavailableReason: null,
        },
      ]),
    })
  })
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({ json: success({ accessToken: 'consumer-b', expiresIn: 1800, sysType: 0 }) }),
  )

  await page.goto('/checkout')
  await firstAddressStarted
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page).toHaveURL('/')
  await page.goto('/login?redirect=/checkout')
  await page.getByLabel('手机号', { exact: true }).fill('19900000002')
  await page.getByLabel('密码', { exact: true }).fill('Example#123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/\/checkout$/)
  await expect(page.getByText('新账号收件人')).toBeVisible()
  await expect(page.getByRole('radio')).toHaveValue('901')

  releaseFirstAddress()
  await expect(page.getByText('旧账号收件人')).toHaveCount(0)
  await expect(page.getByRole('radio')).toHaveValue('901')
})

test('a fresh direct purchase cannot submit a valid quote left by another SKU', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/')
  await page.evaluate(() =>
    sessionStorage.setItem(
      'morrow.checkout.buyNow',
      JSON.stringify({ spuId: '100', skuId: '201', count: 1 }),
    ),
  )
  await page.goto('/checkout?source=buy-now')
  await expect(page.locator('[data-quote-id="quote-1"]')).toBeVisible()
  await page.evaluate(() =>
    sessionStorage.setItem(
      'morrow.checkout.buyNow',
      JSON.stringify({ spuId: '100', skuId: '202', count: 1 }),
    ),
  )
  const releaseQuote = api.holdQuote(2)
  await page.goto('/checkout?source=buy-now')
  await expect.poll(() => api.quotes.length).toBe(2)
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  expect(api.quotes[1]).toMatchObject({ skuId: '202', count: 1 })
  releaseQuote()
  await expect(page.locator('[data-quote-id="quote-2"]')).toBeVisible()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(1)
  expect(api.submissions[0].quoteId).toBe('quote-2')
})

for (const previousResult of ['success', 'rejected'] as const) {
  test(`a late ${previousResult} submission from the previous account preserves the new submission`, async ({
    page,
  }) => {
    await checkoutFixtures(page)
    let releasePrevious = () => {}
    let previousStarted = () => {}
    const previousGate = new Promise<void>((resolve) => {
      releasePrevious = resolve
    })
    const started = new Promise<void>((resolve) => {
      previousStarted = resolve
    })
    await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
      route.fulfill({ json: success({ accessToken: 'consumer-b', expiresIn: 1800, sysType: 0 }) }),
    )
    await page.route('**/api/mall4cloud_order/a/checkout/submit', async (route) => {
      if (route.request().headers().authorization !== 'test-session') {
        await route.abort('failed')
        return
      }
      previousStarted()
      await previousGate
      if (previousResult === 'success') {
        await route.fulfill({
          json: success({
            tradeId: '7001',
            paymentGroupId: 'previous-account-group',
            payableFee: 5980,
            expiresAt: '2026-11-29T02:05:00Z',
            status: 'PENDING',
            orders: [{ orderId: '8001', shopId: '1', payableFee: 5980 }],
          }),
        })
      } else {
        await route.fulfill({
          status: 409,
          json: {
            code: 'QUOTE_EXPIRED',
            msg: '原账号报价已过期',
            data: null,
            requestId: 'old-submit',
            details: { operationState: 'REJECTED', retryable: false },
          },
        })
      }
    })
    await page.goto('/checkout')
    await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
    await page.getByRole('button', { name: '提交订单', exact: true }).click()
    await started
    try {
      // Stay within the SPA so the old request can finish after its component is unmounted.
      await page.getByRole('button', { name: '退出登录', exact: true }).click()
      await expect(page).toHaveURL('/')
      await page.getByRole('link', { name: '亲，请登录', exact: true }).click()
      await page.getByLabel('手机号', { exact: true }).fill('19900000002')
      await page.getByLabel('密码', { exact: true }).fill('Example#123')
      await page.getByRole('button', { name: '登录', exact: true }).click()
      await expect(page).toHaveURL('/')
      await page.locator('a.cart-link').click()
      await page.getByRole('button', { name: '去结算', exact: true }).click()
      await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
      await page.getByRole('button', { name: '提交订单', exact: true }).click()
      await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
      const pending = await page.evaluate(() =>
        sessionStorage.getItem('morrow.checkout.pendingSubmission'),
      )
      expect(JSON.parse(pending || 'null').quoteId).toBe('quote-2')

      const oldResponse = page.waitForResponse(
        (response) =>
          response.url().endsWith('/checkout/submit') &&
          response.request().headers().authorization === 'test-session',
      )
      releasePrevious()
      await (await oldResponse).finished()
      await page.evaluate(
        () =>
          new Promise<void>((resolve) =>
            requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
          ),
      )
      await expect(page).toHaveURL(/\/checkout$/)
      await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
      expect(
        await page.evaluate(() => sessionStorage.getItem('morrow.checkout.pendingSubmission')),
      ).toBe(pending)
      expect(await page.evaluate(() => sessionStorage.getItem('morrow.checkout.quoteId'))).toBe(
        'quote-2',
      )
      await expect(page.getByText('原账号报价已过期', { exact: true })).toHaveCount(0)
    } finally {
      releasePrevious()
    }
  })
}
