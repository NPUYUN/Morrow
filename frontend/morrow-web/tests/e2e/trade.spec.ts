import { test, expect, type Page } from '@playwright/test'
import { resolve } from 'node:path'
import { fixtures, success } from './fixtures'

function contract(value: any) {
  if (value && typeof value === 'object') {
    if ('quoteId' in value && 'shops' in value)
      value = {
        createdAt: new Date().toISOString(),
        serverTime: new Date().toISOString(),
        availableCoupons: [],
        availablePoints: 0,
        pointsUsed: 0,
        allocations: [],
        replacementOf: null,
        ...value,
      }
    if ('paymentGroupId' in value && 'channels' in value)
      value = {
        tradeId: '601',
        currency: 'CNY',
        version: 1,
        orderIds: ['901'],
        ...value,
      }
    if ('tradeId' in value && !('channels' in value))
      value = {
        orders: [{ orderId: '901', shopId: '1', payableFee: 5480 }],
        ...value,
      }
    if ('orderItems' in value)
      value = {
        orderId: '901',
        shopId: '1',
        paymentGroupId: '701',
        version: 1,
        availableActions: value.status === 1 ? ['PAY', 'CANCEL_UNPAID'] : [],
        ...value,
      }
    if ('list' in value)
      value = {
        ...value,
        list: value.list.map((row: any) =>
          row.orderItems
            ? {
                orderId: '901',
                shopId: '1',
                paymentGroupId: '701',
                version: 1,
                availableActions: row.status === 1 ? ['PAY', 'CANCEL_UNPAID'] : [],
                ...row,
              }
            : row,
        ),
      }
  }
  return success(value)
}

