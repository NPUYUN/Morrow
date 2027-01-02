import { expect, test, type Page, type Route } from '@playwright/test'
import { createHash } from 'node:crypto'
import { createServer } from 'node:http'
import type { Aftersale, AftersaleApply } from '../../src/api/services'
import { success } from './fixtures'

const orderDetail = {
  orderId: '7001',
  paymentGroupId: null,
  shopId: '31',
  shopName: '真实店铺',
  total: 5000,
  actualTotal: null,
  status: 6,
  version: 4,
  availableActions: ['REVIEW'],
  createTime: '2026-11-29T08:00:00Z',
  totalNum: 2,
  orderItems: [
    {
      orderItemId: '8101',
      spuId: '101',
      skuId: '201',
      spuName: '商品 A',
      skuName: '规格 A',
      count: 1,
      price: 2500,
      paidGoodsFee: 2500,
      refundedFee: 0,
      refundedQuantity: 0,
      refundableFee: 2500,
      refundableQuantity: 1,
      reviewable: true,
      appendReviewable: false,
    },
    {
      orderItemId: '8102',
      spuId: '102',
      skuId: '202',
      spuName: '商品 B',
      skuName: '规格 B',
      count: 1,
      price: 2500,
      paidGoodsFee: 2500,
      refundedFee: 0,
      refundedQuantity: 0,
      refundableFee: 2500,
      refundableQuantity: 1,
      reviewable: true,
      appendReviewable: false,
    },
  ],
}

const pendingAftersale: Aftersale = {
  aftersaleId: '9301',
  orderId: '7001',
  shopId: '31',
  status: 'PENDING_REVIEW',
  type: 'REFUND_ONLY',
  items: [{ orderItemId: '8101', quantity: 1, refundGoodsFee: 2500 }],
  refundGoodsFee: 2500,
  refundFreightFee: 0,
  refundTotalFee: 2500,
  reasonCode: 'QUALITY',
  description: '测试记录',
  evidence: [],
  createdAt: '2026-11-29T08:00:00Z',
  reviewDeadline: '2026-12-06T08:00:00Z',
  returnAddress: null,
  returnInfo: null,
  timeline: [],
  refundId: null,
  availableActions: [],
  rejectionReason: null,
  version: 1,
}

async function installConsumerApi(page: Page, submittedId?: string) {
  const calls: string[] = []
  let reviewSubmitted: Record<string, unknown> | null = null
  let submitted: Aftersale | undefined
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.route(
    (url: URL) => url.pathname.startsWith('/api/'),
    async (route: Route) => {
      const url = new URL(route.request().url())
      const path = url.pathname
      calls.push(`${route.request().method()} ${path}`)
      let data: unknown = null
      if (path.endsWith('/shop_cart/info')) data = { shopCarts: [], totalMoney: 0 }
      else if (path.endsWith('/p/myOrder/order_detail')) data = orderDetail
      else if (path.endsWith('/p/myOrder/search_order'))
        data = { list: [{ ...orderDetail }], total: 1, pages: 1, pageNum: 1, pageSize: 100 }
      else if (path.endsWith('/a/reviews/page'))
        data = { list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 }
      else if (path.endsWith('/a/reviews/content-check'))
        data = { blocked: route.request().postDataJSON().content === '含模拟拦截内容' }
      else if (path.endsWith('/a/reviews') && route.request().method() === 'POST') {
        reviewSubmitted = route.request().postDataJSON()
        data = { reviewId: '9001', ...reviewSubmitted }
      } else if (
        submittedId &&
        path.endsWith('/a/aftersales') &&
        route.request().method() === 'POST'
      ) {
        const body: AftersaleApply = route.request().postDataJSON()
        const refundGoodsFee = body.items.reduce((total, item) => total + item.refundGoodsFee, 0)
        submitted = {
          ...pendingAftersale,
          aftersaleId: submittedId,
          orderId: body.orderId,
          items: body.items,
          type: body.type,
          reasonCode: body.reasonCode,
          description: body.description,
          refundGoodsFee,
          refundFreightFee: body.refundFreightFee,
          refundTotalFee: refundGoodsFee + body.refundFreightFee,
        }
        data = submitted
      } else if (
        submitted &&
        path.endsWith(`/a/aftersales/${submitted.aftersaleId}`) &&
        route.request().method() === 'GET'
      )
        data = submitted
      else if (path.endsWith('/a/aftersales/page'))
        data = {
          list: [submitted ?? pendingAftersale],
          total: 1,
          pages: 1,
          pageNum: 1,
          pageSize: 20,
        }
      await route.fulfill({ status: 200, json: success(data) })
    },
  )
  return {
    calls,
    getReviewBody: () => reviewSubmitted,
    async expectSubmittedAftersale() {
      await expect(page).toHaveURL(`/aftersales/${submittedId}`)
      await expect(
        page.getByText(`售后单 ${submittedId} · 订单 7001`, { exact: true }),
      ).toBeVisible()
      expect(
        calls.filter((call) => call === 'POST /api/mall4cloud_order/a/aftersales'),
      ).toHaveLength(1)
      expect(calls).toContain(`GET /api/mall4cloud_order/a/aftersales/${submittedId}`)
    },
  }
}

