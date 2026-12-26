import { describe, expect, it } from 'vitest'
import {
  parseMerchantMessage,
  parseMerchantMessagePage,
  parseMerchantMessageUnread,
  merchantMessageTargetPath,
} from './merchant-messages'

const message = {
  messageId: '9007199254740993',
  scope: 'AFTERSALE',
  eventCode: 'RETURN_SHIPMENT_SUBMITTED',
  title: '买家已提交寄回信息',
  content: '请在售后详情核对退货运单。',
  targetType: 'AFTERSALE',
  targetId: '881',
  createdAt: '2026-12-21T03:20:00Z',
  read: false,
}

describe('merchant message contract', () => {
  it('preserves decimal ids, UTC timestamps, and read state', () => {
    const parsed = parseMerchantMessage(message)
    expect(parsed).toMatchObject({
      messageId: '9007199254740993',
      scope: 'AFTERSALE',
      targetId: '881',
      createdAt: '2026-12-21T03:20:00Z',
      read: false,
    })
    expect(merchantMessageTargetPath(parsed)).toBe('/aftersales/881')
    expect(
      merchantMessageTargetPath(
        parseMerchantMessage({ ...message, scope: 'ORDER', targetType: 'ORDER', targetId: '42' }),
      ),
    ).toBe('/orders/42')
  })

  it('rejects numeric ids and mismatched business targets', () => {
    expect(() => parseMerchantMessage({ ...message, messageId: 9 })).toThrow('契约不符')
    expect(() => parseMerchantMessage({ ...message, targetType: 'ORDER' })).toThrow('契约不符')
  })

  it('validates page and permission-scoped unread counts', () => {
    expect(
      parseMerchantMessagePage({ list: [message], total: 1, pages: 1, pageNum: 1, pageSize: 20 })
        .list,
    ).toHaveLength(1)
    expect(parseMerchantMessageUnread({ orders: null, aftersales: 2, total: 2 }).total).toBe(2)
    expect(() => parseMerchantMessageUnread({ orders: null, aftersales: 2, total: 0 })).toThrow(
      '契约不符',
    )
  })
})
