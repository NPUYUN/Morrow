import { describe, expect, it } from 'vitest'
import { isTradeCreated, type TradeCreated } from './trade'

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
})