test('real service routes use ORD/AFTER endpoints and keep a second reviewable line after review A', async ({
  page,
}) => {
  const api = await installConsumerApi(page)
  await page.goto('/orders/7001/review')
  await expect(page.getByRole('heading', { name: '商品 A' })).toBeVisible()
  await page.getByLabel('评价内容').fill('含模拟拦截内容')
  await expect(page.getByText('评价内容包含敏感词，请修改相关表述。')).toBeVisible()
  await page.getByLabel('评价内容').fill('A 行的实际评价')
  await expect(page.getByText('评价内容包含敏感词，请修改相关表述。')).toBeHidden()
  await page.getByLabel('物流评分（选填）').selectOption('4')
  await page.getByLabel('服务评分（选填）').selectOption('3')
  await page.getByRole('button', { name: '提交评价' }).click()
  await expect
    .poll(() => api.getReviewBody())
    .toMatchObject({
      orderItemId: '8101',
      logisticsRating: 4,
      serviceRating: 3,
    })
  await expect(page.getByRole('option', { name: /商品 B/ })).toBeAttached()
  await page.goto('/aftersales')
  await expect(page.getByText('售后单 9301')).toBeVisible()
  expect(api.calls.some((call) => call.includes('/member/'))).toBe(false)
})

test('my reviews only offers append when server eligibility and a real order-line association exist', async ({
  page,
}) => {
  await page.clock.setFixedTime(new Date('2026-12-01T00:00:00Z'))
  let appended = false
  let appendBody: Record<string, unknown> | null = null
  await page.route('https://cdn.example.test/review.jpg', (route) =>
    route.fulfill({
      contentType: 'image/svg+xml',
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"><rect width="1" height="1" fill="#cc432c"/></svg>',
    }),
  )
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.route(
    (url: URL) => url.pathname.startsWith('/api/'),
    async (route) => {
      const path = new URL(route.request().url()).pathname
      let data: unknown = null
      if (path.endsWith('/shop_cart/info')) data = { shopCarts: [], totalMoney: 0 }
      else if (path.endsWith('/a/reviews/content-check')) data = { blocked: false }
      else if (path.endsWith('/a/reviews/page'))
        data = {
          list: [
            {
              reviewId: '9101',
              spuId: '101',
              nickname: '会员',
              avatarUrl: null,
              rating: 5,
              content: '主评',
              images: ['https://cdn.example.test/review.jpg'],
              createdAt: '2026-11-29T08:00:00Z',
              merchantReply: null,
              appendContent: appended ? '真实追加内容' : null,
              likeCount: 0,
              liked: false,
              orderItemId: '8101',
              status: 'APPROVED',
              rejectionReason: null,
              rewardEligible: false,
              rewardGranted: false,
              canAppend: !appended,
              appendDeadline: '2026-12-10T08:00:00Z',
              version: 1,
              appendImages: [],
              appendCreatedAt: appended ? '2026-11-30T09:00:00Z' : null,
              anonymous: false,
            },
            {
              reviewId: '9102',
              spuId: '102',
              nickname: '会员',
              avatarUrl: null,
              rating: 4,
              content: '已经追加',
              images: [],
              createdAt: '2026-11-29T08:00:00Z',
              merchantReply: null,
              appendContent: '追加内容',
              likeCount: 0,
              liked: false,
              orderItemId: '8102',
              status: 'APPROVED',
              rejectionReason: null,
              rewardEligible: false,
              rewardGranted: false,
              canAppend: true,
              appendDeadline: '2026-12-10T08:00:00Z',
              version: 2,
              appendImages: [],
              appendCreatedAt: '2026-11-30T08:00:00Z',
              anonymous: false,
            },
          ],
          total: 2,
          pages: 1,
          pageNum: 1,
          pageSize: 20,
        }
      else if (path.endsWith('/p/myOrder/order_detail'))
        data = {
          ...orderDetail,
          availableActions: ['APPEND_REVIEW'],
          orderItems: orderDetail.orderItems.map((row) => ({ ...row, reviewable: false })),
        }
      else if (path.endsWith('/a/reviews/9101/append')) {
        appendBody = route.request().postDataJSON()
        expect(route.request().headers()['idempotency-key']).toBeTruthy()
        appended = true
        data = {
          reviewId: '9101',
          orderItemId: '8101',
          appendContent: '真实追加内容',
          appendImages: [],
          appendCreatedAt: '2026-11-30T09:00:00Z',
          canAppend: false,
          appendDeadline: '2026-12-10T08:00:00Z',
          version: 2,
        }
      } else if (path.endsWith('/p/myOrder/search_order'))
        data = {
          list:
            new URL(route.request().url()).searchParams.get('pageNum') === '2'
              ? [{ ...orderDetail, orderItems: orderDetail.orderItems }]
              : Array.from({ length: 100 }, (_, index) => ({
                  ...orderDetail,
                  orderId: String(6000 + index),
                  orderItems: [
                    { ...orderDetail.orderItems[0], orderItemId: String(20000 + index) },
                  ],
                })),
          total: 101,
          pages: 2,
          pageNum: Number(new URL(route.request().url()).searchParams.get('pageNum') || '1'),
          pageSize: 100,
        }
      await route.fulfill({ status: 200, json: success(data) })
    },
  )

  await page.goto('/account/reviews')
  await expect(page.getByText('主评', { exact: true })).toBeVisible()
  await expect(page.locator('.service-review-images img')).toHaveCount(1)
  await expect(page.locator('.service-review-images img')).toHaveJSProperty('naturalWidth', 1)
  await expect(page.getByRole('link', { name: '追加评价' })).toHaveCount(1)
  await expect(page.getByText('已追加')).toBeVisible()
  await expect(page.getByRole('link', { name: '追加评价' })).toHaveAttribute(
    'href',
    '/orders/7001/review?append=9101',
  )
  await page.getByRole('link', { name: '追加评价' }).click()
  await page.getByLabel('追加内容').fill('真实追加内容')
  await page.getByRole('button', { name: '提交追加评价' }).click()
  await expect
    .poll(() => appendBody)
    .toEqual({ content: '真实追加内容', imageFileIds: [], version: 1 })
  await page.goto('/account/reviews')
  await expect(page.getByText('真实追加内容', { exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '追加评价' })).toHaveCount(0)
  await page.goto('/orders/7001/review?append=9101')
  await expect(page.getByText('该评价已追加或已超过追评期限。')).toBeVisible()
})

