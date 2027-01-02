import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, request } from '../api/client'
import { managementApi } from './management-api'

vi.mock('../api/client', async () => {
  const actual = await vi.importActual<typeof import('../api/client')>('../api/client')
  return { ...actual, request: vi.fn() }
})

const time = '2026-12-03T02:00:00Z'
const permissions = {
  sysType: 1,
  tenantId: '2001',
  employeeId: '1001',
  roleIds: ['3001'],
  menus: [],
  permissions: [
    'aftersale:read',
    'aftersale:review',
    'review:read',
    'review:reply',
    'shop:read',
    'shop:write',
  ],
  permissionVersion: 4,
}
const aftersale = {
  aftersaleId: '9101',
  orderId: '9001',
  shopId: '2001',
  status: 'PENDING_REVIEW',
  type: 'RETURN_REFUND',
  items: [{ orderItemId: '9201', quantity: 2, refundGoodsFee: 29900 }],
  refundGoodsFee: 29900,
  refundFreightFee: 800,
  refundTotalFee: 30700,
  reasonCode: 'QUALITY',
  description: '外包装破损，请核验。',
  evidence: [
    {
      fileId: '9301',
      url: 'https://private.example/expired-signature',
      thumbnailUrl: null,
      contentType: 'image/jpeg',
      size: 1024,
      status: 'PROCESSING',
      expiresAt: null,
    },
  ],
  inspectionEvidence: [
    {
      fileId: '9310',
      url: 'https://private.example/inspection-signature',
      thumbnailUrl: null,
      contentType: 'image/jpeg',
      size: 2048,
      status: 'READY',
      expiresAt: time,
    },
  ],
  createdAt: time,
  reviewDeadline: time,
  returnAddress: null,
  returnInfo: null,
  timeline: [
    {
      time,
      code: 'APPLICATION_SUBMITTED',
      title: '提交申请',
      content: '说明',
      actorType: 'CONSUMER',
    },
  ],
  refundId: null,
  availableActions: [],
  rejectionReason: null,
  version: 2,
}
const review = {
  reviewId: '9401',
  spuId: '9501',
  nickname: '匿名用户',
  avatarUrl: null,
  rating: 5,
  content: '课程内容完整，图片与实物一致。',
  images: ['https://files.example/review-main.jpg'],
  createdAt: time,
  merchantReply: null,
  appendContent: null,
  likeCount: 0,
  liked: false,
  orderItemId: '9201',
  status: 'APPROVED',
  rejectionReason: null,
  rewardEligible: true,
  rewardGranted: false,
  canAppend: true,
  appendDeadline: time,
  version: 3,
  appendImages: [],
  appendCreatedAt: null,
  anonymous: true,
}

