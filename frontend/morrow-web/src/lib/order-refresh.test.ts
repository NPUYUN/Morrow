import { describe, expect, it } from 'vitest'
import { needsPostPaymentProjectionRefresh } from './order-refresh'

const order = {
  orderId: '101',
  status: 1,
  paymentGroupId: '701',
  availableActions: ['PAY', 'CANCEL_UNPAID'],
}

describe('post-payment order projection refresh', () => {
  it('rechecks only the same payment group while the order projection is unpaid or paid without action', () => {
    expect(needsPostPaymentProjectionRefresh(order, '701')).toBe(true)
    expect(needsPostPaymentProjectionRefresh({ ...order, status: 2 }, '701')).toBe(true)
    expect(
      needsPostPaymentProjectionRefresh(
        { ...order, status: 3, availableActions: ['CONFIRM_RECEIPT'] },
        '701',
      ),
    ).toBe(false)
  })

  it('never refreshes another group or replaces authoritative actions', () => {
    expect(needsPostPaymentProjectionRefresh(order, '702')).toBe(false)
    expect(
      needsPostPaymentProjectionRefresh(
        { ...order, status: 2, availableActions: ['CANCEL_PAID'] },
        '701',
      ),
    ).toBe(false)
    expect(needsPostPaymentProjectionRefresh(order, 'not-an-id')).toBe(false)
  })
})