test('my reviews can navigate beyond the first page without requesting a member aggregate', async ({
  page,
}) => {
  const api = await installConsumerApi(page)
  await page.route('**/api/mall4cloud_product/a/reviews/page*', async (route) => {
    const pageNum = Number(new URL(route.request().url()).searchParams.get('pageNum') || 1)
    await route.fulfill({
      json: success({
        list: [
          {
            reviewId: String(9200 + pageNum),
            spuId: '101',
            orderItemId: '8101',
            content: `第${pageNum}页评价`,
            rating: 5,
            status: 'PENDING',
            createdAt: '2026-11-30T08:00:00Z',
            images: [],
            appendImages: [],
            canAppend: false,
            appendDeadline: '2026-12-10T08:00:00Z',
          },
        ],
        total: 21,
        pages: 2,
        pageNum,
        pageSize: 20,
      }),
    })
  })
  await page.goto('/account/reviews')
  await expect(page.getByText('第1页评价')).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page).toHaveURL(/page=2/)
  await expect(page.getByText('第2页评价')).toBeVisible()
  await expect(page.getByText('第1页评价')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '下一页' })).toBeDisabled()
  await page.getByRole('button', { name: '上一页' }).click()
  await expect(page.getByText('第1页评价')).toBeVisible()
  expect(api.calls.some((call) => call.includes('/member/'))).toBe(false)
})

