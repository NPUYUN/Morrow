import { expect, test, type Locator, type Page, type Route } from '@playwright/test'
import { failure, fixtures, success } from './fixtures'

test.use({ isMobile: true, hasTouch: true })

const orderId = '901'
const detailPath = '**/api/mall4cloud_order/p/myOrder/order_detail*'
const cancelPath = `**/api/mall4cloud_order/a/orders/${orderId}/cancel-paid`

function paidOrder(
  cancelRefundStatus: 'PENDING' | 'REFUNDING' | 'COMPLETED' | 'FAILED' | null = null,
) {
  const cancelled = cancelRefundStatus !== null
  return {
    orderId,
    paymentGroupId: '701',
    shopId: '11',
    shopName: '合成测试店铺',
    total: 5980,
    totalNum: 2,
    actualTotal: 5480,
    actualTotalUnavailableReason: null,
    paymentUnavailableReason: null,
    afterSaleEligible: true,
    refundableFee: 4980,
    refundableQuantity: 2,
    afterSaleUnavailableReason: null,
    isPayed: 1,
    status: cancelled ? 6 : 2,
    version: 4,
    availableActions: cancelled ? [] : ['CANCEL_PAID'],
    createTime: '2026-12-20T02:00:00Z',
    payTime: '2026-12-20T02:05:00Z',
    orderItems: [
      {
        orderItemId: '401',
        spuId: '101',
        skuId: '201',
        spuName: '合成测试商品',
        skuName: '标准规格',
        pic: '',
        count: 2,
        price: 2990,
        spuTotalAmount: 5980,
        paidGoodsFee: 4980,
        refundedFee: 0,
        refundedQuantity: 0,
        refundableFee: 4980,
        refundableQuantity: 2,
        afterSaleUnavailableReason: null,
        reviewable: false,
        appendReviewable: false,
      },
    ],
    cancelRefundStatus,
    fees: { goodsFee: 5980, discountFee: 500, pointsFee: 0, freightFee: 500, payableFee: 5480 },
    allocations: [],
    remarks: '',
    invoice: { type: 'NONE' },
    orderAddr: {
      consignee: '合成收件人',
      mobile: '19900000000',
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '合成测试地址',
      postCode: '',
      unavailableReason: null,
    },
    logistics: {
      carrierCode: null,
      carrierName: null,
      trackingNumber: null,
      mode: null,
      status: 'UNAVAILABLE',
      events: [],
      updatedAt: null,
      unavailableReason: '订单尚未发货。',
    },
    unavailableReasons: {},
  }
}

type CancelRequest = { body: unknown; key: string | undefined }

async function installApi(page: Page) {
  await fixtures(page)
  const tokenKey = test.info().config.metadata.standaloneConsumer
    ? 'morrow.consumer.accessToken'
    : 'morrow.accessToken'
  await page.addInitScript(
    (key) => sessionStorage.setItem(key, 'mobile-cancellation-fixture'),
    tokenKey,
  )

  let current = paidOrder()
  const requests: CancelRequest[] = []
  let respond: (route: Route) => Promise<void> = async (route) => {
    current = paidOrder('REFUNDING')
    return route.fulfill({
      json: success({
        orderId,
        status: 2,
        refundId: '801',
        paymentGroupId: '701',
        requiresRequote: false,
        replacementQuoteId: null,
        operationState: 'PROCESSING',
      }),
    })
  }

  await page.route(detailPath, (route) => route.fulfill({ json: success(current) }))
  await page.route(cancelPath, async (route) => {
    requests.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    await respond(route)
  })

  return {
    requests,
    setOrder(value: ReturnType<typeof paidOrder>) {
      current = value
    },
    setCancelResponse(handler: typeof respond) {
      respond = handler
    },
  }
}

async function touch(control: Locator) {
  await expect(control).toBeEnabled()
  await control.evaluate((node) =>
    node.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }),
  )
  await expect
    .poll(() =>
      control.evaluate((node) => {
        const box = node.getBoundingClientRect()
        return box.width >= 44 && box.height >= 44
      }),
    )
    .toBe(true)
  await control.tap()
}

async function fits(page: Page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
    .toBe(true)
}

async function waitForStableTouchTarget(control: Locator) {
  await expect
    .poll(() =>
      control.evaluate(
        (node) =>
          new Promise<boolean>((resolve) => {
            let previous = node.getBoundingClientRect()
            let stableFrames = 0
            let frames = 0
            const check = () => {
              const current = node.getBoundingClientRect()
              const stable =
                Math.abs(current.x - previous.x) <= 0.1 &&
                Math.abs(current.y - previous.y) <= 0.1 &&
                Math.abs(current.width - previous.width) <= 0.1 &&
                Math.abs(current.height - previous.height) <= 0.1
              stableFrames = stable ? stableFrames + 1 : 0
              previous = current
              frames++
              if (stableFrames >= 2 || frames >= 30) resolve(stableFrames >= 2)
              else requestAnimationFrame(check)
            }
            requestAnimationFrame(check)
          }),
      ),
    )
    .toBe(true)
}

