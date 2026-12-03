import { describe, expect, it } from 'vitest'
import { parseRefund } from './refunds'
import type { Aftersale } from './services'
const application = {
  refundId: '91',
  aftersaleId: '81',
  orderId: '71',
  refundTotalFee: 1000,
} as Aftersale
const result = {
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
describe('owned refund result projection', () => {
  it('preserves an unknown result and projects only displayed data', () => {
    expect(parseRefund({ ...result, internalMode: 'TEST' }, application)).toMatchObject({
      status: 'UNKNOWN',
      completedAt: null,
    })
    expect(parseRefund(result, application)).not.toHaveProperty('internalMode')
  })
  it('rejects foreign refund/order/application, inconsistent amount and undocumented states', () => {
    for (const change of [
      { refundId: '92' },
      { orderId: '72' },
      { aftersaleId: '82' },
      { amountFee: 1001 },
      { amountFee: -1 },
      { status: 'SUCCESS' },
      { currency: 'USD' },
      { version: 0 },
      { completedAt: 'not-a-date' },
    ])
      expect(() => parseRefund({ ...result, ...change }, application)).toThrow()
  })
})
