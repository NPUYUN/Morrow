import { describe, expect, it, vi } from 'vitest'
import { request } from '../../api/client'
import {
  managementApi,
  parseAftersale,
  parseManagedReview,
  parseManagedPage,
  parseManagementSession,
} from './api'
vi.mock('../../api/client', async () => ({
  ...(await vi.importActual('../../api/client')),
  request: vi.fn(),
}))
const review = {
  reviewId: '1',
  spuId: '2',
  orderItemId: '3',
  nickname: '买家',
  rating: 5,
  content: '真实文字',
  images: [],
  appendContent: null,
  appendImages: [],
  createdAt: '2026-12-03T01:00:00Z',
  appendCreatedAt: null,
  merchantReply: null,
  status: 'PENDING',
  rejectionReason: null,
  version: 1,
}
const aftersale = {
  aftersaleId: '1',
  orderId: '2',
  shopId: '77',
  status: 'PENDING_REVIEW',
  type: 'REFUND_ONLY',
  items: [{ orderItemId: '3', quantity: 1, refundGoodsFee: 100 }],
  refundGoodsFee: 100,
  refundFreightFee: 0,
  refundTotalFee: 100,
  reasonCode: 'OTHER',
  description: '合成申请',
  createdAt: '2026-12-03T01:00:00Z',
  reviewDeadline: null,
  evidence: [],
  returnAddress: null,
  returnInfo: null,
  timeline: [],
  refundId: null,
  rejectionReason: null,
  version: 1,
}
describe('management boundary projections', () => {
  it('requires the current role and an owned merchant tenant', () => {
    const session = {
      sysType: 2,
      tenantId: '0',
      employeeId: '1',
      roleIds: ['2'],
      permissions: ['review:audit'],
      permissionVersion: 0,
    }
    expect(parseManagementSession(session, 'platform').tenantId).toBe('0')
    expect(() => parseManagementSession(session, 'merchant')).toThrow()
    expect(() => parseManagementSession({ ...session, sysType: 1 }, 'merchant')).toThrow()
  })
  it('rejects foreign shop, wrong identity, duplicate lines and inconsistent money', () => {
    expect(parseAftersale(aftersale, '77', '1').reviewDeadline).toBeNull()
    for (const change of [
      { shopId: '88' },
      { aftersaleId: '2' },
      { refundTotalFee: 101 },
      { items: [aftersale.items[0], aftersale.items[0]] },
      { version: 0 },
    ])
      expect(() => parseAftersale({ ...aftersale, ...change }, '77', '1')).toThrow()
  })
  it('never gives a merchant pending review contents or unsafe image links', () => {
    expect(() => parseManagedReview(review, 'merchant')).toThrow()
    expect(() =>
      parseManagedReview({ ...review, images: ['javascript:alert(1)'] }, 'platform'),
    ).toThrow()
    expect(parseManagedReview({ ...review, userId: 'private' }, 'platform')).not.toHaveProperty(
      'userId',
    )
  })
  it('keeps pagination bound to the query and rejects duplicate records', () => {
    const query = { pageNum: 1, pageSize: 20 },
      parse = (value: unknown) => parseManagedReview(value, 'platform')
    for (const value of [
      { list: [review], total: 1, pages: 1, pageNum: 2, pageSize: 20 },
      { list: [review, review], total: 2, pages: 1, pageNum: 1, pageSize: 20 },
    ])
      expect(() => parseManagedPage(value, query, parse, (row) => row.reviewId)).toThrow()
  })
  it('accepts the current projection after an older audit is replayed', async () => {
    vi.mocked(request).mockResolvedValue({ ...review, version: 3 })
    const body = { version: 1, decision: 'APPROVE' as const, reason: '' }
    expect(
      await managementApi.auditReview('1', body, 'original-request-key', { token: 'test' }),
    ).toMatchObject({ status: 'PENDING', version: 3 })
    expect(request).toHaveBeenLastCalledWith(
      'POST',
      '/mall4cloud_product/p/reviews/1/review',
      expect.objectContaining({
        data: body,
        headers: { Authorization: 'test', 'Idempotency-Key': 'original-request-key' },
      }),
    )
  })
  it('does not claim merchant replies have backend idempotency support', async () => {
    vi.mocked(request).mockResolvedValue({
      ...review,
      status: 'APPROVED',
      version: 2,
      merchantReply: '感谢评价',
    })
    await managementApi.reply('1', { version: 1, reply: '感谢评价' }, { token: 'test' })
    expect(request).toHaveBeenLastCalledWith(
      'POST',
      '/mall4cloud_product/m/reviews/1/reply',
      expect.objectContaining({ headers: { Authorization: 'test' } }),
    )
  })
})