test('FILE upload uses the signed storage PUT without mall credentials, then completes with a key', async ({
  page,
  baseURL,
}) => {
  const proofBytes = Buffer.from([137, 80, 78, 71])
  const observed: {
    ticketBody: Record<string, unknown> | null
    completeKey: string | undefined
    storagePutHeaders: Record<string, string> | null
    storagePutBytes: Buffer | null
    storageResponseAllowOrigin: string | undefined
    preflightSeen: boolean
  } = {
    ticketBody: null,
    completeKey: undefined,
    storagePutHeaders: null,
    storagePutBytes: null,
    storageResponseAllowOrigin: undefined,
    preflightSeen: false,
  }
  if (!baseURL) throw new Error('Signed upload test requires a configured application URL')
  const appOrigin = new URL(baseURL).origin
  const storageServer = createServer((request, response) => {
    response.setHeader('Access-Control-Allow-Origin', appOrigin)
    if (request.method === 'OPTIONS') {
      observed.preflightSeen = true
      response.setHeader('Access-Control-Allow-Methods', 'PUT')
      response.setHeader('Access-Control-Allow-Headers', 'content-type')
      response.setHeader('Access-Control-Max-Age', '60')
      response.writeHead(204).end()
      return
    }
    const chunks: Buffer[] = []
    request.on('data', (chunk: Buffer) => chunks.push(chunk))
    request.on('end', () => {
      observed.storagePutHeaders = request.headers as Record<string, string>
      observed.storagePutBytes = Buffer.concat(chunks)
      observed.storageResponseAllowOrigin = response
        .getHeader('Access-Control-Allow-Origin')
        ?.toString()
      response.writeHead(200).end()
    })
  })
  await new Promise<void>((resolve) => storageServer.listen(0, '127.0.0.1', resolve))
  const storageAddress = storageServer.address()
  if (!storageAddress || typeof storageAddress === 'string')
    throw new Error('Storage fixture failed to bind')
  const uploadUrl = `http://127.0.0.1:${storageAddress.port}/signed-put`

  try {
    await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
    await page.route(
      (url: URL) => url.pathname.startsWith('/api/'),
      async (route) => {
        const url = new URL(route.request().url())
        const path = url.pathname
        let data: unknown = null
        if (path.endsWith('/shop_cart/info')) data = { shopCarts: [], totalMoney: 0 }
        else if (path.endsWith('/p/myOrder/order_detail')) data = orderDetail
        else if (path.endsWith('/upload-ticket')) {
          observed.ticketBody = route.request().postDataJSON()
          data = {
            fileId: '9401',
            uploadUrl,
            method: 'PUT',
            headers: { 'Content-Type': 'image/png' },
            expiresAt: new Date(Date.now() + 60_000).toISOString(),
            maxSize: 10 * 1024 * 1024,
          }
        } else if (path.endsWith('/9401/complete')) {
          observed.completeKey = route.request().headers()['idempotency-key']
          data = {
            fileId: '9401',
            url: 'https://cdn.example.test/review.png',
            contentType: 'image/png',
            size: proofBytes.length,
            status: 'READY',
          }
        }
        await route.fulfill({ status: 200, json: success(data) })
      },
    )

    await page.goto('/orders/7001/review')
    await page.getByLabel('评价图片').setInputFiles({
      name: 'proof.png',
      mimeType: 'image/png',
      buffer: proofBytes,
    })

    await expect(page.getByText('proof.png · 已上传')).toBeVisible()
    expect(observed.ticketBody).toMatchObject({ scene: 'REVIEW', fileName: 'proof.png', size: 4 })
    expect((observed.ticketBody?.sha256 as string) || '').toMatch(/^[0-9a-f]{64}$/)
    expect(observed.storagePutBytes).toEqual(proofBytes)
    expect(observed.storagePutHeaders?.origin).toBe(appOrigin)
    expect(observed.storageResponseAllowOrigin).toBe(appOrigin)
    expect(observed.storagePutHeaders?.['content-type']).toBe('image/png')
    expect(observed.storagePutHeaders?.authorization).toBeUndefined()
    expect(observed.storagePutHeaders?.cookie).toBeUndefined()
    expect(observed.completeKey).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
  } finally {
    await new Promise<void>((resolve, reject) =>
      storageServer.close((error) => (error ? reject(error) : resolve())),
    )
  }
})