describe('merchant and platform management API adapters', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('checks the live role session and rejects a mismatched sysType', async () => {
    vi.mocked(request).mockResolvedValueOnce(permissions)
    await expect(
      managementApi.permissions('merchant', { sessionId: 'merchant-token' }),
    ).resolves.toMatchObject({
      sysType: 1,
      tenantId: '2001',
      permissions: permissions.permissions,
    })
    vi.mocked(request).mockResolvedValueOnce({ ...permissions, sysType: 2, tenantId: '0' })
    await expect(
      managementApi.permissions('merchant', { sessionId: 'platform-token' }),
    ).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    } satisfies Partial<ApiError>)
  })

  it('maps merchant aftersale page, detail and versioned actions to exact routes', async () => {
    vi.mocked(request)
      .mockResolvedValueOnce({ list: [aftersale], total: 1, pages: 1, pageNum: 1, pageSize: 20 })
      .mockResolvedValueOnce(aftersale)
      .mockResolvedValueOnce({ ...aftersale, status: 'WAIT_RETURN', version: 3 })
      .mockResolvedValueOnce({ ...aftersale, status: 'REFUNDING', version: 4 })
    const context = { sessionId: 'merchant-token' }
    const page = await managementApi.aftersalePage(
      { pageNum: 1, pageSize: 20, keyword: '9001', status: 'PENDING_REVIEW' },
      context,
    )
    expect(page.list[0].refundTotalFee).toBe(30700)
    expect(page.list[0].evidence[0]).toMatchObject({ status: 'PROCESSING', url: null })
    expect(page.list[0].inspectionEvidence[0]).toMatchObject({
      fileId: '9310',
      status: 'READY',
      url: 'https://private.example/inspection-signature',
    })
    await managementApi.aftersale('9101', context)
    await managementApi.reviewAftersale(
      '9101',
      { version: 2, decision: 'APPROVE', reason: '' },
      'review-key-123456789',
      context,
    )
    await managementApi.inspectAftersale(
      '9101',
      {
        received: true,
        resellable: false,
        receivedQuantities: [{ orderItemId: '9201', quantity: 2, resellableQuantity: 1 }],
        evidenceFileIds: [],
        remark: '一件已拆封',
        version: 3,
      },
      'inspect-key-123456',
      context,
    )
    expect(vi.mocked(request).mock.calls.map(([method, path]) => [method, path])).toEqual([
      ['GET', '/mall4cloud_order/m/aftersales/page'],
      ['GET', '/mall4cloud_order/m/aftersales/9101'],
      ['POST', '/mall4cloud_order/m/aftersales/9101/review'],
      ['POST', '/mall4cloud_order/m/aftersales/9101/inspect'],
    ])
    expect(vi.mocked(request).mock.calls[2][2]).toMatchObject({
      data: { version: 2, decision: 'APPROVE', reason: '' },
      expectedSession: 'merchant-token',
      headers: { 'Idempotency-Key': 'review-key-123456789' },
    })
    expect(vi.mocked(request).mock.calls[3][2]).toMatchObject({
      data: {
        version: 3,
        receivedQuantities: [{ orderItemId: '9201', quantity: 2, resellableQuantity: 1 }],
      },
      expectedSession: 'merchant-token',
      headers: { 'Idempotency-Key': 'inspect-key-123456' },
    })
  })

  it('reads a mixed page including a 41-character zero settlement and never sends it to payment', async () => {
    const settlementId = 'zero-3b5e673a-c671-4105-81d7-f31a0c41382b'
    const settled = {
      ...aftersale,
      aftersaleId: '9104',
      status: 'COMPLETED',
      items: [{ orderItemId: '9204', quantity: 1, refundGoodsFee: 0 }],
      refundGoodsFee: 0,
      refundFreightFee: 0,
      refundTotalFee: 0,
      refundId: settlementId,
    }
    expect(settlementId).toHaveLength(41)
    vi.mocked(request).mockResolvedValueOnce({
      list: [
        aftersale,
        { ...aftersale, aftersaleId: '9102', refundId: 'zero-auth-900' },
        { ...aftersale, aftersaleId: '9103', refundId: '9223372036854775807' },
        settled,
      ],
      total: 4,
      pages: 1,
      pageNum: 1,
      pageSize: 20,
    })
    const page = await managementApi.aftersalePage(
      { pageNum: 1, pageSize: 20 },
      { sessionId: 'merchant-token' },
    )
    expect(page.list.map((row) => row.refundId)).toEqual([
      null,
      'zero-auth-900',
      '9223372036854775807',
      settlementId,
    ])
    const context = { sessionId: 'merchant-token' }
    vi.mocked(request).mockResolvedValueOnce(settled)
    await expect(managementApi.aftersale(settled.aftersaleId, context)).resolves.toMatchObject({
      refundId: settlementId,
    })
    for (const reference of ['zero-auth-900', settlementId]) {
      await expect(managementApi.merchantRefund(reference, context)).rejects.toMatchObject({
        code: 'INVALID_RESPONSE',
      })
      await expect(
        managementApi.retryRefund(reference, 1, 'retry-key-123456789', context),
      ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    }
    expect(vi.mocked(request)).toHaveBeenCalledTimes(2)
  })

  it('rejects arbitrary refund references without weakening other ID fields', () => {
    for (const refundId of [
      'zero-',
      'zero-../other',
      'zero-a/b',
      'zero-' + 'a'.repeat(81),
      '9'.repeat(41),
      '9223372036854775808',
      '3b5e673a-c671-4105-81d7-f31a0c41382b',
    ]) {
      expect(() => managementApi.parseAftersale({ ...aftersale, refundId })).toThrow(ApiError)
    }
    expect(() => managementApi.parseAftersale({ ...aftersale, shopId: 'zero-auth-900' })).toThrow(
      ApiError,
    )
  })

  it('reads and writes the shop singleton return address with the service version', async () => {
    const address = {
      addrId: '7101',
      version: 3,
      consignee: '店铺收件人',
      mobile: '13800000000',
      provinceId: '1001',
      cityId: '1002',
      areaId: '1003',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '校区收货处 1 号',
      isDefault: 1 as const,
      postCode: '710000',
    }
    vi.mocked(request).mockResolvedValueOnce(address).mockResolvedValueOnce(address)
    const context = { sessionId: 'merchant-token' }
    await expect(managementApi.returnAddress(context)).resolves.toMatchObject({
      addrId: '7101',
      version: 3,
    })
    const { addrId: _addrId, ...write } = address
    await managementApi.saveReturnAddress(write, context)
    expect(vi.mocked(request).mock.calls.map(([method, path]) => [method, path])).toEqual([
      ['GET', '/mall4cloud_multishop/m/return-address'],
      ['PUT', '/mall4cloud_multishop/m/return-address'],
    ])
    expect(vi.mocked(request).mock.calls[1][2]).toMatchObject({
      data: { version: 3, provinceId: '1001', cityId: '1002', areaId: '1003' },
      expectedSession: 'merchant-token',
    })
    expect(vi.mocked(request).mock.calls[1][2]?.headers?.['Idempotency-Key']).toBeUndefined()
  })

  it('adapts merchant and platform review endpoints and sends the merchant reply idempotency key', async () => {
    vi.mocked(request)
      .mockResolvedValueOnce({ list: [review], total: 1, pages: 1, pageNum: 1, pageSize: 20 })
      .mockResolvedValueOnce(review)
      .mockResolvedValueOnce({ ...review, merchantReply: '感谢反馈。', version: 4 })
      .mockResolvedValueOnce({
        list: [{ ...review, status: 'PENDING' }],
        total: 1,
        pages: 1,
        pageNum: 1,
        pageSize: 20,
      })
      .mockResolvedValueOnce({ ...review, status: 'PENDING' })
      .mockResolvedValueOnce({ ...review, status: 'APPROVED', version: 4 })
    const context = { sessionId: 'admin-token' }
    await managementApi.merchantReviewPage({ pageNum: 1, pageSize: 20, replied: false }, context)
    await managementApi.merchantReview('9401', context)
    await managementApi.replyReview(
      '9401',
      { reply: '感谢反馈。', version: 3 },
      'reply-key-123456789',
      context,
    )
    await managementApi.platformReviewPage({ pageNum: 1, pageSize: 20, status: 'PENDING' }, context)
    await managementApi.platformReview('9401', context)
    await managementApi.auditReview(
      '9401',
      { version: 3, decision: 'APPROVE', reason: '' },
      'audit-key-123456789',
      context,
    )
    const calls = vi.mocked(request).mock.calls
    expect(calls.map(([method, path]) => [method, path])).toEqual([
      ['GET', '/mall4cloud_product/m/reviews/page'],
      ['GET', '/mall4cloud_product/m/reviews/9401'],
      ['POST', '/mall4cloud_product/m/reviews/9401/reply'],
      ['GET', '/mall4cloud_product/p/reviews/page'],
      ['GET', '/mall4cloud_product/p/reviews/9401'],
      ['POST', '/mall4cloud_product/p/reviews/9401/review'],
    ])
    expect(calls[2][2]).toMatchObject({
      data: { reply: '感谢反馈。', version: 3 },
      headers: { 'Idempotency-Key': 'reply-key-123456789' },
    })
    expect(calls[5][2]).toMatchObject({
      data: { version: 3, decision: 'APPROVE', reason: '' },
      headers: { 'Idempotency-Key': 'audit-key-123456789' },
    })
    expect(calls[0][2]).toMatchObject({ params: { pageNum: 1, pageSize: 20, replied: false } })
    expect('userId' in ((await managementApi.parseReview(review)) as unknown as object)).toBe(false)
  })

  it('keeps refund retry tied to the original refund id and version', async () => {
    const refund = {
      refundId: '9601',
      aftersaleId: '9101',
      orderId: '9001',
      amountFee: 30700,
      currency: 'CNY',
      channel: 'ALIPAY',
      status: 'PROCESSING',
      refundedPoints: 0,
      reversedRewardPoints: 0,
      returnedCouponIds: [],
      createdAt: time,
      completedAt: null,
      failureReason: null,
      version: 2,
    }
    vi.mocked(request).mockResolvedValueOnce(refund)
    await expect(
      managementApi.retryRefund('9601', 2, 'refund-key-123456789', {
        sessionId: 'merchant-token',
      }),
    ).resolves.toMatchObject({ refundId: '9601', status: 'PROCESSING', amountFee: 30700 })
    expect(vi.mocked(request)).toHaveBeenCalledWith(
      'POST',
      '/mall4cloud_payment/m/refunds/9601/retry',
      expect.objectContaining({
        data: { version: 2 },
        expectedSession: 'merchant-token',
        headers: { 'Idempotency-Key': 'refund-key-123456789' },
      }),
    )
  })

  const successfulRefund = {
    refundId: '9601',
    aftersaleId: '9101',
    orderId: '9001',
    amountFee: 30700,
    currency: 'CNY',
    channel: 'ALIPAY',
    status: 'SUCCEEDED',
    refundedPoints: 0,
    reversedRewardPoints: 0,
    returnedCouponIds: [],
    createdAt: time,
    completedAt: time,
    failureReason: null,
    version: 3,
  }

  it.each(['PENDING', 'UNKNOWN'])(
    'preserves successful cash refunds with explicitly %s marketing compensation as unknown',
    (marketingCompensationStatus) => {
      const result = managementApi.parseRefund({
        ...successfulRefund,
        marketingCompensationStatus,
        refundedPoints: null,
        reversedRewardPoints: null,
        returnedCouponIds: null,
      })
      expect(result).toMatchObject({
        status: 'SUCCEEDED',
        amountFee: 30700,
        marketingCompensationStatus,
        refundedPoints: null,
        reversedRewardPoints: null,
        returnedCouponIds: null,
      })
    },
  )

  it('keeps the real completed compensation values and lossless coupon IDs', () => {
    expect(
      managementApi.parseRefund({
        ...successfulRefund,
        marketingCompensationStatus: 'COMPLETED',
        refundedPoints: 200,
        reversedRewardPoints: 15,
        returnedCouponIds: ['9007199254740993'],
      }),
    ).toMatchObject({
      status: 'SUCCEEDED',
      marketingCompensationStatus: 'COMPLETED',
      refundedPoints: 200,
      reversedRewardPoints: 15,
      returnedCouponIds: ['9007199254740993'],
    })
  })

  it('keeps old cash-only projections compatible without fabricating a compensation status', () => {
    const result = managementApi.parseRefund(successfulRefund)
    expect(result).toMatchObject({
      refundedPoints: 0,
      reversedRewardPoints: 0,
      returnedCouponIds: [],
    })
    expect(result).not.toHaveProperty('marketingCompensationStatus')
    expect(
      managementApi.parseRefund({
        ...successfulRefund,
        marketingCompensationStatus: 'NOT_REQUIRED',
      }),
    ).toMatchObject({
      marketingCompensationStatus: 'NOT_REQUIRED',
      refundedPoints: 0,
      returnedCouponIds: [],
    })
  })

  it('accepts null compensation fields only while an explicit marketing result is unresolved', () => {
    for (const marketingCompensationStatus of [undefined, 'NOT_REQUIRED', 'COMPLETED']) {
      for (const field of ['refundedPoints', 'reversedRewardPoints', 'returnedCouponIds']) {
        expect(() =>
          managementApi.parseRefund({
            ...successfulRefund,
            marketingCompensationStatus,
            [field]: null,
          }),
        ).toThrow(ApiError)
      }
    }
    expect(() =>
      managementApi.parseRefund({
        ...successfulRefund,
        marketingCompensationStatus: 'PENDING',
        refundedPoints: undefined,
      }),
    ).toThrow(ApiError)
  })

  it('still rejects unknown marketing states and malformed coupon or refund IDs', () => {
    for (const marketingCompensationStatus of ['DONE', '', null, ['PENDING'], 1]) {
      expect(() =>
        managementApi.parseRefund({ ...successfulRefund, marketingCompensationStatus }),
      ).toThrow(ApiError)
    }
    for (const fields of [
      { returnedCouponIds: ['9e3'] },
      { returnedCouponIds: [9007199254740992] },
      { refundedPoints: -1 },
      { reversedRewardPoints: 1.5 },
      { refundId: '9e3' },
    ]) {
      expect(() =>
        managementApi.parseRefund({
          ...successfulRefund,
          marketingCompensationStatus: 'PENDING',
          ...fields,
        }),
      ).toThrow(ApiError)
    }
  })

  it('rejects malformed IDs, unknown states and page count mismatches', () => {
    expect(() => managementApi.parseAftersale({ ...aftersale, aftersaleId: '9e3' })).toThrow(
      ApiError,
    )
    expect(() => managementApi.parseReview({ ...review, status: 'IN_REVIEW' })).toThrow(ApiError)
    expect(() =>
      managementApi.parsePage(
        { list: [], total: 1, pages: 2, pageNum: 1, pageSize: 20 },
        managementApi.parseReview,
        'reviews',
      ),
    ).toThrow(ApiError)
  })

  it('queries the merchant original refund with the captured token and rejects another refund ID', async () => {
    const refund = {
      refundId: '9601',
      aftersaleId: '9101',
      orderId: '9001',
      amountFee: 30700,
      currency: 'CNY',
      channel: 'ALIPAY',
      status: 'UNKNOWN',
      refundedPoints: 0,
      reversedRewardPoints: 0,
      returnedCouponIds: [],
      createdAt: time,
      completedAt: null,
      failureReason: null,
      version: 2,
    }
    vi.mocked(request).mockResolvedValueOnce(refund)
    await expect(
      managementApi.merchantRefund('9601', { sessionId: 'merchant-one' }),
    ).resolves.toMatchObject({ refundId: '9601', status: 'UNKNOWN' })
    expect(vi.mocked(request)).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_payment/m/refunds/9601',
      expect.objectContaining({ expectedSession: 'merchant-one' }),
    )
    vi.mocked(request).mockResolvedValueOnce({ ...refund, refundId: '9602' })
    await expect(
      managementApi.merchantRefund('9601', { sessionId: 'merchant-one' }),
    ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    vi.mocked(request).mockResolvedValueOnce({ ...refund, refundId: '9602' })
    await expect(
      managementApi.retryRefund('9601', 2, 'refund-key-123456789', { sessionId: 'merchant-one' }),
    ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })
})