async function tradeFixtures(page: Page) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  const quoteInputs: unknown[] = [],
    submitKeys: string[] = [],
    paymentKeys: string[] = []
  let loseSubmitResponse = false,
    losePaymentResponse = false
  let lastQuote: any = null
  let paymentState = 'PENDING',
    orderState = 1
  const item = {
    orderItemId: '401',
    spuId: '100',
    spuName: '轻量保温杯 500ml 随行水杯',
    skuName: '米白色 · 500ml',
    count: 2,
    price: 2990,
  }
  await page.route(
    (url) =>
      url.pathname.startsWith('/api/') &&
      (/\/checkout\//.test(url.pathname) ||
        /\/payment\//.test(url.pathname) ||
        /\/myOrder\//.test(url.pathname) ||
        url.pathname.endsWith('/user_addr/list')),
    async (route) => {
      const request = route.request(),
        url = new URL(request.url())
      let data: unknown
      if (url.pathname.endsWith('/user_addr/list'))
        data = [
          {
            addrId: '501',
            consignee: '测试收件人',
            mobile: '13800000000',
            province: '陕西省',
            city: '西安市',
            area: '长安区',
            addr: '测试路 1 号',
            provinceId: '610000',
            cityId: '610100',
            areaId: '610116',
            postCode: '',
            isDefault: 1,
            version: 1,
            unavailableReason: null,
          },
        ]
      else if (url.pathname.endsWith('/checkout/quote')) {
        quoteInputs.push(request.postDataJSON())
        data = {
          quoteId: 'quote-1',
          expiresAt: new Date(Date.now() + 300000).toISOString(),
          shops: [
            {
              shopId: '1',
              shopName: '生活用品店',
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
              goodsFee: 5980,
              discountFee: 1000,
              pointsFee: 0,
              freightFee: 500,
              payableFee: 5480,
            },
          ],
          goodsFee: 5980,
          discountFee: 1000,
          pointsFee: 0,
          freightFee: 500,
          payableFee: 5480,
        }
      } else if (url.pathname.includes('/checkout/quotes/')) {
        data = { quote: lastQuote, status: 'VALID', trade: null }
      } else if (url.pathname.endsWith('/checkout/submit')) {
        submitKeys.push(request.headers()['idempotency-key'])
        if (loseSubmitResponse) {
          loseSubmitResponse = false
          await route.abort('failed')
          return
        }
        data = {
          tradeId: '601',
          paymentGroupId: '701',
          payableFee: 5480,
          status: 'PENDING',
          expiresAt: new Date(Date.now() + 300000).toISOString(),
        }
      } else if (url.pathname.endsWith('/attempts') && request.method() === 'POST') {
        paymentKeys.push(request.headers()['idempotency-key'])
        if (losePaymentResponse) {
          losePaymentResponse = false
          await route.abort('failed')
          return
        }
        data = {
          attemptId: '801',
          status: paymentState,
          action: { type: 'QR', url: 'weixin://test-payment/801' },
        }
      } else if (url.pathname.includes('/attempts/'))
        data = { attemptId: '801', status: paymentState }
      else if (url.pathname.includes('/groups/'))
        data = {
          paymentGroupId: '701',
          status: paymentState,
          payableFee: 5480,
          expiresAt: new Date(Date.now() + 300000).toISOString(),
          serverTime: new Date().toISOString(),
          channels: [
            { code: 'WECHAT', enabled: true, mode: 'TEST' },
            { code: 'BALANCE', enabled: true, mode: 'TEST' },
            { code: 'ALIPAY', enabled: false, mode: 'SANDBOX', unavailableReason: '渠道未配置' },
          ],
        }
      else if (url.pathname.endsWith('/search_order'))
        data = {
          list: [
            {
              orderId: '901',
              shopName: '生活用品店',
              status: orderState,
              actualTotal: 5480,
              createTime: '2026-11-28T00:00:00Z',
              orderItems: [item],
            },
          ],
          pages: 1,
          total: 1,
        }
      else if (url.pathname.includes('/cancel/')) {
        orderState = 6
        data = null
      } else if (url.pathname.endsWith('/order_detail'))
        data = {
          shopName: '生活用品店',
          status: orderState,
          total: 5980,
          totalNum: 2,
          createTime: '2026-11-28T00:00:00Z',
          orderItems: [item],
          orderAddr: {
            consignee: '测试收件人',
            mobile: '13800000000',
            province: '陕西省',
            city: '西安市',
            area: '长安区',
            addr: '测试路 1 号',
          },
        }
      if (url.pathname.endsWith('/checkout/quote')) lastQuote = contract(data).data
      await route.fulfill({ json: contract(data) })
    },
  )
  return {
    quoteInputs,
    submitKeys,
    paymentKeys,
    loseSubmit: () => {
      loseSubmitResponse = true
    },
    losePayment: () => {
      losePaymentResponse = true
    },
    setPayment: (state: string) => {
      paymentState = state
    },
  }
}

test('checkout uses server fees and preserves idempotency after lost submit response', async ({
  page,
}) => {
  const fixture = await tradeFixtures(page)
  await page.goto('/checkout')
  await expect(page.locator('.quote-total')).toContainText('¥54.80')
  fixture.loseSubmit()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
  await expect(page.getByRole('radio', { name: /测试收件人/ })).toBeDisabled()
  await page.reload()
  await expect(page.getByText('订单提交结果尚未确认', { exact: false })).toBeVisible()
  await page.getByRole('button', { name: '重试原提交', exact: true }).click()
  await expect(page).toHaveURL(/payment\/701$/)
  expect(fixture.submitKeys).toHaveLength(2)
  expect(fixture.submitKeys[0]).toBe(fixture.submitKeys[1])
  expect(fixture.quoteInputs).toHaveLength(1)
  expect(fixture.quoteInputs[0]).not.toHaveProperty('payableFee')
})

test('changing invoice or remarks automatically requotes before order submission', async ({
  page,
}) => {
  await tradeFixtures(page)
  await page.goto('/checkout')
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
  await page.getByLabel('生活用品店 备注', { exact: true }).fill('请勿放快递柜')
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
})

