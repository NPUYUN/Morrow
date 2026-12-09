import { ApiError, request } from './client'
import type { Id } from './shop'
import { parseLogistics, parseOrderDetail, type Logistics, type OrderDetail } from './trade'
export type { Logistics, LogisticsEvent } from './trade'

export interface ServicePage<T> {
  list: T[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}

export type AftersaleStatus =
  | 'PENDING_REVIEW'
  | 'WAIT_RETURN'
  | 'RETURNING'
  | 'WAIT_INSPECTION'
  | 'REFUNDING'
  | 'COMPLETED'
  | 'REJECTED'
  | 'PLATFORM_PENDING'
  | 'CLOSED'
export interface AftersaleReasonOption {
  code:
    | 'QUALITY'
    | 'NOT_AS_DESCRIBED'
    | 'WRONG_ITEM'
    | 'NOT_RECEIVED'
    | 'CHANGE_MIND'
    | 'SIZE'
    | 'OTHER'
  label: string
  requiresEvidence: boolean
  allowRefundFreight: boolean
}
export interface AftersaleEligibilityItem {
  orderItemId: Id
  spuId: Id
  name: string
  imgUrl: string
  refundableFee: number | null
  refundableQuantity: number | null
  allowedTypes: ('REFUND_ONLY' | 'RETURN_REFUND')[]
  sevenDayEligible: boolean
  reasonOptions: AftersaleReasonOption[]
  unavailableReason: string | null
  refundablePoints?: number | null
}
export interface AftersaleEligibility {
  orderId: Id
  items: AftersaleEligibilityItem[]
  refundableFreightFee: number
  /** Unknown when the order has no confirmed receipt time. */
  deadline: string | null
  serverTime: string
  version: number
}

function invalidEligibility(): never {
  throw new ApiError('售后资格响应不完整，请重新查询订单。', 'INVALID_RESPONSE', 502)
}

function eligibilityId(value: unknown): Id {
  if (
    typeof value !== 'string' ||
    !/^[1-9]\d{0,18}$/.test(value) ||
    BigInt(value) > 9223372036854775807n
  )
    return invalidEligibility()
  return value
}

function eligibilityInteger(value: unknown, min = 0, max = Number.MAX_SAFE_INTEGER): number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min && value <= max
    ? value
    : invalidEligibility()
}

