import { request } from './client'
import type { Id } from './shop'
import type { OrderDetail } from './trade'

export interface ServicePage<T> {
  list: T[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}

export interface LogisticsEvent {
  time: string
  status: string
  description: string
  location: string
}
export interface Logistics {
  carrierCode: string | null
  carrierName: string | null
  trackingNumber: string | null
  mode: 'TEST' | 'LIVE' | null
  status:
    | 'CREATED'
    | 'COLLECTED'
    | 'IN_TRANSIT'
    | 'OUT_FOR_DELIVERY'
    | 'DELIVERED'
    | 'EXCEPTION'
    | 'UNAVAILABLE'
  events: LogisticsEvent[]
  updatedAt: string | null
  unavailableReason: string | null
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
  returnAddress: OrderDetail['orderAddr']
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
  order: (id: Id) =>
    request<OrderDetail>('GET', `${order}/p/myOrder/order_detail`, { params: { orderId: id } }),
  logistics: (id: Id) =>
    request<Logistics>('GET', `${order}/a/orders/${encodeURIComponent(id)}/logistics`),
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