test('late quotes cannot replace newer fees and incomplete invoice blocks submission', async ({
  page,
}) => {
  const fixture = await tradeFixtures(page)
  await page.goto('/checkout')
  await expect(page.locator('.quote-total')).toContainText('54.80')
  const pending: { data: any; release: () => void }[] = []
  await page.route('**/api/**/checkout/quote', async (route) => {
    const input = route.request().postDataJSON()
    await new Promise<void>((release) => pending.push({ data: input, release }))
    await route.fulfill({
      json: contract({
        quoteId: 'quote-' + input.remarksByShop['1'],
        expiresAt: new Date(Date.now() + 300000).toISOString(),
        goodsFee: 5980,
        discountFee: 0,
        pointsFee: 0,
        freightFee: 0,
        payableFee: input.remarksByShop['1'] === '第二次' ? 5000 : 5100,
        shops: [{ shopId: '1', shopName: '生活用品店', items: [] }],
      }),
    })
  })
  const remark = page.getByLabel('生活用品店 备注', { exact: true })
  await remark.fill('第一次')
  await expect.poll(() => pending.length).toBe(1)
  await expect(page.locator('.quote-total')).toContainText('54.80')
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await remark.fill('第二次')
  await expect.poll(() => pending.length).toBe(2)
  pending[1].release()
  await expect(page.locator('.quote-total')).toContainText('50.00')
  pending[0].release()
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
  await page.getByLabel('发票类型', { exact: true }).selectOption('VAT')
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  await expect(page.getByRole('alert')).toContainText('发票')
  expect(fixture.submitKeys).toHaveLength(0)
})

test('a successful attempt still waits for authoritative group confirmation', async ({ page }) => {
  await tradeFixtures(page)
  await page.route('**/api/**/groups/701/attempts', (route) =>
    route.fulfill({ json: contract({ attemptId: '801', status: 'SUCCEEDED' }) }),
  )
  await page.route('**/api/**/attempts/801', (route) =>
    route.fulfill({ json: contract({ attemptId: '801', status: 'SUCCEEDED' }) }),
  )
  await page.goto('/payment/701')
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect(page.locator('.payment-heading [role="status"]')).toContainText('支付处理中')
  await expect(page.locator('main')).not.toContainText('支付结果已确认')
})

test('quotation keeps fields editable while submission waits for the latest response', async ({
  page,
}) => {
  await tradeFixtures(page)
  let release!: () => void
  const gate = new Promise<void>((resolve) => {
    release = resolve
  })
  await page.route('**/api/**/checkout/quote', async (route) => {
    await gate
    await route.fallback()
  })
  const started = page.waitForRequest((request) => request.url().endsWith('/checkout/quote'))
  await page.goto('/checkout')
  await started
  try {
    await expect(page.getByRole('radio', { name: /测试收件人/ })).toBeEnabled()
    await expect(page.getByLabel('发票类型', { exact: true })).toBeEnabled()
    await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeDisabled()
  } finally {
    release()
  }
  await expect(page.getByRole('button', { name: '提交订单', exact: true })).toBeEnabled()
})

test('payment unknown state never becomes success until server confirms it', async ({ page }) => {
  const fixture = await tradeFixtures(page)
  await page.goto('/payment/701')
  await expect(page.getByRole('button', { name: '确认支付', exact: true })).toBeEnabled()
  fixture.setPayment('UNKNOWN')
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect(page.locator('.payment-heading [role="status"]')).toContainText('支付结果待确认')
  await expect(page.getByRole('button', { name: '确认支付', exact: true })).toBeDisabled()
  fixture.setPayment('SUCCEEDED')
  await page.getByRole('button', { name: '查询支付结果', exact: true }).click()
  await expect(page.locator('.payment-heading [role="status"]')).toContainText('支付成功')
})