/** Strictly preserves nullable financial facts and rejects an open action without an amount basis. */
export function parseAftersaleEligibility(value: unknown): AftersaleEligibility {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidEligibility()
  const row = value as Record<string, unknown>
  if (!Array.isArray(row.items) || row.items.length < 1) return invalidEligibility()
  const items = row.items.map((value): AftersaleEligibilityItem => {
    if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidEligibility()
    const item = value as Record<string, unknown>
    const fee = item.refundableFee === null ? null : eligibilityInteger(item.refundableFee)
    const quantity =
      item.refundableQuantity === null ? null : eligibilityInteger(item.refundableQuantity)
    const unavailableReason = item.unavailableReason === null ? null : item.unavailableReason
    if (unavailableReason !== null && typeof unavailableReason !== 'string')
      return invalidEligibility()
    if (
      !Array.isArray(item.allowedTypes) ||
      !item.allowedTypes.every((type) => type === 'REFUND_ONLY' || type === 'RETURN_REFUND') ||
      !Array.isArray(item.reasonOptions)
    )
      return invalidEligibility()
    if (
      (fee === null || quantity === null) &&
      (item.allowedTypes.length !== 0 ||
        typeof unavailableReason !== 'string' ||
        !unavailableReason.trim())
    )
      return invalidEligibility()
    const reasonOptions = item.reasonOptions.map((value): AftersaleReasonOption => {
      if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidEligibility()
      const option = value as Record<string, unknown>
      if (
        ![
          'QUALITY',
          'NOT_AS_DESCRIBED',
          'WRONG_ITEM',
          'NOT_RECEIVED',
          'CHANGE_MIND',
          'SIZE',
          'OTHER',
        ].includes(String(option.code)) ||
        typeof option.label !== 'string' ||
        typeof option.requiresEvidence !== 'boolean' ||
        typeof option.allowRefundFreight !== 'boolean'
      )
        return invalidEligibility()
      return {
        code: option.code as AftersaleReasonOption['code'],
        label: option.label,
        requiresEvidence: option.requiresEvidence,
        allowRefundFreight: option.allowRefundFreight,
      }
    })
    if (
      typeof item.name !== 'string' ||
      typeof item.imgUrl !== 'string' ||
      typeof item.sevenDayEligible !== 'boolean'
    )
      return invalidEligibility()
    const result: AftersaleEligibilityItem = {
      orderItemId: eligibilityId(item.orderItemId),
      spuId: eligibilityId(item.spuId),
      name: item.name,
      imgUrl: item.imgUrl,
      refundableFee: fee,
      refundableQuantity: quantity,
      allowedTypes: item.allowedTypes as AftersaleEligibilityItem['allowedTypes'],
      sevenDayEligible: item.sevenDayEligible,
      reasonOptions,
      unavailableReason,
    }
    if (item.refundablePoints !== undefined)
      result.refundablePoints =
        item.refundablePoints === null
          ? null
          : eligibilityInteger(item.refundablePoints, 0, 2_147_483_647)
    return result
  })
  if (row.deadline !== null && typeof row.deadline !== 'string') return invalidEligibility()
  if (typeof row.serverTime !== 'string') return invalidEligibility()
  return {
    orderId: eligibilityId(row.orderId),
    items,
    refundableFreightFee: eligibilityInteger(row.refundableFreightFee),
    deadline: row.deadline,
    serverTime: row.serverTime,
    version: eligibilityInteger(row.version, 1, 2147483647),
  }
}

export function canApplyAftersaleItem(item: AftersaleEligibilityItem): boolean {
  return (
    item.refundableFee !== null &&
    item.refundableFee > 0 &&
    item.refundableQuantity !== null &&
    item.refundableQuantity > 0 &&
    item.allowedTypes.length > 0 &&
    item.unavailableReason === null
  )
}
export interface AftersaleLine {
  orderItemId: Id
  quantity: number
  refundGoodsFee: number
}
export interface Aftersale {
  aftersaleId: Id
  orderId: Id
  shopId: Id
  status: AftersaleStatus
  type: 'REFUND_ONLY' | 'RETURN_REFUND'
  items: AftersaleLine[]
  refundGoodsFee: number
  refundFreightFee: number
  refundTotalFee: number
  reasonCode:
    | 'QUALITY'
    | 'NOT_AS_DESCRIBED'
    | 'WRONG_ITEM'
    | 'NOT_RECEIVED'
    | 'CHANGE_MIND'
    | 'SIZE'
    | 'OTHER'
  description: string
  evidence: unknown[]
  createdAt: string
  reviewDeadline: string
  returnAddress: (import('./trade').Address & { version: number }) | null
  returnInfo: { method: string; carrierCode?: string; trackingNumber?: string } | null
  timeline: { time: string; code: string; title: string; content: string; actorType: string }[]
  refundId: Id | null
  availableActions: (
    'CANCEL' | 'SEND_RETURN' | 'BOOK_PICKUP' | 'REQUEST_PLATFORM' | 'RETRY_REFUND'
  )[]
  rejectionReason: string | null
  version: number
}
export interface ReviewMine {
  reviewId: Id
  spuId: Id
  nickname: string
  avatarUrl: string | null
  rating: number
  content: string
  images: string[]
  createdAt: string
  merchantReply: string | null
  appendContent: string | null
  likeCount: number
  liked: boolean
  orderItemId: Id
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  rejectionReason: string | null
  rewardEligible: boolean
  rewardGranted: boolean
  canAppend: boolean
  appendDeadline: string
  version: number
  appendImages: string[]
  appendCreatedAt: string | null
  anonymous: boolean
}
export interface ReviewCreate {
  orderItemId: Id
  rating: number
  content: string
  imageFileIds: Id[]
  anonymous: boolean
}
export interface ReviewAppend {
  content: string
  imageFileIds: Id[]
  version: number
}
export interface LogisticsCarrier {
  carrierCode: string
  name: string
  trackingPattern: string
  enabled: boolean
}
export interface AftersaleApply {
  orderId: Id
  items: AftersaleLine[]
  type: 'REFUND_ONLY' | 'RETURN_REFUND'
  reasonCode: Aftersale['reasonCode']
  description: string
  refundFreightFee: 0
  evidenceFileIds: Id[]
  version: number
}
export interface ReturnSubmit {
  carrierCode: string
  trackingNumber: string
  version: number
}