test('unknown historical refund amounts stay unavailable and cannot submit', async ({ page }) => {
  const api = await installConsumerApi(page)
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail?**', (route) =>
    route.fulfill({
      status: 200,
      json: success({
        ...orderDetail,
        status: 2,
        availableActions: [],
        fees: null,
        invoice: null,
        remarks: null,
        unavailableReasons: { fees: '历史订单缺少可核验的结算费用快照' },
        orderItems: orderDetail.orderItems.map((item) => ({
          ...item,
          paidGoodsFee: null,
          refundedFee: null,
          refundedQuantity: null,
          refundableFee: null,
          refundableQuantity: null,
          afterSaleUnavailableReason: '金额与数量未知，暂不能申请售后',
        })),
      }),
    }),
  )
  await page.route('**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility', (route) =>
    route.fulfill({
      json: success({
        orderId: '7001',
        version: 4,
        serverTime: '2026-11-29T08:00:00Z',
        deadline: null,
        refundableFreightFee: 0,
        items: [
          {
            orderItemId: '8101',
            spuId: '101',
            name: '商品 A',
            imgUrl: '',
            refundableFee: null,
            refundableQuantity: null,
            allowedTypes: [],
            sevenDayEligible: false,
            reasonOptions: [],
            unavailableReason: '金额与数量未知，暂不能申请售后',
          },
        ],
      }),
    }),
  )
  await page.goto('/aftersales/apply/7001')
  await expect(page.getByRole('heading', { name: '当前没有可申请售后的明细' })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交售后申请' })).toBeDisabled()
  expect(api.calls.some((call) => call === 'POST /api/mall4cloud_order/a/aftersales')).toBe(false)
})

test('returns use the selected line eligibility and submit the eligibility version', async ({
  page,
}) => {
  const api = await installConsumerApi(page, '9301')
  const reasonOptions = [
    { code: 'CHANGE_MIND', label: '不想要了', requiresEvidence: false, allowRefundFreight: false },
  ]
  await page.route('**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility', (route) =>
    route.fulfill({
      json: success({
        orderId: '7001',
        version: 7,
        serverTime: '2026-11-29T08:00:00Z',
        deadline: '2026-12-06T08:00:00Z',
        refundableFreightFee: 0,
        items: [
          {
            orderItemId: '8101',
            spuId: '101',
            name: '商品 A',
            imgUrl: '',
            refundableFee: 1200,
            refundableQuantity: 1,
            allowedTypes: ['REFUND_ONLY', 'RETURN_REFUND'],
            sevenDayEligible: true,
            reasonOptions,
            unavailableReason: null,
          },
          {
            orderItemId: '8102',
            spuId: '102',
            name: '商品 B',
            imgUrl: '',
            refundableFee: 2000,
            refundableQuantity: 1,
            allowedTypes: ['REFUND_ONLY'],
            sevenDayEligible: false,
            reasonOptions,
            unavailableReason: null,
          },
        ],
      }),
    }),
  )

  await page.goto('/aftersales/apply/7001?item=8102')
  const type = page.getByRole('combobox', { name: /售后类型/ })
  await expect(type).toBeVisible()
  await expect(page.getByRole('combobox', { name: /申请明细/ })).toHaveValue('8102')
  await expect(type.getByRole('option', { name: '退货退款' })).toHaveCount(0)
  await page.getByRole('combobox', { name: /申请明细/ }).selectOption('8101')
  await type.selectOption('RETURN_REFUND')
  await expect(page.getByRole('combobox', { name: /原因/ }).locator('option:checked')).toHaveText(
    '七天无理由退货',
  )
  const submit = page.waitForRequest(
    (request) => request.method() === 'POST' && request.url().endsWith('/a/aftersales'),
  )
  await page.getByRole('button', { name: '提交售后申请' }).click()
  expect((await submit).postDataJSON()).toMatchObject({
    type: 'RETURN_REFUND',
    reasonCode: 'CHANGE_MIND',
    version: 7,
    items: [{ orderItemId: '8101', quantity: 1, refundGoodsFee: 1200 }],
  })
  await api.expectSubmittedAftersale()
})

