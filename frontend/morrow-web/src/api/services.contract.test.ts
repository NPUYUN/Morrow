import { beforeEach, describe, expect, it, vi } from 'vitest'
import { request } from './client'
import { canApplyAftersaleItem, parseAftersaleEligibility, serviceApi } from './services'

vi.mock('./client', async () => {
  const actual = await vi.importActual<typeof import('./client')>('./client')
  return { ...actual, request: vi.fn() }
})

const eligibility = {
  orderId: '9001',
  items: [
    {
      orderItemId: '9002',
      spuId: '1001',
      name: '杯子',
      imgUrl: '',
      refundableFee: null,
      refundableQuantity: null,
      allowedTypes: [],
      sevenDayEligible: false,
      reasonOptions: [],
      unavailableReason: '退款台账缺失，暂不可申请',
    },
  ],
  refundableFreightFee: 0,
  deadline: null,
  serverTime: '2026-12-01T02:00:00Z',
  version: 3,
}
const historicalOrder = {
  orderId: '9001',
  paymentGroupId: null,
  shopId: '2001',
  shopName: '历史店铺',
  status: 6,
  isPayed: null,
  actualTotal: null,
  actualTotalUnavailableReason: '没有权威实付快照',
  paymentUnavailableReason: '历史订单缺少支付快照',
  afterSaleEligible: null,
  refundableFee: null,
  refundableQuantity: null,
  afterSaleUnavailableReason: '没有售后台账',
  total: 1000,
  totalNum: 1,
  createTime: '2026-11-29T02:00:00Z',
  version: 2,
  availableActions: [],
  cancelRefundStatus: null,
  orderItems: [
    {
      orderItemId: '9002',
      spuId: '9003',
      skuId: '9004',
      spuName: '商品',
      skuName: '规格',
      pic: '',
      count: 1,
      price: 1000,
      spuTotalAmount: 1000,
      paidGoodsFee: null,
      refundedFee: null,
      refundedQuantity: null,
      refundableFee: null,
      refundableQuantity: null,
      afterSaleUnavailableReason: '没有权威行分摊',
      reviewable: false,
      appendReviewable: false,
    },
  ],
  fees: null,
  allocations: [],
  remarks: null,
  invoice: null,
  orderAddr: null,
  payTime: null,
  deliveryTime: null,
  finallyTime: null,
  cancelTime: null,
  logistics: {
    carrierCode: null,
    carrierName: null,
    trackingNumber: null,
    mode: null,
    status: 'UNAVAILABLE',
    events: [],
    updatedAt: null,
    unavailableReason: '没有物流记录',
  },
  unavailableReasons: {
    fees: '没有结算费用快照',
    allocations: '没有行分摊快照',
    remarks: '没有备注快照',
    invoice: '没有发票快照',
    orderAddr: '没有成交地址快照',
  },
}

describe('consumer service contract adapters', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('reads the frozen eligibility route and preserves unknown deadline and refund limits', async () => {
    vi.mocked(request).mockResolvedValue(eligibility)

    const result = await serviceApi.eligibility('9001')
    expect(result.items[0]).toMatchObject({
      refundableFee: null,
      refundableQuantity: null,
      unavailableReason: '退款台账缺失，暂不可申请',
      allowedTypes: [],
    })
    expect(result.deadline).toBeNull()
    expect(request).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_order/a/orders/9001/aftersale-eligibility',
    )
    expect(canApplyAftersaleItem(result.items[0])).toBe(false)
  })

  it('rejects unknown refund limits paired with an enabled action or no explanation', () => {
    expect(() =>
      parseAftersaleEligibility({
        ...eligibility,
        items: [{ ...eligibility.items[0], allowedTypes: ['REFUND_ONLY'] }],
      }),
    ).toThrow()
    expect(() =>
      parseAftersaleEligibility({
        ...eligibility,
        items: [{ ...eligibility.items[0], unavailableReason: null }],
      }),
    ).toThrow()
  })

  it('allows an action only when both authorized amount and quantity are known', () => {
    const result = parseAftersaleEligibility({
      ...eligibility,
      items: [
        {
          ...eligibility.items[0],
          refundableFee: 500,
          refundableQuantity: 1,
          allowedTypes: ['REFUND_ONLY'],
          unavailableReason: null,
        },
      ],
    })
    expect(canApplyAftersaleItem(result.items[0])).toBe(true)
  })

  it('parses the same strict order detail for aftersale pages without inventing historical amounts', async () => {
    vi.mocked(request).mockResolvedValue(historicalOrder)
    const result = await serviceApi.order('9001')
    expect(result.actualTotal).toBeNull()
    expect(result.orderItems[0].refundableQuantity).toBeNull()
    expect(result.orderAddr).toBeNull()
    expect(request).toHaveBeenCalledWith('GET', '/mall4cloud_order/p/myOrder/order_detail', {
      params: { orderId: '9001' },
    })
  })

  it('sends review deletion with the current version and returns its acknowledgement', async () => {
    vi.mocked(request).mockResolvedValue({ reviewId: '9101', deleted: true, version: 4 })

    const result = await serviceApi.deleteReview('9101', 3)

    expect(result).toEqual({ reviewId: '9101', deleted: true, version: 4 })
    expect(request).toHaveBeenCalledWith('DELETE', '/mall4cloud_product/a/reviews/9101', {
      data: { version: 3 },
    })
  })
})
