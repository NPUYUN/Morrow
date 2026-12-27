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
    item.refundableFee >= 0 &&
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
  rightsSettlement?: {
    status: 'PENDING' | 'UNKNOWN' | 'COMPLETED'
    refundedPoints: number | null
    reversedRewardPoints: number | null
    returnedCouponIds: string[] | null
  }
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
  canEdit?: boolean
  imageFileIds?: Id[]
  reviewId: Id
  spuId: Id
  nickname: string
  avatarUrl: string | null
  rating: number
  logisticsRating?: number | null
  serviceRating?: number | null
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
export interface ReviewDeleteResult {
  reviewId: Id
  deleted: boolean
  version: number
}
export interface ReviewCreate {
  orderItemId: Id
  rating: number
  logisticsRating?: number
  serviceRating?: number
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

export interface PickupResult {
  appointmentId: string
  aftersaleId: string
  timeSlotId: string
  requestKey: string
  status: 'PENDING' | 'BOOKED' | 'CANCELLED' | 'FAILED'
  startsAt: string
  endsAt: string
  address: {
    addrId: string
    consignee: string
    mobile: string
    province: string
    city: string
    area: string
    addr: string
  }
  logistics: Logistics
}
function invalidPickup(): never {
  throw new ApiError('取件响应不完整，请重新读取预约结果。', 'INVALID_RESPONSE', 502, {
    operationState: 'UNKNOWN',
  })
}
function parsePickup(value: unknown, aftersaleId: string): PickupResult {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidPickup()
  const row = value as PickupResult
  const validId = (id: unknown) => typeof id === 'string' && /^[1-9]\d{0,18}$/.test(id)
  if (
    !validId(row.appointmentId) ||
    row.aftersaleId !== aftersaleId ||
    !validId(row.timeSlotId) ||
    typeof row.requestKey !== 'string' ||
    !/^[A-Za-z0-9_-]{16,128}$/.test(row.requestKey) ||
    !['PENDING', 'BOOKED', 'CANCELLED', 'FAILED'].includes(row.status) ||
    !Number.isFinite(Date.parse(row.startsAt)) ||
    !Number.isFinite(Date.parse(row.endsAt)) ||
    Date.parse(row.endsAt) <= Date.parse(row.startsAt) ||
    !row.address ||
    !validId(row.address.addrId) ||
    !['consignee', 'mobile', 'province', 'city', 'area', 'addr'].every(
      (key) => typeof row.address[key as keyof typeof row.address] === 'string',
    )
  )
    return invalidPickup()
  const logistics = parseLogistics(row.logistics)
  if (
    logistics.mode !== 'TEST' ||
    logistics.carrierCode !== 'TEST_PICKUP' ||
    !logistics.trackingNumber?.startsWith('TESTPU')
  )
    return invalidPickup()
  return { ...row, logistics }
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
  pickupSlots: async (id: Id) => {
    const value = await request<
      { timeSlotId: string; startsAt: string; endsAt: string; available: boolean }[]
    >('GET', `${order}/a/aftersales/${encodeURIComponent(id)}/pickup-slots`)
    if (
      !Array.isArray(value) ||
      !value.every(
        (slot) =>
          slot &&
          typeof slot.timeSlotId === 'string' &&
          /^[1-9]\d{0,18}$/.test(slot.timeSlotId) &&
          typeof slot.available === 'boolean' &&
          Number.isFinite(Date.parse(slot.startsAt)) &&
          Date.parse(slot.endsAt) > Date.parse(slot.startsAt),
      )
    )
      return invalidPickup()
    return value
  },
  pickup: async (
    id: Id,
    data: { addressId: string; timeSlotId: string; version: number },
    key: string,
  ) => {
    const value = parsePickup(
      await request<unknown>('POST', `${order}/a/aftersales/${encodeURIComponent(id)}/pickup`, {
        data,
        headers: { 'Idempotency-Key': key },
      }),
      id,
    )
    if (
      value.requestKey !== key ||
      value.timeSlotId !== data.timeSlotId ||
      value.address.addrId !== data.addressId
    )
      return invalidPickup()
    return value
  },
  pickupResult: async (id: Id) => {
    const value = await request<unknown>(
      'GET',
      `${order}/a/aftersales/${encodeURIComponent(id)}/pickup`,
    )
    return value === null ? null : parsePickup(value, id)
  },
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
  checkReviewContent: (content: string, signal?: AbortSignal) =>
    request<{ blocked: boolean }>('POST', `${product}/a/reviews/content-check`, {
      data: { content },
      signal,
    }),
  appendReview: (id: Id, data: ReviewAppend, key: string) =>
    request<ReviewMine>('POST', `${product}/a/reviews/${encodeURIComponent(id)}/append`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  likeReview: (id: Id, liked: boolean) =>
    request<{ reviewId: Id; liked: boolean; likeCount: number }>(
      'PUT',
      `${product}/a/reviews/${encodeURIComponent(id)}/like`,
      { data: { liked } },
    ),
  reportReview: (id: Id, data: { reason: string; description: string }, key: string) =>
    request<{ id: Id; version: number }>(
      'POST',
      `${product}/a/reviews/${encodeURIComponent(id)}/reports`,
      { data, headers: { 'Idempotency-Key': key } },
    ),
  editReview: (id: Id, data: { content: string; imageFileIds: Id[]; version: number }) =>
    request<ReviewMine>('PUT', `${product}/a/reviews/${encodeURIComponent(id)}`, { data }),
  deleteReview: (id: Id, version: number) =>
    request<ReviewDeleteResult>('DELETE', `${product}/a/reviews/${encodeURIComponent(id)}`, {
      data: { version },
    }),
}
