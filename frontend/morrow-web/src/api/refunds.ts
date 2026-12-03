import { ApiError, request } from './client'
import type { Aftersale } from './services'

export interface RefundResult {
  refundId: string
  aftersaleId: string
  orderId: string
  amountFee: number
  currency: 'CNY'
  channel: 'ALIPAY' | 'WECHAT' | 'PAYPAL' | 'BALANCE'
  status: 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN'
  completedAt: string | null
  failureReason: string | null
  version: number
}
export function parseRefund(value: unknown, application: Aftersale): RefundResult {
  const row = value as RefundResult | null
  if (
    !row ||
    row.refundId !== application.refundId ||
    row.aftersaleId !== application.aftersaleId ||
    row.orderId !== application.orderId ||
    !Number.isSafeInteger(row.amountFee) ||
    row.amountFee < 0 ||
    !Number.isSafeInteger(application.refundTotalFee) ||
    row.amountFee > application.refundTotalFee ||
    row.currency !== 'CNY' ||
    !['ALIPAY', 'WECHAT', 'PAYPAL', 'BALANCE'].includes(row.channel) ||
    !['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN'].includes(row.status) ||
    !Number.isSafeInteger(row.version) ||
    row.version < 1 ||
    (row.failureReason !== null && typeof row.failureReason !== 'string') ||
    (row.completedAt !== null &&
      (typeof row.completedAt !== 'string' || !Number.isFinite(Date.parse(row.completedAt))))
  )
    throw new ApiError('退款信息尚未确认，请重新查询。', 'INVALID_RESPONSE', 502)
  return {
    refundId: row.refundId,
    aftersaleId: row.aftersaleId,
    orderId: row.orderId,
    amountFee: row.amountFee,
    currency: row.currency,
    channel: row.channel,
    status: row.status,
    completedAt: row.completedAt,
    failureReason: row.failureReason,
    version: row.version,
  }
}
export async function readRefund(application: Aftersale, signal?: AbortSignal) {
  return parseRefund(
    await request<unknown>(
      'GET',
      `/mall4cloud_payment/a/refunds/${encodeURIComponent(application.refundId || '')}`,
      { signal },
    ),
    application,
  )
}
