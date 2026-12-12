import { expect, test } from '@playwright/test'
import type { OrderDetail, PaymentAttempt, PaymentGroup } from '../../src/api/trade'
import { fixtures, success } from './fixtures'

test('an attempt success stays pending until the payment group confirms settlement', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => {
    sessionStorage.setItem('morrow.accessToken', 'test-session')
    sessionStorage.setItem('morrow.payment.attempt.PG9001', 'ATT9001')
    sessionStorage.setItem(
      'morrow.payment.intent.PG9001',
      JSON.stringify({ channel: 'WECHAT', uncertain: false }),
    )
  })
  let groupReads = 0
  let attemptCreates = 0
  const group: PaymentGroup = {
    paymentGroupId: 'PG9001',
    tradeId: '8001',
    status: 'PENDING',
    payableFee: 5000,
    currency: 'CNY',
    expiresAt: '2026-11-29T02:30:00Z',
    serverTime: '2026-11-29T02:00:00Z',
    version: 1,
    channels: [
      { code: 'WECHAT', enabled: true, mode: 'TEST' },
      { code: 'ALIPAY', enabled: true, mode: 'TEST' },
    ],
    orderIds: ['9001'],
  }
  const attempt: PaymentAttempt = {
    attemptId: 'ATT9001',
    paymentGroupId: 'PG9001',
    status: 'SUCCEEDED',
    channel: 'WECHAT',
    expiresAt: '2026-11-29T02:30:00Z',
  }
  const order: OrderDetail = {
    orderId: '9001',
    paymentGroupId: 'PG9001',
    shopId: '31',
    shopName: '课程装备店',
    total: 5000,
    actualTotal: null,
    actualTotalUnavailableReason: '订单尚未支付',
    paymentUnavailableReason: '未付款订单尚无实付分摊',
    afterSaleEligible: false,
    refundableFee: null,
    refundableQuantity: null,
    afterSaleUnavailableReason: '订单尚未支付',
    status: 1,
    version: 1,
    availableActions: ['PAY'],
    createTime: '2026-11-29T02:00:00Z',
    orderItems: [
      {
        orderItemId: '9101',
        spuId: '1001',
        skuId: '10011',
        spuName: '课程资料包',
        skuName: '标准版',
        pic: '',
        count: 1,
        price: 5000,
        spuTotalAmount: 5000,
        paidGoodsFee: null,
        refundedFee: null,
        refundedQuantity: null,
        refundableFee: null,
        refundableQuantity: null,
        afterSaleUnavailableReason: '订单尚未支付',
        reviewable: false,
        appendReviewable: false,
      },
    ],
    totalNum: 1,
    cancelRefundStatus: null,
    isPayed: null,
    fees: null,
    allocations: [],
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
      unavailableReason: '该测试订单尚无物流记录',
    },
    orderAddr: null,
    payTime: null,
    deliveryTime: null,
    finallyTime: null,
    cancelTime: null,
    unavailableReasons: {
      fees: '测试未提供费用快照',
      allocations: '测试未提供逐行分摊快照',
      orderAddr: '测试未提供成交地址快照',
      invoice: '测试未提供发票快照',
      remarks: '测试未提供备注快照',
    },
  }
  await page.route('**/api/mall4cloud_payment/a/payment/groups/PG9001', async (route) => {
    groupReads++
    await route.fulfill({
      status: 200,
      json: success({ ...group, status: groupReads > 1 ? 'SUCCEEDED' : 'PENDING' }),
    })
  })
  await page.route('**/api/mall4cloud_payment/a/payment/attempts/ATT9001', (route) =>
    route.fulfill({ status: 200, json: success(attempt) }),
  )
  await page.route('**/api/mall4cloud_payment/a/payment/groups/PG9001/attempts', async (route) => {
    attemptCreates++
    await route.fulfill({ status: 200, json: success(attempt) })
  })
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ status: 200, json: success(order) }),
  )

  await page.goto('/payment/PG9001')
  await expect(page.locator('.payment-heading [role="status"]')).toHaveText('支付处理中')
  await expect(page.getByText('支付服务已确认成功。')).toHaveCount(0)
  await expect(page.locator('.payment-summary')).toContainText('课程资料包')
  await expect(page.locator('.payment-summary a')).toHaveAttribute('href', '/orders/9001')
  await expect(page.getByRole('radio').first()).toBeDisabled()
  await expect(page.getByRole('radio').nth(1)).toBeDisabled()
  expect(attemptCreates).toBe(0)

  await page.getByRole('button', { name: '查询支付结果', exact: true }).click()
  await expect(page.getByText('支付服务已确认成功。')).toBeVisible()
  expect(groupReads).toBeGreaterThanOrEqual(2)
  expect(attemptCreates).toBe(0)
})

test('a closed attempt does not close its pending group and retry gets a fresh intent', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => {
    sessionStorage.setItem('morrow.accessToken', 'test-session')
    sessionStorage.setItem('morrow.payment.attempt.PG9002', 'ATT-CLOSED')
    sessionStorage.setItem(
      'morrow.idempotency.payment-PG9002',
      JSON.stringify({
        fingerprint: '{"channel":"WECHAT","previousAttemptId":null,"revision":0}',
        key: 'closed-attempt-original-key',
        state: 'COMPLETED',
      }),
    )
  })
  const group: PaymentGroup = {
    paymentGroupId: 'PG9002',
    tradeId: '8002',
    status: 'PENDING',
    payableFee: 5000,
    currency: 'CNY',
    expiresAt: '2026-11-29T02:30:00Z',
    serverTime: '2026-11-29T02:00:00Z',
    version: 1,
    channels: [{ code: 'WECHAT', enabled: true, mode: 'TEST' }],
    orderIds: [],
  }
  const keys: string[] = []
  await page.route('**/api/mall4cloud_payment/a/payment/groups/PG9002', (route) =>
    route.fulfill({ status: 200, json: success(group) }),
  )
  await page.route('**/api/mall4cloud_payment/a/payment/attempts/*', (route) => {
    const id = new URL(route.request().url()).pathname.split('/').at(-1)!
    return route.fulfill({
      status: 200,
      json: success({
        attemptId: id,
        paymentGroupId: 'PG9002',
        status: id === 'ATT-CLOSED' ? 'CLOSED' : 'PENDING',
        channel: 'WECHAT',
        expiresAt: group.expiresAt,
      }),
    })
  })
  await page.route('**/api/mall4cloud_payment/a/payment/groups/PG9002/attempts', (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    return route.fulfill({
      status: 200,
      json: success({
        attemptId: 'ATT-NEW',
        paymentGroupId: 'PG9002',
        status: 'PENDING',
        channel: 'WECHAT',
        expiresAt: group.expiresAt,
      }),
    })
  })
  await page.goto('/payment/PG9002')
  await expect(page.locator('.payment-heading [role="status"]')).toHaveText('待支付')
  await expect(page.getByText('支付组已关闭。重新报价资格由支付服务确认。')).toHaveCount(0)
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect.poll(() => keys.length).toBe(1)
  expect(keys[0]).not.toBe('closed-attempt-original-key')
  await expect(page.getByRole('button', { name: '等待付款', exact: true })).toBeDisabled()
})