async function confirmCancellation(page: Page) {
  await touch(page.getByRole('button', { name: '取消并退款', exact: true }))
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('取消全部未发货商品')
  await touch(dialog.getByRole('button', { name: '确认取消', exact: true }))
}

test('320px and 390px detail keeps money readable and paid cancellation touchable', async ({
  page,
}) => {
  await installApi(page)
  for (const width of [320, 390]) {
    await page.setViewportSize({ width, height: 700 })
    await page.goto(`/orders/${orderId}`)
    const amounts = page.locator('.order-amounts')
    await expect(amounts).toContainText('商品金额')
    await expect(amounts).toContainText('¥59.80')
    await expect(amounts).toContainText('实付金额')
    await expect(amounts).toContainText('¥54.80')
    const cancel = page.getByRole('button', { name: '取消并退款', exact: true })
    await waitForStableTouchTarget(cancel)
    const target = await cancel.evaluate((node) => {
      const element = node as HTMLElement
      const bounds = element.getBoundingClientRect()
      const hit = document.elementFromPoint(
        bounds.left + bounds.width / 2,
        bounds.top + bounds.height / 2,
      )
      return {
        width: element.offsetWidth,
        height: element.offsetHeight,
        hit: hit === element || element.contains(hit),
      }
    })
    const box = await cancel.boundingBox()
    expect(target.width).toBeGreaterThanOrEqual(44)
    expect(target.height).toBeGreaterThanOrEqual(44)
    expect(target.hit).toBe(true)
    expect(box?.x).toBeGreaterThanOrEqual(0)
    expect((box?.x || 0) + (box?.width || 0)).toBeLessThanOrEqual(width)
    await fits(page)
  }
})

test('paid cancellation requires confirmation and repeated touches create one request', async ({
  page,
}) => {
  const api = await installApi(page)
  await page.setViewportSize({ width: 320, height: 700 })
  await page.goto(`/orders/${orderId}`)
  const cancel = page.getByRole('button', { name: '取消并退款', exact: true })
  await cancel.evaluate((node) => node.scrollIntoView({ block: 'center', behavior: 'instant' }))

  await cancel.dispatchEvent('click')
  await cancel.dispatchEvent('click')
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('取消全部未发货商品')
  expect(api.requests).toHaveLength(0)
  await touch(dialog.getByRole('button', { name: '确认取消', exact: true }))
  await expect(page.getByTestId('paid-cancel-status')).toContainText('退款处理中')
  expect(api.requests).toHaveLength(1)
  expect(api.requests[0].body).toEqual({ version: 4, reason: '消费者取消已付未发货订单' })
  expect(api.requests[0].key).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
})

test('unknown cancellation stays unconfirmed and a user retry reuses the original request key', async ({
  page,
}) => {
  const api = await installApi(page)
  let calls = 0
  api.setCancelResponse(async (route) => {
    calls++
    if (calls === 1) {
      return route.fulfill({
        status: 503,
        json: failure('A00001', '取消结果暂时无法确认', 'UNKNOWN'),
      })
    }
    api.setOrder(paidOrder('COMPLETED'))
    return route.fulfill({
      json: success({
        orderId,
        status: 6,
        refundId: '801',
        paymentGroupId: '701',
        requiresRequote: false,
        replacementQuoteId: null,
        operationState: 'COMPLETED',
      }),
    })
  })
  await page.setViewportSize({ width: 390, height: 760 })
  await page.goto(`/orders/${orderId}`)
  await confirmCancellation(page)
  await expect(page.getByTestId('paid-cancel-status')).toContainText('结果待确认')
  expect(api.requests).toHaveLength(1)

  await page.reload()
  await expect(page.getByTestId('paid-cancel-status')).toContainText('结果待确认')
  await confirmCancellation(page)
  await expect(page.getByTestId('paid-cancel-status')).toContainText('退款成功')
  expect(api.requests).toHaveLength(2)
  expect(api.requests[1]).toEqual(api.requests[0])
})

for (const [state, expected] of [
  ['PENDING', '退款等待处理'],
  ['REFUNDING', '退款处理中'],
  ['COMPLETED', '退款成功'],
  ['FAILED', '退款未完成'],
] as const) {
  test(`order detail displays the server refund projection ${state}`, async ({ page }) => {
    const api = await installApi(page)
    api.setOrder(paidOrder(state))
    await page.setViewportSize({ width: 390, height: 760 })
    await page.goto(`/orders/${orderId}`)
    await expect(page.getByTestId('paid-cancel-status')).toContainText(expected)
    expect(api.requests).toHaveLength(0)
  })
}
