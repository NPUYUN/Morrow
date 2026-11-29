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
  isDefault: number
}
export interface QuoteItem {
  skuId: Id
  name: string
  skuName: string
  count: number
  unitPriceFee: number
  itemTotalFee: number
  imgUrl?: string
}
export interface Fees {
  goodsFee: number
  discountFee: number
  pointsFee: number
  freightFee: number
  payableFee: number
}
export interface Quote extends Fees {
  quoteId: string
  expiresAt: string
  shops: (Fees & { shopId: Id; shopName: string; items: QuoteItem[] })[]
}
export interface QuoteInput {
  cartItemIds: Id[]
  addressId: Id
  couponId?: Id
  points?: number
  remarksByShop?: Record<string, string>
  invoice?: {
    type: 'NONE' | 'ORDINARY' | 'VAT'
    title?: string
    taxNumber?: string
    bankName?: string
    bankAccount?: string
    companyAddress?: string
    companyPhone?: string
  }
}
export interface SubmittedTrade {
  orders?: { orderId: Id; shopId: Id; payableFee: number }[]
  tradeId: Id
  paymentGroupId: Id
  payableFee: number
  expiresAt: string
  status: string
}
export type PaymentStatus = 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN' | 'CLOSED'
export interface PaymentGroup {
  orderIds?: Id[]
  paymentGroupId: Id
  status: PaymentStatus
  payableFee: number
  expiresAt: string
  serverTime: string
  channels: {
    code: string
    enabled: boolean
    mode: 'SANDBOX' | 'TEST' | 'LIVE'
    unavailableReason?: string
  }[]
}
export interface PaymentAttempt {
  attemptId: Id
  status: PaymentStatus
  failureReason?: string
  action?: { type: 'REDIRECT' | 'QR'; url: string }
  expiresAt?: string
}
export interface OrderItem {
  orderItemId: Id
  spuId: Id
  spuName: string
  skuName: string
  pic?: string
  count: number
  price: number
  spuTotalAmount?: number
}
export interface Order {
  paymentGroupId?: Id
  orderId: Id
  shopName: string
  actualTotal: number
  status: number
  createTime: string
  orderItems: OrderItem[]
}
export interface OrderDetail {
  paymentGroupId?: Id
  shopName: string
  status: number
  total: number
  actualTotal?: number
  totalNum: number
  orderItems: OrderItem[]
  createTime: string
  payTime?: string
  deliveryTime?: string
  finallyTime?: string
  cancelTime?: string
  orderAddr?: {
    consignee: string
    mobile: string
    province: string
    city: string
    area: string
    addr: string
  }
}
const order = '/mall4cloud_order',
  payment = '/mall4cloud_payment/a/payment'
export const tradeApi = {
  addresses: () => request<Address[]>('GET', '/mall4cloud_user/user_addr/list'),
  quote: (data: QuoteInput, signal?: AbortSignal) =>
    request<Quote>('POST', `${order}/a/checkout/quote`, { data, signal }),
  buyNowQuote: (
    data: Omit<QuoteInput, 'cartItemIds'> & { skuId: Id; count: number },
    signal?: AbortSignal,
  ) => request<Quote>('POST', `${order}/a/checkout/buy-now/quote`, { data, signal }),
  submit: (quoteId: string, key: string) =>
    request<SubmittedTrade>('POST', `${order}/a/checkout/submit`, {
      data: { quoteId },
      headers: { 'Idempotency-Key': key },
    }),
  group: (id: Id) => request<PaymentGroup>('GET', `${payment}/groups/${encodeURIComponent(id)}`),
  attempt: (id: Id, channel: string, key: string) =>
    request<PaymentAttempt>('POST', `${payment}/groups/${encodeURIComponent(id)}/attempts`, {
      data: { channel },
      headers: { 'Idempotency-Key': key },
    }),
  attemptStatus: (id: Id) =>
    request<PaymentAttempt>('GET', `${payment}/attempts/${encodeURIComponent(id)}`),
  orders: (params: object, signal?: AbortSignal) =>
    request<{ list: Order[]; total: number; pages: number }>(
      'GET',
      `${order}/p/myOrder/search_order`,
      { params, signal },
    ),
  order: (orderId: Id) =>
    request<OrderDetail>('GET', `${order}/p/myOrder/order_detail`, { params: { orderId } }),
  cancel: (id: Id) => request<void>('PUT', `${order}/p/myOrder/cancel/${encodeURIComponent(id)}`),
  receipt: (id: Id) => request<void>('PUT', `${order}/p/myOrder/receipt/${encodeURIComponent(id)}`),
}