test('unexpected payment statuses lock channels and never permit a new attempt', async ({
  page,
}) => {
  const fixture = await tradeFixtures(page)
  await page.goto('/payment/701')
  await expect(page.getByRole('button', { name: '确认支付', exact: true })).toBeEnabled()
  fixture.setPayment('UNRECOGNIZED')
  await page.getByRole('button', { name: '查询支付结果', exact: true }).click()
  await expect(page.locator('.payment-heading [role="status"]')).toContainText('支付结果待确认')
  await expect(page.getByRole('button', { name: '确认支付', exact: true })).toBeDisabled()
  await expect(page.getByRole('radio', { name: /余额支付/ })).toBeDisabled()
  expect(fixture.paymentKeys).toHaveLength(0)
})

test('lost payment response keeps the channel and retries with the same key', async ({ page }) => {
  const fixture = await tradeFixtures(page)
  await page.goto('/payment/701')
  await page.getByRole('radio', { name: /余额支付/ }).check()
  await page.getByLabel('余额支付密码').fill('Payment#123')
  fixture.losePayment()
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect(page.getByRole('alert')).toBeVisible()
  await expect(page.getByRole('radio', { name: /余额支付/ })).toBeDisabled()
  await page.reload()
  await expect(page.getByRole('radio', { name: /余额支付/ })).toBeChecked()
  await page.getByLabel('余额支付密码').fill('Payment#123')
  await expect(page.getByRole('radio', { name: /微信支付/ })).toBeDisabled()
  await Promise.all([
    page.waitForResponse(
      (response) =>
        response.url().endsWith('/groups/701/attempts') && response.request().method() === 'POST',
    ),
    page.getByRole('button', { name: '继续查询本次支付', exact: true }).click(),
  ])
  await expect(page.getByRole('button', { name: '等待付款', exact: true })).toBeDisabled()
  expect(fixture.paymentKeys).toHaveLength(2)
  expect(fixture.paymentKeys[0]).toBe(fixture.paymentKeys[1])
})

test('pending payment retains the server QR action after status queries', async ({ page }) => {
  await tradeFixtures(page)
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/payment/701')
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect(page.getByRole('img', { name: '支付二维码', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '查询支付结果', exact: true }).click()
  await expect(page.getByRole('img', { name: '支付二维码', exact: true })).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, 0))
  await page.screenshot({
    path: resolve('test-results/visual/e2e/payment-qr-390.png'),
    fullPage: true,
  })
})

test('order cancellation is confirmed and refreshed from the server', async ({ page }) => {
  await tradeFixtures(page)
  await page.goto('/orders')
  await expect(page.locator('.order-state')).toHaveText('待付款')
  await page.getByRole('button', { name: '取消订单', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认', exact: true }).click()
  await expect(page.locator('.order-state')).toHaveText('已关闭')
  await page.getByRole('link', { name: '订单详情', exact: true }).click()
  await expect(page.getByRole('heading', { name: '已关闭', exact: true })).toBeVisible()
})

test('trade states render at desktop and narrow widths', async ({ page }) => {
  await tradeFixtures(page)
  for (const width of [1366, 390]) {
    await page.setViewportSize({ width, height: width < 760 ? 844 : 900 })
    for (const [route, name] of [
      ['/checkout', 'checkout'],
      ['/payment/701', 'payment'],
      ['/orders', 'orders'],
      ['/orders/901', 'order-detail'],
    ]) {
      await page.goto(route)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await expect(page.locator('.detail-loading')).toHaveCount(0)
      if (name === 'checkout') await expect(page.locator('.quote-total')).toContainText('¥54.80')
      await expect
        .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), {
          message: `${route} at ${width}px`,
        })
        .toBeTruthy()
      await page.evaluate(() => window.scrollTo(0, 0))
      await page.screenshot({
        path: resolve('test-results/visual/e2e', `${name}-${width}.png`),
        fullPage: true,
      })
    }
  }
})