const order = '/mall4cloud_order'
const product = '/mall4cloud_product'
export const serviceApi = {
  pickupSlots: (id: Id) =>
    request<{ timeSlotId: string; startsAt: string; endsAt: string; available: boolean }[]>(
      'GET',
      `${order}/a/aftersales/${encodeURIComponent(id)}/pickup-slots`,
    ),
  pickup: (id: Id, data: { addressId: string; timeSlotId: string; version: number }, key: string) =>
    request<Aftersale>('POST', `${order}/a/aftersales/${encodeURIComponent(id)}/pickup`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  platformReview: (id: Id, data: { reason: string; version: number }, key: string) =>
    request<Aftersale>('POST', `${order}/a/aftersales/${encodeURIComponent(id)}/platform-review`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  order: async (id: Id): Promise<OrderDetail> =>
    parseOrderDetail(
      await request<unknown>('GET', `${order}/p/myOrder/order_detail`, { params: { orderId: id } }),
    ),
  logistics: async (id: Id): Promise<Logistics> =>
    parseLogistics(
      await request<unknown>('GET', `${order}/a/orders/${encodeURIComponent(id)}/logistics`),
    ),
  eligibility: async (id: Id) =>
    parseAftersaleEligibility(
      await request<unknown>(
        'GET',
        `${order}/a/orders/${encodeURIComponent(id)}/aftersale-eligibility`,
      ),
    ),
  carriers: () => request<LogisticsCarrier[]>('GET', `${order}/ua/logistics/carriers`),
  aftersales: (pageNum = 1, pageSize = 20, status?: AftersaleStatus) =>
    request<ServicePage<Aftersale>>('GET', `${order}/a/aftersales/page`, {
      params: { pageNum, pageSize, ...(status ? { status } : {}) },
    }),
  aftersale: (id: Id) =>
    request<Aftersale>('GET', `${order}/a/aftersales/${encodeURIComponent(id)}`),
  applyAftersale: (data: AftersaleApply, key: string) =>
    request<Aftersale>('POST', `${order}/a/aftersales`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  cancelAftersale: (id: Id, data: { version: number; reason: string }, key: string) =>
    request<Aftersale>('POST', `${order}/a/aftersales/${encodeURIComponent(id)}/cancel`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  sendReturn: (id: Id, data: ReturnSubmit, key: string) =>
    request<Aftersale>('POST', `${order}/a/aftersales/${encodeURIComponent(id)}/return`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  reviews: (pageNum = 1, pageSize = 20, status?: ReviewMine['status']) =>
    request<ServicePage<ReviewMine>>('GET', `${product}/a/reviews/page`, {
      params: { pageNum, pageSize, ...(status ? { status } : {}) },
    }),
  createReview: (data: ReviewCreate, key: string) =>
    request<ReviewMine>('POST', `${product}/a/reviews`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  appendReview: (id: Id, data: ReviewAppend, key: string) =>
    request<ReviewMine>('POST', `${product}/a/reviews/${encodeURIComponent(id)}/append`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
}
