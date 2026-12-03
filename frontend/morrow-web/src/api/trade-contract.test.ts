import { describe, expect, it } from 'vitest'
import {
  isTradeCreated,
  parseAddress,
  parseAreas,
  parseOrderDetail,
  parseOrderPage,
  type TradeCreated,
} from './trade'

const line = (id: string, overrides: Record<string, unknown> = {}) => ({
  orderItemId: id,
  spuId: `4${id}`,
  skuId: `5${id}`,
  spuName: `商品 ${id}`,
  skuName: '标准规格',
  pic: '',
  count: 1,
  price: 1250,
  spuTotalAmount: 1250,
  paidGoodsFee: 1000,
  refundedFee: 0,
  refundedQuantity: 0,
  refundableFee: 1000,
  refundableQuantity: 1,
  afterSaleUnavailableReason: null,
  reviewable: true,
  appendReviewable: false,
  ...overrides,
})

const order = () => ({
  orderId: '9001',
  paymentGroupId: 'PG_9001',
  shopId: '2001',
  shopName: '店铺',
  status: 5,
  isPayed: 1,
  actualTotal: 2000,
  actualTotalUnavailableReason: null,
  paymentUnavailableReason: null,
  afterSaleEligible: true,
  refundableFee: 2000,
  refundableQuantity: 2,
  afterSaleUnavailableReason: null,
  total: 2500,
  totalNum: 2,
  createTime: '2026-11-29T02:00:00Z',
  orderItems: [line('9101'), line('9102')],
  version: 4,
  availableActions: ['REVIEW', 'APPLY_AFTERSALE'],
  cancelRefundStatus: null,
})