test('an unavailable requested aftersale line never silently switches to another line', async ({
  page,
}) => {
  const api = await installConsumerApi(page, '9304')
  const reasonOptions = [
    { code: 'QUALITY', label: '商品质量问题', requiresEvidence: false, allowRefundFreight: false },
  ]
  await page.route('**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility', (route) =>
    route.fulfill({
      json: success({
        orderId: '7001',
        version: 8,
        serverTime: '2026-11-29T08:00:00Z',
        deadline: null,
        refundableFreightFee: 0,
        items: [
          {
            orderItemId: '8101',
            spuId: '101',
            name: '商品 A',
            imgUrl: '',
            refundableFee: null,
            refundableQuantity: null,
            allowedTypes: [],
            sevenDayEligible: false,
            reasonOptions: [],
            unavailableReason: '本订单明细没有剩余可退金额',
          },
          {
            orderItemId: '8102',
            spuId: '102',
            name: '商品 B',
            imgUrl: '',
            refundableFee: 2500,
            refundableQuantity: 1,
            allowedTypes: ['REFUND_ONLY'],
            sevenDayEligible: false,
            reasonOptions,
            unavailableReason: null,
          },
        ],
      }),
    }),
  )
  await page.goto('/aftersales/apply/7001?item=8101')
  const line = page.getByRole('combobox', { name: /申请明细/ })
  const submit = page.getByRole('button', { name: '提交售后申请' })
  await expect(line).toHaveValue('8101')
  await expect(line.getByRole('option', { name: /商品 A（当前不可申请）/ })).toHaveAttribute(
    'disabled',
    '',
  )
  await expect(page.getByRole('alert')).toContainText('本订单明细没有剩余可退金额')
  await expect(submit).toBeDisabled()
  expect(api.calls.some((call) => call === 'POST /api/mall4cloud_order/a/aftersales')).toBe(false)

  await line.selectOption('8102')
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(submit).toBeEnabled()
  const request = page.waitForRequest(
    (value) => value.method() === 'POST' && value.url().endsWith('/a/aftersales'),
  )
  await submit.click()
  expect((await request).postDataJSON()).toMatchObject({
    version: 8,
    items: [{ orderItemId: '8102', quantity: 1, refundGoodsFee: 2500 }],
  })
  await api.expectSubmittedAftersale()
})

test('without a requested line, the first eligible aftersale line remains the default', async ({
  page,
}) => {
  const api = await installConsumerApi(page, '9302')
  await page.route('**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility', (route) =>
    route.fulfill({
      json: success({
        orderId: '7001',
        version: 9,
        serverTime: '2026-11-29T08:00:00Z',
        deadline: null,
        refundableFreightFee: 0,
        items: [
          {
            orderItemId: '8101',
            spuId: '101',
            name: '商品 A',
            imgUrl: '',
            refundableFee: null,
            refundableQuantity: null,
            allowedTypes: [],
            sevenDayEligible: false,
            reasonOptions: [],
            unavailableReason: '暂不可申请',
          },
          {
            orderItemId: '8102',
            spuId: '102',
            name: '商品 B',
            imgUrl: '',
            refundableFee: 0,
            refundableQuantity: 1,
            allowedTypes: ['REFUND_ONLY'],
            sevenDayEligible: false,
            reasonOptions: [
              {
                code: 'QUALITY',
                label: '商品质量问题',
                requiresEvidence: false,
                allowRefundFreight: false,
              },
            ],
            unavailableReason: null,
          },
        ],
      }),
    }),
  )
  await page.goto('/aftersales/apply/7001')
  const line = page.getByRole('combobox', { name: /申请明细/ })
  await expect(line).toHaveValue('8102')
  await expect(page.getByLabel('申请退款（元）')).toHaveValue('0.00')
  const request = page.waitForRequest(
    (value) => value.method() === 'POST' && value.url().endsWith('/a/aftersales'),
  )
  await page.getByRole('button', { name: '提交售后申请' }).click()
  expect((await request).postDataJSON()).toMatchObject({
    items: [{ orderItemId: '8102', quantity: 1, refundGoodsFee: 0 }],
  })
  await expect(page.getByRole('alert')).toHaveCount(0)
  await api.expectSubmittedAftersale()
})

