import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, request } from '../../api/client'
import { isMerchantV1, merchantApi } from './api'
import { merchantOperationsApi } from './operations-api'

vi.mock('../../api/client', async () => {
  const actual = await vi.importActual<typeof import('../../api/client')>('../../api/client')
  return { ...actual, request: vi.fn() }
})

const product = {
  spuId: '1001',
  shopId: '2001',
  shopName: '本店',
  name: '课程商品',
  categoryId: '3001',
  priceFee: 12900,
  marketPriceFee: 15900,
  mainImgUrl: 'https://example.test/product.png',
  hasStock: true,
  totalStock: 10,
  saleNum: 3,
  saleStatus: 'OFF_SHELF',
  reviewStatus: 'APPROVED',
  reviewReason: null,
  version: 2,
  updatedAt: '2026-11-30T01:00:00Z',
  skus: [{ skuId: '4001', skuName: '标准款', stock: 10, actualStock: 12, reservedStock: 2 }],
}

const legacyProductRow = {
  spuId: 1001,
  shopId: 2001,
  shopName: '本店',
  name: '课程商品',
  categoryId: 3001,
  priceFee: 12900,
  marketPriceFee: 15900,
  mainImgUrl: 'https://example.test/product.png',
  status: 1,
  reviewStatus: 'APPROVED',
  reviewReason: null,
  version: 2,
  totalStock: 12,
  saleNum: 3,
  updateTime: 1793408400000,
}

const inventory = {
  skuId: '4001',
  spuId: '1001',
  name: '课程商品',
  skuName: '标准款',
  actualStock: 12,
  reservedStock: 2,
  availableStock: 10,
  version: 3,
}

const order = {
  orderId: '5001',
  paymentGroupId: null,
  shopId: '2001',
  shopName: '本店',
  status: 2,
  actualTotal: null,
  actualTotalUnavailableReason: '订单尚未支付',
  paymentUnavailableReason: '当前订单不能在商家端付款',
  payableFee: null,
  total: 12900,
  totalNum: 1,
  createTime: '2026-11-30T01:00:00Z',
  orderItems: [
    {
      orderItemId: '6001',
      spuId: '1001',
      skuId: '4001',
      spuName: '课程商品',
      skuName: '标准款',
      pic: 'https://example.test/item.png',
      count: 1,
      price: 12900,
      spuTotalAmount: 12900,
      afterSaleEligible: false,
      refundableFee: null,
      refundableQuantity: null,
      afterSaleUnavailableReason: '售后台账尚未接入',
    },
  ],
  version: 5,
  availableActions: ['SHIP'],
}

const orderDetail = {
  ...order,
  orderAddr: {
    addrId: 7001,
    consignee: '林同学',
    mobile: '13800000000',
    provinceId: 320000,
    cityId: 320100,
    areaId: 320106,
    province: '江苏省',
    city: '南京市',
    area: '鼓楼区',
    addr: '测试路 1 号',
  },
  deliveryTime: null,
  payTime: '2026-11-30T01:01:00Z',
  finallyTime: null,
  cancelTime: null,
  logistics: {
    carrierCode: null,
    carrierName: null,
    trackingNumber: null,
    mode: null,
    status: 'UNAVAILABLE',
    updatedAt: null,
    unavailableReason: '尚无物流发货记录',
    events: [],
  },
  unavailableReasons: { fees: '订单表没有费用分项快照' },
}