describe('frozen v1 trade response', () => {
  it('uses child order records while PaymentGroup keeps its orderIds list', () => {
    const created: TradeCreated = {
      tradeId: '9001',
      paymentGroupId: 'PG9001',
      payableFee: 3800,
      expiresAt: '2026-11-29T02:30:00Z',
      status: 'PENDING',
      orders: [{ orderId: '9101', shopId: '31', payableFee: 3800 }],
    }
    expect(isTradeCreated(created)).toBe(true)
    expect(isTradeCreated({ ...created, orders: undefined, orderIds: ['9101'] })).toBe(false)
  })

  it('preserves durable address region IDs, version, and nullable history reason', () => {
    expect(
      parseAddress({
        addrId: '9223372036854775807',
        consignee: '林同学',
        mobile: '13800000000',
        province: '陕西省',
        city: '西安市',
        area: '长安区',
        addr: '大学路 1 号',
        provinceId: '610000',
        cityId: '610100',
        areaId: '610116',
        postCode: '',
        isDefault: 1,
        version: 4,
        unavailableReason: null,
      }),
    ).toMatchObject({
      addrId: '9223372036854775807',
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      version: 4,
      unavailableReason: null,
    })
    expect(
      parseAddress({
        addrId: '1',
        consignee: '历史收件人',
        mobile: '13800000000',
        province: '省',
        city: '市',
        area: '区',
        addr: '旧址',
        provinceId: null,
        cityId: null,
        areaId: null,
        postCode: '',
        isDefault: 1,
        version: 1,
        unavailableReason: '历史地区编号缺失',
      }).provinceId,
    ).toBeNull()
    expect(() =>
      parseAddress({
        addrId: '1',
        consignee: '历史收件人',
        mobile: '13800000000',
        province: '省',
        city: '市',
        area: '区',
        addr: '旧址',
        provinceId: null,
        cityId: null,
        areaId: null,
        postCode: '',
        isDefault: 1,
        version: 1,
        unavailableReason: null,
      }),
    ).toThrow()
    expect(() =>
      parseAddress({
        addrId: 1,
        consignee: '林同学',
        mobile: '13800000000',
        province: '陕西省',
        city: '西安市',
        area: '长安区',
        addr: '大学路 1 号',
        provinceId: '610000',
        cityId: '610100',
        areaId: '610116',
        postCode: '',
        isDefault: 1,
        version: 1,
        unavailableReason: null,
      }),
    ).toThrow()
  })

  it('checks region list parent and v1 level values before cascading choices', () => {
    expect(
      parseAreas([{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }], '610000'),
    ).toEqual([{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }])
    expect(() =>
      parseAreas([{ areaId: '610100', parentId: '610001', name: '西安市', level: 1 }], '610000'),
    ).toThrow()
  })

  it('keeps historical order allocations distinct from quote allocations and preserves per-line snapshots', () => {
    const value = {
      ...order(),
      fees: { goodsFee: 2500, discountFee: 500, pointsFee: 0, freightFee: 0, payableFee: 2000 },
      allocations: [
        {
          orderItemId: '9101',
          skuId: '59101',
          goodsFee: 1250,
          shopCouponFee: null,
          platformCouponFee: 0,
          pointsFee: 0,
          payableGoodsFee: 1000,
          rewardPoints: null,
          unavailableReason: '历史分摊没有记录店铺券和奖励积分',
        },
        {
          orderItemId: '9102',
          skuId: '59102',
          goodsFee: 1250,
          shopCouponFee: null,
          platformCouponFee: 0,
          pointsFee: 0,
          payableGoodsFee: 1000,
          rewardPoints: null,
          unavailableReason: '历史分摊没有记录店铺券和奖励积分',
        },
      ],
      remarks: '',
      invoice: { type: 'NONE' },
      orderAddr: {
        consignee: '林同学',
        mobile: '13800000000',
        provinceId: '610000',
        cityId: '610100',
        areaId: '610116',
        province: '陕西省',
        city: '西安市',
        area: '长安区',
        addr: '大学路1号',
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
        unavailableReason: '当前没有物流记录',
      },
      payTime: '2026-11-29T02:00:00Z',
      deliveryTime: null,
      finallyTime: null,
      cancelTime: null,
      unavailableReasons: { allocations: '个别历史分摊字段没有记录' },
    }
    const parsed = parseOrderDetail(value)
    expect(parsed.allocations).toHaveLength(2)
    expect(parsed.allocations[0]).toMatchObject({
      orderItemId: '9101',
      shopCouponFee: null,
      rewardPoints: null,
      unavailableReason: '历史分摊没有记录店铺券和奖励积分',
    })
    expect('shopId' in parsed.allocations[0]).toBe(false)
    expect(parsed.orderAddr?.provinceId).toBe('610000')
    expect(
      parseOrderDetail({
        ...value,
        orderAddr: { ...value.orderAddr, postCode: null },
      }).orderAddr?.postCode,
    ).toBeNull()
    expect(() =>
      parseOrderDetail({
        ...value,
        orderAddr: { ...value.orderAddr, provinceId: null },
      }),
    ).toThrow()
  })

  it('preserves unknown actual and refundable values only with reasons, and excludes merchant actions', () => {
    const unknown = {
      ...order(),
      actualTotal: null,
      actualTotalUnavailableReason: '没有确认的支付分摊',
      afterSaleEligible: null,
      refundableFee: null,
      refundableQuantity: null,
      afterSaleUnavailableReason: '没有售后台账',
      orderItems: [
        line('9101', {
          paidGoodsFee: null,
          refundedFee: null,
          refundedQuantity: null,
          refundableFee: null,
          refundableQuantity: null,
          afterSaleUnavailableReason: '没有确认的退款依据',
        }),
      ],
      availableActions: [],
    }
    const parsed = parseOrderPage({ list: [unknown], total: 1, pages: 1, pageNum: 1, pageSize: 20 })
    expect(parsed.list[0].actualTotal).toBeNull()
    expect(parsed.list[0].orderItems[0].refundableFee).toBeNull()
    expect(parsed.list[0]).not.toHaveProperty('unavailableReasons')
    expect(() =>
      parseOrderPage({
        list: [{ ...unknown, availableActions: ['SHIP'] }],
        total: 1,
        pages: 1,
        pageNum: 1,
        pageSize: 20,
      }),
    ).toThrow()
    expect(() =>
      parseOrderPage({
        list: [{ ...unknown, actualTotalUnavailableReason: null }],
        total: 1,
        pages: 1,
        pageNum: 1,
        pageSize: 20,
      }),
    ).toThrow()
    expect(() =>
      parseOrderPage({ list: [order()], total: 21, pages: 1, pageNum: 1, pageSize: 20 }),
    ).toThrow()
  })
})
