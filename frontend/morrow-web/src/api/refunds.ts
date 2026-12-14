import { ApiError, request } from './client'
import type { Aftersale } from './services'
import { validPublicId } from './public-commerce'

export interface RefundResult {
  refundId: string
  aftersaleId: string
  orderId: string
  amountFee: number
  mode?: 'TEST' | 'SANDBOX' | 'LIVE'
  currency: 'CNY'
  channel: 'ALIPAY' | 'WECHAT' | 'PAYPAL' | 'BALANCE'
  status: 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN'
  completedAt: string | null
  failureReason: string | null
  version: number
  marketingCompensationStatus?: 'NOT_REQUIRED' | 'PENDING' | 'UNKNOWN' | 'COMPLETED'
  refundedPoints?: number | null
  reversedRewardPoints?: number | null
  returnedCouponIds?: string[] | null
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
  const state = row.marketingCompensationStatus
  if (state !== undefined) {
    const pending = state === 'PENDING' || state === 'UNKNOWN'
    const points = (value: unknown) =>
      (pending && value === null) ||
      (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0)
    if (
      !['NOT_REQUIRED', 'PENDING', 'UNKNOWN', 'COMPLETED'].includes(state) ||
      !points(row.refundedPoints) ||
      !points(row.reversedRewardPoints) ||
      !(
        (pending && row.returnedCouponIds === null) ||
        (Array.isArray(row.returnedCouponIds) &&
          row.returnedCouponIds.every((id) => typeof id === 'string' && validPublicId(id)))
      )
    )
      throw new ApiError('退款权益结果尚未确认，请重新查询。', 'INVALID_RESPONSE', 502)
  }
  return {
    refundId: row.refundId,
    aftersaleId: row.aftersaleId,
    orderId: row.orderId,
    amountFee: row.amountFee,
    currency: row.currency,
    channel: row.channel,
    mode: row.mode,
    status: row.status,
    completedAt: row.completedAt,
    failureReason: row.failureReason,
    version: row.version,
    ...(state === undefined
      ? {}
      : {
          marketingCompensationStatus: state,
          refundedPoints: row.refundedPoints,
          reversedRewardPoints: row.reversedRewardPoints,
          returnedCouponIds: row.returnedCouponIds,
        }),
  }
}
export async function readRefund(application: Aftersale, signal?: AbortSignal) {
  const result = parseRefund(
    await request<unknown>(
      'GET',
      `/mall4cloud_payment/a/refunds/${encodeURIComponent(application.refundId || '')}`,
      { signal },
    ),
    application,
  )
  if (result.channel !== 'BALANCE' && result.amountFee > 0) {
    try {
      const state = await request<{ mode: string }>(
        'GET',
        `/mall4cloud_payment/a/payment/test-refunds/${encodeURIComponent(result.refundId)}`,
        { signal },
      )
      if (state.mode === 'TEST') result.mode = 'TEST'
    } catch {
      /* A disabled TEST control does not change the authoritative refund result. */
    }
  }
  return result
}