describe('merchant v1 API adapters', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('checks staff ownership on both operations list and detail reads', async () => {
    const ctx = { sessionId: 'merchant-token', tenantId: '77' }
    const api = merchantOperationsApi
    for (const shopId of ['77', 77, null, undefined, '88']) {
      const row = { shopId, shopUserId: '11' }
      vi.mocked(request)
        .mockResolvedValueOnce({ list: [row], total: 1, pages: 1 })
        .mockResolvedValueOnce(row)
      const list = api.list('employees', 1, '', ctx)
      if (shopId === '77' || shopId === 77) {
        await expect(list).resolves.toMatchObject({ rows: [row] })
        await expect(api.detail('employees', '11', ctx)).resolves.toEqual(row)
      } else {
        await expect(list).rejects.toThrow('不属于当前店铺')
        await expect(api.detail('employees', '11', ctx)).rejects.toThrow('不属于当前店铺')
      }
    }
  })

  it('loads product details with the query spuId on the frozen path', async () => {
    vi.mocked(request).mockResolvedValue(product)
    const context = { sessionId: 'merchant-token' }
    await expect(merchantApi.product('1001', context)).resolves.toEqual(product)
    expect(request).toHaveBeenCalledWith('GET', '/mall4cloud_product/admin/spu', {
      expectedSession: 'merchant-token',
      params: { spuId: '1001' },
      signal: undefined,
    })
  })

  it('adapts the actual SpuVO page while leaving sellable stock unknown', async () => {
    vi.mocked(request).mockResolvedValue({
      list: [legacyProductRow],
      total: 1,
      pages: 1,
      pageNum: 1,
      pageSize: 20,
    })
    const page = await merchantApi.productPage(
      { pageNum: 1, pageSize: 20, spuId: '1001', spuStatus: 2 },
      { sessionId: 'merchant-token' },
    )
    expect(page.list[0]).toMatchObject({
      spuId: '1001',
      shopId: '2001',
      categoryId: '3001',
      reviewStatus: 'APPROVED',
      saleStatus: 'ON_SALE',
      totalStock: 12,
      hasStock: null,
      skus: [],
    })
    expect(vi.mocked(request)).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_product/admin/spu/page',
      expect.objectContaining({
        params: { pageNum: 1, pageSize: 20, spuId: '1001', spuStatus: 2 },
      }),
    )
  })

  it('uses the exact status, inventory, ledger, order, carrier and shipping routes', async () => {
    const context = { sessionId: 'merchant-token' }
    vi.mocked(request)
      .mockResolvedValueOnce(product)
      .mockResolvedValueOnce(inventory)
      .mockResolvedValueOnce({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 })
      .mockResolvedValueOnce({ list: [order], total: 1, pages: 1, pageNum: 1, pageSize: 20 })
      .mockResolvedValueOnce(orderDetail)
      .mockResolvedValueOnce([
        { carrierCode: 'YTO', name: '圆通', trackingPattern: '^[A-Z0-9]{8,40}$', enabled: true },
      ])
      .mockResolvedValueOnce(orderDetail)

    await merchantApi.changeProductStatus(
      { spuId: '1001', version: 2, status: 1, reason: '资料已核验' },
      'op-product-123456789',
      context,
    )
    await merchantApi.replenish(
      { skuId: '4001', delta: 5, kind: 'REPLENISH', reason: '到货', version: 3 },
      'op-stock-123456789',
      context,
    )
    await merchantApi.inventoryLedger('4001', { pageNum: 1, pageSize: 20 }, context)
    await merchantApi.orderPage({ pageNum: 1, pageSize: 20, status: 2 }, context)
    await merchantApi.order('5001', context)
    await merchantApi.carriers(context)
    await merchantApi.deliver(
      { orderId: '5001', carrierCode: 'YTO', trackingNumber: 'TEST20261130001', version: 5 },
      'op-delivery-123456789',
      context,
    )

    const calls = vi.mocked(request).mock.calls
    expect(calls.map((call) => [call[0], call[1]])).toEqual([
      ['PUT', '/mall4cloud_product/admin/spu/prod_status'],
      ['POST', '/mall4cloud_product/m/inventory/adjustments'],
      ['GET', '/mall4cloud_product/m/inventory/ledger'],
      ['GET', '/mall4cloud_order/m/order/page'],
      ['GET', '/mall4cloud_order/m/order/order_info/5001'],
      ['GET', '/mall4cloud_order/ua/logistics/carriers'],
      ['POST', '/mall4cloud_order/m/order/delivery'],
    ])
    expect(calls[0][2]).toMatchObject({
      data: { spuId: '1001', version: 2, status: 1, reason: '资料已核验' },
      expectedSession: 'merchant-token',
      headers: { 'Idempotency-Key': 'op-product-123456789' },
    })
    expect(calls[1][2]).toMatchObject({
      data: { skuId: '4001', delta: 5, kind: 'REPLENISH', reason: '到货', version: 3 },
      expectedSession: 'merchant-token',
      headers: { 'Idempotency-Key': 'op-stock-123456789' },
    })
    expect(calls[3][2]).toMatchObject({ params: { pageNum: 1, pageSize: 20, status: 2 } })
    expect(calls[6][2]).toMatchObject({
      data: { orderId: '5001', carrierCode: 'YTO', trackingNumber: 'TEST20261130001', version: 5 },
      expectedSession: 'merchant-token',
      headers: { 'Idempotency-Key': 'op-delivery-123456789' },
    })
  })

  it('forwards private recipient filters and reads merchant recipient summary fields', async () => {
    vi.mocked(request).mockResolvedValueOnce({
      list: [{ ...order, recipientName: '林同学', recipientPhone: '13800000000' }],
      total: 1,
      pages: 1,
      pageNum: 1,
      pageSize: 20,
    })
    const query = {
      pageNum: 1,
      pageSize: 20 as const,
      recipientName: '林同学',
      recipientPhone: '13800000000',
      recipientPhoneMatch: 'CONTAINS' as const,
    }

    const result = await merchantApi.orderPage(query, { sessionId: 'merchant-token' })

    expect(result.list[0]).toMatchObject({
      recipientName: '林同学',
      recipientPhone: '13800000000',
    })
    expect(vi.mocked(request)).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_order/m/order/page',
      expect.objectContaining({ params: query }),
    )
  })

  it('accepts null actualTotal without substituting merchandise total', () => {
    expect(isMerchantV1.orderSummary(order)).toBe(true)
    expect(isMerchantV1.orderDetail(orderDetail)).toBe(true)
  })

  it('accepts the merchant SHIP action and rejects actions outside the contract enum', () => {
    expect(isMerchantV1.orderSummary({ ...order, availableActions: ['SHIP'] })).toBe(true)
    expect(isMerchantV1.orderSummary({ ...order, availableActions: ['CANCEL_UNPAID'] })).toBe(true)
    expect(isMerchantV1.orderSummary({ ...order, availableActions: ['SHIP_NOW'] })).toBe(false)
  })

  it('accepts backend hash business references in real inventory ledger rows', async () => {
    const row = {
      entryId: '9001',
      skuId: '4001',
      businessId: '5e16d7c149c61f9205ff319dfc858bdc917b36c3df502ab43443a6785bf0dd52',
      kind: 'REPLENISH',
      actualDelta: 5,
      reservedDelta: 0,
      actualAfter: 17,
      reservedAfter: 2,
      createdAt: '2026-11-30T01:00:00Z',
      reason: '新批次到货',
    }
    vi.mocked(request).mockResolvedValue({
      list: [row],
      total: 1,
      pages: 1,
      pageNum: 1,
      pageSize: 20,
    })
    await expect(
      merchantApi.inventoryLedger('4001', { pageNum: 1, pageSize: 20 }, { sessionId: 'token' }),
    ).resolves.toMatchObject({ list: [row] })
    expect(isMerchantV1.inventoryLedger({ ...row, businessId: '' })).toBe(false)
    expect(isMerchantV1.inventoryLedger({ ...row, businessId: 9001 })).toBe(false)
  })

  it('normalizes Java numeric IDs and keeps missing payable/refund allocations unavailable', async () => {
    const javaOrder = {
      ...orderDetail,
      orderId: 5001,
      shopId: 2001,
      paymentGroupId: 'pg-550e8400-e29b-41d4-a716-446655440000',
      orderItems: [
        {
          ...orderDetail.orderItems[0],
          orderItemId: 6001,
          spuId: 1001,
          skuId: 4001,
          refundableFee: null,
          refundableQuantity: null,
        },
      ],
    }
    vi.mocked(request).mockResolvedValue(javaOrder)
    const normalized = await merchantApi.order('5001', { sessionId: 'merchant-token' })
    expect(normalized.orderId).toBe('5001')
    expect(normalized.paymentGroupId).toBe('pg-550e8400-e29b-41d4-a716-446655440000')
    expect(normalized.orderItems[0]).toMatchObject({
      orderItemId: '6001',
      refundableFee: null,
      refundableQuantity: null,
    })
    expect('paidGoodsFee' in normalized.orderItems[0]).toBe(false)
    expect(normalized.payableFee).toBeNull()
    expect(normalized.unavailableReasons.fees).toBe('订单表没有费用分项快照')
  })

  it.each([
    ['请在下午送达', '请在下午送达'],
    ['', ''],
    [null, null],
    [undefined, null],
  ])('keeps buyer remarks separate from private staff notes (%s)', async (remarks, expected) => {
    vi.mocked(request).mockResolvedValueOnce({
      ...orderDetail,
      remarks,
      internalNote: '仅店员可读',
    })
    const detail = await merchantApi.order('5001', { sessionId: 'merchant-token' })
    expect(detail.remarks).toBe(expected)
    expect(detail).not.toHaveProperty('internalNote')
  })

  it('rejects wrong identity, malformed pages, and non-decimal IDs', async () => {
    expect(
      isMerchantV1.permissionSession({
        sysType: 0,
        tenantId: '1',
        employeeId: '2',
        roleIds: [],
        permissions: ['product:read'],
        permissionVersion: 1,
      }),
    ).toBe(false)
    expect(() =>
      isMerchantV1.page(
        { list: [{}], total: 1, pages: 1, pageNum: 1, pageSize: 20 },
        isMerchantV1.product,
        '商品',
      ),
    ).toThrow(ApiError)

    vi.mocked(request).mockResolvedValue({ ...product, spuId: 'bad-id' })
    await expect(
      merchantApi.product('1001', { sessionId: 'merchant-token' }),
    ).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
      details: { operationState: 'UNKNOWN' },
    } satisfies Partial<ApiError>)
  })
})