test('pending aftersale recovery reuses the original line and zero-fee request body', async ({
  page,
}) => {
  const api = await installConsumerApi(page, '9303')
  const body = {
    orderId: '7001',
    items: [{ orderItemId: '8101', quantity: 1, refundGoodsFee: 0 }],
    type: 'REFUND_ONLY',
    reasonCode: 'QUALITY',
    description: '原售后申请',
    refundFreightFee: 0,
    evidenceFileIds: [],
    version: 7,
  }
  const key = 'service-aftersale-recovery-key-001'
  const tokenScope = createHash('sha256').update('test-session').digest('hex').slice(0, 24)
  await page.addInitScript(
    ({ storageKey, intent }) => {
      sessionStorage.setItem(storageKey, JSON.stringify(intent))
    },
    {
      storageKey: 'morrow.serviceWrite.aftersale-apply.7001.' + tokenScope,
      intent: { body, key, state: 'UNKNOWN' },
    },
  )
  await page.goto('/aftersales/apply/7001?item=8102')
  const line = page.getByRole('combobox', { name: /申请明细/ })
  await expect(line).toHaveValue('8101')
  await expect(line).toBeDisabled()
  await expect(page.getByText(/正在恢复上次未确认的申请/)).toBeVisible()
  const request = page.waitForRequest(
    (value) => value.method() === 'POST' && value.url().endsWith('/a/aftersales'),
  )
  await page.getByRole('button', { name: '提交售后申请' }).click()
  const sent = await request
  expect(sent.headers()['idempotency-key']).toBe(key)
  expect(sent.postDataJSON()).toEqual(body)
  await api.expectSubmittedAftersale()
  expect(api.calls.some((call) => call.includes('aftersale-eligibility'))).toBe(false)
})

test('failed aftersale qualification read does not expose a submit action', async ({ page }) => {
  const api = await installConsumerApi(page)
  await page.route('**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility', (route) =>
    route.fulfill({
      status: 503,
      json: { code: 'A00001', msg: '售后资格暂时无法读取', data: null },
    }),
  )
  await page.goto('/aftersales/apply/7001?item=8101')
  await expect(page.getByRole('heading', { name: '内容暂时无法加载' })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交售后申请' })).toHaveCount(0)
  expect(api.calls.some((call) => call === 'POST /api/mall4cloud_order/a/aftersales')).toBe(false)
})

test('duplicate or foreign eligibility lines cannot be used for a new aftersale', async ({
  page,
}) => {
  const api = await installConsumerApi(page)
  for (const extraId of ['8101', '9999']) {
    await page.route(
      '**/api/mall4cloud_order/a/orders/7001/aftersale-eligibility',
      (route) =>
        route.fulfill({
          json: success({
            orderId: '7001',
            version: 10,
            serverTime: '2026-11-29T08:00:00Z',
            deadline: null,
            refundableFreightFee: 0,
            items: ['8101', extraId].map((orderItemId) => ({
              orderItemId,
              spuId: '101',
              name: '商品 A',
              imgUrl: '',
              refundableFee: 2500,
              refundableQuantity: 1,
              allowedTypes: ['REFUND_ONLY'],
              sevenDayEligible: false,
              reasonOptions: [
                {
                  code: 'QUALITY',
                  label: '商品质量问题',
                  requiresEvidence: false,
                  allowRefundFreight: false,
                },
              ],
              unavailableReason: null,
            })),
          }),
        }),
      { times: 1 },
    )
    await page.goto('/aftersales/apply/7001?item=' + extraId)
    await expect(page.getByRole('heading', { name: '内容暂时无法加载' })).toBeVisible()
    await expect(page.getByRole('button', { name: '提交售后申请' })).toHaveCount(0)
  }
  expect(api.calls.some((call) => call === 'POST /api/mall4cloud_order/a/aftersales')).toBe(false)
})
