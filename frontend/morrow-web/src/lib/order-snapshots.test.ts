import { describe, expect, it } from 'vitest'
import type { OrderDetail } from '../api/trade'
import { orderAllocation, orderFees } from './order-snapshots'

const fees = { goodsFee: 3000, discountFee: 100, pointsFee: 0, freightFee: 500, payableFee: 3400 }
const allocation = {
  orderItemId: '11',
  skuId: '20',
  goodsFee: 3000,
  payableGoodsFee: 2900,
  shopCouponFee: null,
  platformCouponFee: null,
  pointsFee: null,
  rewardPoints: null,
  unavailableReason: '优惠分项未保存',
}
const order = {
  orderItems: [{ orderItemId: '11', skuId: '20' }],
  fees,
  allocations: [allocation],
} as OrderDetail
describe('immutable order snapshot display', () => {
  it('only displays internally consistent fee snapshots', () => {
    expect(orderFees(order)).toEqual(fees)
    for (const invalid of [
      null,
      { ...fees, payableFee: 3000 },
      { ...fees, goodsFee: NaN },
      { ...fees, freightFee: -1 },
      { goodsFee: 100, discountFee: 200, pointsFee: 0, freightFee: 200, payableFee: 100 },
    ])
      expect(orderFees({ ...order, fees: invalid })).toBeNull()
    expect(orderFees({ ...order, fees: undefined } as unknown as OrderDetail)).toBeNull()
  })
  it('keeps unknown discount categories and rewards unknown', () => {
    expect(orderAllocation(order, '11')).toMatchObject({
      shopCouponFee: null,
      pointsFee: null,
      rewardPoints: null,
    })
  })
  it('rejects wrong SKU, duplicate lines and invalid money', () => {
    for (const rows of [
      [{ ...allocation, skuId: '21' }],
      [allocation, allocation],
      [{ ...allocation, payableGoodsFee: 3001 }],
      [{ ...allocation, pointsFee: -1 }],
    ])
      expect(orderAllocation({ ...order, allocations: rows }, '11')).toBeNull()
  })
})
