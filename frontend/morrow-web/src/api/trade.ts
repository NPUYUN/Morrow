import { request } from './client'
import type { Id } from './shop'

export interface Address {
  addrId: Id
  consignee: string
  mobile: string
  province: string
  city: string
  area: string
  addr: string
  isDefault: boolean | number
  provinceId?: Id | null
  cityId?: Id | null
  areaId?: Id | null
  postCode?: string
  version?: number
  unavailableReason?: string | null
}
export interface InvoiceInput {
  type: 'NONE' | 'ORDINARY' | 'VAT'
  title?: string
  taxNumber?: string
  bankName?: string
  bankAccount?: string
  companyAddress?: string
  companyPhone?: string
}
export interface QuoteInput {
  cartItemIds: Id[]
  addressId: Id
  platformCouponId?: Id
  shopCouponIds?: Record<Id, Id>
  /** Deprecated v0.3 field; mutually exclusive with platform/shop coupon selections. */
  couponId?: Id
  points?: number
  invoice?: InvoiceInput
  remarksByShop?: Record<Id, string>
}
/** Tentative UX-API-01 extension; this route is not part of frozen v1 OpenAPI. */
export interface BuyNowQuoteInput extends Omit<QuoteInput, 'cartItemIds'> {
  skuId: Id
  count: number
}
export interface FeeBreakdown {
  goodsFee: number
  discountFee: number
  pointsFee: number
  freightFee: number
  payableFee: number
}
export type Fees = FeeBreakdown
export type SubmittedTrade = TradeCreated

export interface QuoteItem {
  skuId: Id
  name: string
  skuName: string
  count: number
  unitPriceFee: number
  itemTotalFee: number
  imgUrl: string
}
export interface QuoteShop extends FeeBreakdown {
  shopId: Id
  shopName: string
  items: QuoteItem[]
}
export interface Quote extends FeeBreakdown {
  quoteId: string
  createdAt: string
  expiresAt: string
  shops: QuoteShop[]
  serverTime: string
  availableCoupons: {
    couponId: Id
    shopId: Id | null
    name: string
    discountFee: number
    available: boolean
    unavailableReason?: string | null
  }[]
  availablePoints: number
  pointsUsed: number
  allocations: {
    shopId: Id
    goodsFee: number
    discountFee: number
    pointsFee: number
    freightFee: number
    payableFee: number
  }[]
  replacementOf: string | null
}
export type QuoteRecoveryStatus = 'VALID' | 'EXPIRED' | 'SUBMITTING' | 'SUBMITTED' | 'REJECTED'
export interface TradeCreated {
  tradeId: Id
  paymentGroupId: string
  payableFee: number
  expiresAt: string
  status: string
  orders: { orderId: Id; shopId: Id; payableFee: number }[]
}
export function isTradeCreated(value: unknown): value is TradeCreated {
  if (!value || typeof value !== 'object') return false
  const result = value as Partial<TradeCreated>
  const decimalId = (id: unknown) => typeof id === 'string' && /^[1-9]\d{0,18}$/.test(id)
  return (
    decimalId(result.tradeId) &&
    typeof result.paymentGroupId === 'string' &&
    result.paymentGroupId.length > 0 &&
    Number.isSafeInteger(result.payableFee) &&
    Number(result.payableFee) >= 0 &&
    typeof result.expiresAt === 'string' &&
    ['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'CLOSED'].includes(
      String(result.status),
    ) &&
    Array.isArray(result.orders) &&
    result.orders.length > 0 &&
    result.orders.every(
      (order) =>
        decimalId(order?.orderId) &&
        decimalId(order?.shopId) &&
        Number.isSafeInteger(order?.payableFee) &&
        Number(order.payableFee) >= 0,
    )
  )
}
export interface QuoteRecovery {
  quote: Quote | null
  status: QuoteRecoveryStatus
  trade: TradeCreated | null
}
export interface PaymentChannel {
  code: 'ALIPAY' | 'WECHAT' | 'PAYPAL' | 'BALANCE'
  enabled: boolean
  mode: 'SANDBOX' | 'TEST' | 'LIVE'
  unavailableReason?: string | null
  requiresPaymentPassword?: boolean
}
export type PaymentStatus = 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN' | 'CLOSED'
export interface PaymentGroup {
  paymentGroupId: string
  tradeId: Id
  status: PaymentStatus
  payableFee: number
  currency: 'CNY'
  expiresAt: string
  serverTime: string
  version: number
  channels: PaymentChannel[]
  orderIds: Id[]
}
export interface CloseGroupResult {
  paymentGroupId: string
  status: string
  canRequote: boolean
  replacementQuoteId: string | null
}
export interface PaymentAttempt {
  attemptId: string
  paymentGroupId: string
  status: PaymentStatus
  channel: string
  failureReason?: string | null
  action?: { type: 'REDIRECT' | 'QR'; url: string } | null
  expiresAt: string
}
export type ConsumerOrderAction =
  | 'PAY'
  | 'CANCEL_UNPAID'
  | 'CANCEL_PAID'
  | 'CONFIRM_RECEIPT'
  | 'APPLY_AFTERSALE'
  | 'REVIEW'
  | 'APPEND_REVIEW'
  | 'CHANGE_ADDRESS'
  | 'VIEW_LOGISTICS'
  | 'DELETE_RECORD'
