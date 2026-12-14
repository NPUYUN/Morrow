import { expect, test, type Page } from '@playwright/test'
import { failure, fixtures, success } from './fixtures'
const application = {
  aftersaleId: '81',
  orderId: '71',
  shopId: '77',
  status: 'REFUNDING',
  type: 'REFUND_ONLY',
  items: [],
  refundGoodsFee: 1000,
  refundFreightFee: 0,
  refundTotalFee: 1000,
  reasonCode: 'OTHER',
  description: '合成退款测试',
  evidence: [],
  createdAt: '2026-12-03T01:00:00Z',
  reviewDeadline: '2026-12-05T01:00:00Z',
  returnAddress: null,
  returnInfo: null,
  timeline: [],
  refundId: '91',
  availableActions: [],
  rejectionReason: null,
  version: 3,
}
const refund = {
  refundId: '91',
  aftersaleId: '81',
  orderId: '71',
  amountFee: 1000,
  currency: 'CNY',
  channel: 'ALIPAY',
  status: 'UNKNOWN',
  completedAt: null,
  failureReason: null,
  version: 1,
}
async function setup(page: Page) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.route('**/api/mall4cloud_order/a/aftersales/81', (route) =>
    route.fulfill({ json: success(application) }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(null) }),
  )
}
for (const [status, label] of [
  ['PENDING', '等待退款处理'],
  ['PROCESSING', '退款处理中'],
  ['SUCCEEDED', '退款成功'],
  ['FAILED', '退款未完成'],
  ['UNKNOWN', '退款结果待确认'],
])
  test(`refund ${status} follows the payment service and only permits reading`, async ({
    page,
  }) => {
    await setup(page)
    const methods: string[] = []
    await page.route('**/api/mall4cloud_payment/a/refunds/91', (route) => {
      methods.push(route.request().method())
      return route.fulfill({
        json: success({
          ...refund,
          status,
          completedAt: status === 'SUCCEEDED' ? '2026-12-03T01:10:00Z' : null,
        }),
      })
    })
    await page.goto('/aftersales/81')
    const panel = page.getByRole('region', { name: '退款结果', exact: true })
    await expect(panel.getByRole('status')).toHaveText(label!)
    await expect(panel).toContainText('¥10.00')
    if (status !== 'SUCCEEDED') {
      await panel.getByRole('button', { name: '查询最新结果', exact: true }).click()
      await expect.poll(() => methods.length).toBe(2)
    }
    expect(methods.every((method) => method === 'GET')).toBe(true)
    await expect(page.getByRole('button', { name: '重试退款', exact: true })).toHaveCount(0)
  })

test('foreign refund information stays hidden and read errors can retry without breaking aftersale detail', async ({
  page,
}) => {
  await setup(page)
  let ready = false
  await page.route('**/api/mall4cloud_payment/a/refunds/91', (route) =>
    route.fulfill({ json: success({ ...refund, refundId: ready ? '91' : '92' }) }),
  )
  await page.goto('/aftersales/81')
  const panel = page.getByRole('region', { name: '退款结果', exact: true })
  await expect(panel.getByRole('alert')).toContainText('退款信息尚未确认')
  await expect(panel.getByText('¥10.00', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: '处理进度', exact: true })).toBeVisible()
  ready = true
  await panel.getByRole('button', { name: '重新查询退款', exact: true }).click()
  await expect(panel.getByRole('status')).toHaveText('退款结果待确认')
})

test('a delayed old refund cannot replace a different aftersale and its result', async ({
  page,
}) => {
  await setup(page)
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let seen = false
  await page.route('**/api/mall4cloud_payment/a/refunds/91', async (route) => {
    seen = true
    await pending
    await route.fulfill({ json: success({ ...refund, status: 'SUCCEEDED' }) }).catch(() => {})
  })
  await page.route('**/api/mall4cloud_order/a/aftersales/82', (route) =>
    route.fulfill({
      json: success({ ...application, aftersaleId: '82', orderId: '72', refundId: '92' }),
    }),
  )
  await page.route('**/api/mall4cloud_payment/a/refunds/92', (route) =>
    route.fulfill({
      json: success({ ...refund, refundId: '92', aftersaleId: '82', orderId: '72' }),
    }),
  )
  await page.goto('/aftersales/81')
  await expect.poll(() => seen).toBe(true)
  await page.goto('/aftersales/82')
  await expect(
    page.getByRole('region', { name: '退款结果', exact: true }).getByRole('status'),
  ).toHaveText('退款结果待确认')
  release()
  await expect(page.getByText('退款成功', { exact: true })).toHaveCount(0)
})

test('missing refund permission remains readable as an error at narrow width', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 900 })
  await setup(page)
  await page.route('**/api/mall4cloud_payment/a/refunds/91', (route) =>
    route.fulfill({ status: 404, json: failure('NOT_FOUND', '未找到退款记录') }),
  )
  await page.goto('/aftersales/81')
  await expect(
    page.getByRole('region', { name: '退款结果', exact: true }).getByRole('alert'),
  ).toHaveText('未找到退款记录')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('a refund identifier created after the first read appears without replacing the original aftersale', async ({
  page,
}) => {
  await setup(page)
  let ready = false
  const methods: string[] = []
  await page.route('**/api/mall4cloud_order/a/aftersales/81', (route) => {
    methods.push(route.request().method())
    return route.fulfill({
      json: success({ ...application, refundId: ready ? '91' : null, version: ready ? 4 : 3 }),
    })
  })
  await page.route('**/api/mall4cloud_payment/a/refunds/91', (route) => {
    methods.push(route.request().method())
    return route.fulfill({ json: success(refund) })
  })
  await page.goto('/aftersales/81')
  await expect(page.getByRole('button', { name: '刷新进度', exact: true })).toBeVisible()
  await expect(page.getByRole('region', { name: '退款结果', exact: true })).toHaveCount(0)
  ready = true
  const panel = page.getByRole('region', { name: '退款结果', exact: true })
  await expect(panel.getByRole('status')).toHaveText('退款结果待确认', { timeout: 12000 })
  expect(methods.every((method) => method === 'GET')).toBe(true)
  expect(new URL(page.url()).pathname).toBe('/aftersales/81')
})

test('an external refund settlement updates the existing result while retaining its original identity', async ({
  page,
}) => {
  await setup(page)
  let resolved = false
  await page.route('**/api/mall4cloud_payment/a/refunds/91', (route) =>
    route.fulfill({
      json: success({
        ...refund,
        status: resolved ? 'SUCCEEDED' : 'UNKNOWN',
        completedAt: resolved ? '2026-12-03T01:10:00Z' : null,
      }),
    }),
  )
  await page.goto('/aftersales/81')
  const panel = page.getByRole('region', { name: '退款结果', exact: true })
  await expect(panel.getByRole('status')).toHaveText('退款结果待确认')
  resolved = true
  await expect(panel.getByRole('status')).toHaveText('退款成功', { timeout: 12000 })
  await expect(panel).toContainText('¥10.00')
  expect(new URL(page.url()).pathname).toBe('/aftersales/81')
})