export interface LogisticsEvent {
  time: string
  status: 'CREATED' | 'COLLECTED' | 'IN_TRANSIT' | 'OUT_FOR_DELIVERY' | 'DELIVERED' | 'EXCEPTION'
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
export interface OrderItem {
  orderItemId: Id
  spuId: Id
  skuId: Id
  spuName: string
  skuName: string
  pic?: string
  count: number
  price: number
  spuTotalAmount?: number | null
  paidGoodsFee: number | null
  refundedFee: number | null
  refundedQuantity: number | null
  refundableFee: number | null
  refundableQuantity: number | null
  afterSaleUnavailableReason: string | null
  reviewable?: boolean
  appendReviewable?: boolean
}
export interface Order {
  orderId: Id
  paymentGroupId: string | null
  shopId: Id
  shopName: string
  total: number
  actualTotal: number | null
  actualTotalUnavailableReason: string | null
  paymentUnavailableReason: string | null
  afterSaleEligible: boolean | null
  refundableFee: number | null
  refundableQuantity: number | null
  afterSaleUnavailableReason: string | null
  isPayed?: 0 | 1 | null
  status: 1 | 2 | 3 | 5 | 6
  version: number
  availableActions: ConsumerOrderAction[]
  unavailableReasons?: Record<string, string>
  createTime: string
  orderItems: OrderItem[]
}
export interface OrderDetail extends Order {
  totalNum: number
  fees?: {
    goodsFee: number
    discountFee: number
    pointsFee: number
    freightFee: number
    payableFee: number
  } | null
  allocations?: {
    orderItemId: Id
    skuId: Id
    goodsFee: number
    shopCouponFee: number | null
    platformCouponFee: number | null
    pointsFee: number | null
    payableGoodsFee: number
    rewardPoints: number | null
    unavailableReason: string | null
  }[]
  remarks?: string | null
  invoice?: InvoiceInput | null
  logistics?: Logistics | null
  orderAddr?: {
    consignee: string | null
    mobile: string | null
    provinceId?: Id | null
    cityId?: Id | null
    areaId?: Id | null
    province: string | null
    city: string | null
    area: string | null
    addr: string | null
    postCode?: string | null
    unavailableReason?: string | null
  } | null
  payTime?: string | null
  deliveryTime?: string | null
  finallyTime?: string | null
  cancelTime?: string | null
}
export interface CancelInput {
  version: number
  reason: string
}
export interface VersionInput {
  version: number
}
export interface CloseGroupInput {
  version: number
  reason: string
}
export interface RequoteInput {
  paymentGroupId: string
  orderIds: Id[]
  addressId: Id
  platformCouponId?: Id
  shopCouponIds?: Record<Id, Id>
  points?: number
  invoice?: InvoiceInput
  remarksByShop?: Record<Id, string>
  version: number
}

const order = '/mall4cloud_order'
const payment = '/mall4cloud_payment/a/payment'
export const tradeApi = {
  addresses: () => request<Address[]>('GET', '/mall4cloud_user/user_addr/list'),
  quote: (data: QuoteInput, signal?: AbortSignal) =>
    request<Quote>('POST', `${order}/a/checkout/quote`, { data, signal }),
  // Local UX proposal only. Do not treat this route as a frozen v1 endpoint.
  buyNowQuote: (data: BuyNowQuoteInput, signal?: AbortSignal) =>
    request<Quote>('POST', `${order}/a/checkout/buy-now/quote`, { data, signal }),
  quoteRecovery: (quoteId: string) =>
    request<QuoteRecovery>('GET', `${order}/a/checkout/quotes/${encodeURIComponent(quoteId)}`),
  submit: (quoteId: string, key: string) =>
    request<TradeCreated>('POST', `${order}/a/checkout/submit`, {
      data: { quoteId },
      headers: { 'Idempotency-Key': key },
    }),
  requote: (data: RequoteInput) => request<Quote>('POST', `${order}/a/checkout/requote`, { data }),
  group: (id: Id) => request<PaymentGroup>('GET', `${payment}/groups/${encodeURIComponent(id)}`),
  closeGroup: (id: string, data: CloseGroupInput, key: string) =>
    request<CloseGroupResult>('POST', `${payment}/groups/${encodeURIComponent(id)}/close`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  attempt: (id: string, channel: string, key: string, paymentPassword?: string) =>
    request<PaymentAttempt>('POST', `${payment}/groups/${encodeURIComponent(id)}/attempts`, {
      data: paymentPassword ? { channel, paymentPassword } : { channel },
      headers: { 'Idempotency-Key': key },
    }),
  attemptStatus: (id: string) =>
    request<PaymentAttempt>('GET', `${payment}/attempts/${encodeURIComponent(id)}`),
  orders: (params: object, signal?: AbortSignal) =>
    request<{ list: Order[]; total: number; pages: number }>(
      'GET',
      `${order}/p/myOrder/search_order`,
      { params, signal },
    ),
  order: (orderId: Id, signal?: AbortSignal) =>
    request<OrderDetail>('GET', `${order}/p/myOrder/order_detail`, { params: { orderId }, signal }),
  cancel: (id: Id, data?: CancelInput, key?: string) =>
    request<void>('PUT', `${order}/p/myOrder/cancel/${encodeURIComponent(id)}`, {
      data,
      headers: key ? { 'Idempotency-Key': key } : undefined,
    }),
  receipt: (id: Id, data?: VersionInput) =>
    request<OrderDetail>('PUT', `${order}/p/myOrder/receipt/${encodeURIComponent(id)}`, { data }),
}
