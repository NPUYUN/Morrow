import { ApiError, request } from './client'
import { validDecimalId } from '../lib/decimal-id'
import type { Id } from './shop'

export interface Address {
  addrId: Id
  consignee: string
  mobile: string
  province: string
  city: string
  area: string
  addr: string
  isDefault: 0 | 1
  provinceId: Id | null
  cityId: Id | null
  areaId: Id | null
  postCode: string
  version: number
  unavailableReason: string | null
}
export interface AddressWriteInput {
  consignee: string
  mobile: string
  provinceId: Id
  cityId: Id
  areaId: Id
  province: string
  city: string
  area: string
  addr: string
  isDefault: 0 | 1
  postCode: string
}
export interface AddressUpdateInput extends AddressWriteInput {
  addrId: Id
  version: number
}
export interface Area {
  areaId: Id
  parentId: '0' | Id
  name: string
  /** Province=0, city=1, district/county=2 in the v1 address API. */
  level: 0 | 1 | 2
}

function invalidTradeResponse(): never {
  throw new ApiError(
    '地址或交易服务返回的数据与当前契约不符，请重新加载。',
    'INVALID_RESPONSE',
    502,
  )
}

function decimalId(value: unknown): Id {
  const text = typeof value === 'string' ? value : ''
  if (!validDecimalId(text)) return invalidTradeResponse()
  return text
}

function nullableDecimalId(value: unknown): Id | null {
  if (value === null) return null
  return decimalId(value)
}

function requiredString(value: unknown): string {
  return typeof value === 'string' ? value : invalidTradeResponse()
}

function nullableString(value: unknown): string | null {
  return value === null ? null : requiredString(value)
}

export function parseAddress(value: unknown): Address {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidTradeResponse()
  const row = value as Record<string, unknown>
  const isDefault = row.isDefault
  if (isDefault !== 0 && isDefault !== 1) return invalidTradeResponse()
  const provinceId = nullableDecimalId(row.provinceId)
  const cityId = nullableDecimalId(row.cityId)
  const areaId = nullableDecimalId(row.areaId)
  const unavailableReason = nullableString(row.unavailableReason)
  if ((provinceId === null || cityId === null || areaId === null) && !unavailableReason?.trim())
    return invalidTradeResponse()
  if (
    !Number.isSafeInteger(row.version) ||
    Number(row.version) < 1 ||
    Number(row.version) > 2147483647
  )
    return invalidTradeResponse()
  if (typeof row.postCode !== 'string') return invalidTradeResponse()
  return {
    addrId: decimalId(row.addrId),
    consignee: requiredString(row.consignee),
    mobile: requiredString(row.mobile),
    province: requiredString(row.province),
    city: requiredString(row.city),
    area: requiredString(row.area),
    addr: requiredString(row.addr),
    isDefault,
    provinceId,
    cityId,
    areaId,
    postCode: row.postCode,
    version: Number(row.version),
    unavailableReason,
  }
}

export function parseAreas(value: unknown, parentId: string): Area[] {
  if (!Array.isArray(value)) return invalidTradeResponse()
  const expectedParent = parentId === '0' ? '0' : decimalId(parentId)
  return value.map((value) => {
    if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidTradeResponse()
    const row = value as Record<string, unknown>
    const level = row.level
    if (
      row.parentId !== expectedParent ||
      !Number.isInteger(level) ||
      Number(level) < 0 ||
      Number(level) > 2 ||
      (expectedParent === '0' && Number(level) !== 0) ||
      (expectedParent !== '0' && Number(level) === 0)
    )
      return invalidTradeResponse()
    return {
      areaId: decimalId(row.areaId),
      parentId: expectedParent,
      name: requiredString(row.name),
      level: Number(level) as Area['level'],
    }
  })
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
  pic: string
  count: number
  price: number
  spuTotalAmount: number
  paidGoodsFee: number | null
  refundedFee: number | null
  refundedQuantity: number | null
  refundableFee: number | null
  refundableQuantity: number | null
  afterSaleUnavailableReason: string | null
  reviewable: boolean
  appendReviewable: boolean
}
export interface Order {
  orderId: Id
  paymentGroupId: string | null
  shopId: Id
  shopName: string
  total: number
  totalNum: number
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
  createTime: string
  orderItems: OrderItem[]
  cancelRefundStatus: 'PENDING' | 'REFUNDING' | 'COMPLETED' | 'FAILED' | null
}
export interface OrderPage {
  list: Order[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}
export interface OrderQueryInput {
  pageNum?: number
  pageSize?: number
  status?: string | number
  spuName?: string
  /** Retained for callers still using the older search_order parameter. */
  keyword?: string
}
export interface OrderDetail extends Order {
  isPayed: 0 | 1 | null
  fees: {
    goodsFee: number
    discountFee: number
    pointsFee: number
    freightFee: number
    payableFee: number
  } | null
  allocations: {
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
  remarks: string | null
  invoice: InvoiceInput | null
  logistics: Logistics
  orderAddr: {
    consignee: string | null
    mobile: string | null
    provinceId: Id | null
    cityId: Id | null
    areaId: Id | null
    province: string | null
    city: string | null
    area: string | null
    addr: string | null
    postCode: string | null
    unavailableReason: string | null
  } | null
  payTime: string | null
  deliveryTime: string | null
  finallyTime: string | null
  cancelTime: string | null
  unavailableReasons: Record<string, string>
}

const consumerActions = new Set<ConsumerOrderAction>([
  'PAY',
  'CANCEL_UNPAID',
  'CANCEL_PAID',
  'CONFIRM_RECEIPT',
  'APPLY_AFTERSALE',
  'REVIEW',
  'APPEND_REVIEW',
  'CHANGE_ADDRESS',
  'VIEW_LOGISTICS',
  'DELETE_RECORD',
])
const orderStatuses = new Set([1, 2, 3, 5, 6])
const refundStatuses = new Set(['PENDING', 'REFUNDING', 'COMPLETED', 'FAILED'])
function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalidTradeResponse()
  return value as Record<string, unknown>
}

function integer(value: unknown, min = 0, max = 1_000_000_000_000): number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min && value <= max
    ? value
    : invalidTradeResponse()
}

function nullableInteger(value: unknown, max = 1_000_000_000_000): number | null {
  return value === null ? null : integer(value, 0, max)
}

function nonEmptyReason(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0
}

function dateTime(value: unknown): string {
  if (
    typeof value !== 'string' ||
    !Number.isFinite(Date.parse(value)) ||
    !/(?:Z|[+-]\d{2}:\d{2})$/i.test(value)
  )
    return invalidTradeResponse()
  return value
}

function nullableDateTime(value: unknown): string | null {
  return value === null ? null : dateTime(value)
}

function nullableOrderGroup(value: unknown): string | null {
  if (value === null) return null
  return typeof value === 'string' &&
    value.length > 0 &&
    value.length <= 80 &&
    /^[A-Za-z0-9_-]+$/.test(value)
    ? value
    : invalidTradeResponse()
}

function parseOrderItem(value: unknown): OrderItem {
  const row = object(value)
  const paidGoodsFee = nullableInteger(row.paidGoodsFee)
  const refundedFee = nullableInteger(row.refundedFee)
  const refundedQuantity = nullableInteger(row.refundedQuantity, 2_147_483_647)
  const refundableFee = nullableInteger(row.refundableFee)
  const refundableQuantity = nullableInteger(row.refundableQuantity, 2_147_483_647)
  const afterSaleUnavailableReason =
    row.afterSaleUnavailableReason === null ? null : requiredString(row.afterSaleUnavailableReason)
  if (
    [paidGoodsFee, refundedFee, refundedQuantity, refundableFee, refundableQuantity].some(
      (item) => item === null,
    ) &&
    !nonEmptyReason(afterSaleUnavailableReason)
  )
    return invalidTradeResponse()
  if (typeof row.reviewable !== 'boolean' || typeof row.appendReviewable !== 'boolean')
    return invalidTradeResponse()
  return {
    orderItemId: decimalId(row.orderItemId),
    spuId: decimalId(row.spuId),
    skuId: decimalId(row.skuId),
    spuName: requiredString(row.spuName),
    skuName: requiredString(row.skuName),
    pic: requiredString(row.pic),
    count: integer(row.count, 1, 2_147_483_647),
    price: integer(row.price),
    spuTotalAmount: integer(row.spuTotalAmount),
    paidGoodsFee,
    refundedFee,
    refundedQuantity,
    refundableFee,
    refundableQuantity,
    afterSaleUnavailableReason,
    reviewable: row.reviewable,
    appendReviewable: row.appendReviewable,
  }
}

function parseOrderSummary(value: unknown, detail: false): Order
function parseOrderSummary(value: unknown, detail: true): OrderDetail
function parseOrderSummary(value: unknown, detail: boolean): Order | OrderDetail {
  const row = object(value)
  const actualTotal = nullableInteger(row.actualTotal)
  const actualTotalUnavailableReason =
    row.actualTotalUnavailableReason === null
      ? null
      : requiredString(row.actualTotalUnavailableReason)
  if (actualTotal === null && !nonEmptyReason(actualTotalUnavailableReason))
    return invalidTradeResponse()
  if (actualTotal !== null && actualTotalUnavailableReason !== null) return invalidTradeResponse()

  const afterSaleEligible = row.afterSaleEligible === null ? null : row.afterSaleEligible
  const refundableFee = nullableInteger(row.refundableFee)
  const refundableQuantity = nullableInteger(row.refundableQuantity, 2_147_483_647)
  const afterSaleUnavailableReason =
    row.afterSaleUnavailableReason === null ? null : requiredString(row.afterSaleUnavailableReason)
  if (afterSaleEligible !== null && typeof afterSaleEligible !== 'boolean')
    return invalidTradeResponse()
  if (
    (refundableFee === null || refundableQuantity === null || afterSaleEligible === null) &&
    !nonEmptyReason(afterSaleUnavailableReason)
  )
    return invalidTradeResponse()
  if (afterSaleEligible === true && (refundableFee === null || refundableQuantity === null))
    return invalidTradeResponse()

  if (!Number.isInteger(row.status) || !orderStatuses.has(Number(row.status)))
    return invalidTradeResponse()
  if (row.isPayed !== undefined && row.isPayed !== null && row.isPayed !== 0 && row.isPayed !== 1)
    return invalidTradeResponse()
  if (detail && row.isPayed === undefined) return invalidTradeResponse()
  if (!Array.isArray(row.orderItems) || row.orderItems.length < 1) return invalidTradeResponse()
  if (
    !Array.isArray(row.availableActions) ||
    row.availableActions.some(
      (action) => typeof action !== 'string' || !consumerActions.has(action as ConsumerOrderAction),
    )
  )
    return invalidTradeResponse()
  const orderItems = row.orderItems.map(parseOrderItem)
  if (
    row.availableActions.includes('APPLY_AFTERSALE') &&
    !orderItems.some(
      (item) =>
        item.refundableFee !== null &&
        item.refundableFee >= 0 &&
        item.refundableQuantity !== null &&
        item.refundableQuantity > 0,
    )
  )
    return invalidTradeResponse()
  if (row.cancelRefundStatus !== null && !refundStatuses.has(String(row.cancelRefundStatus)))
    return invalidTradeResponse()

  const base: Order = {
    orderId: decimalId(row.orderId),
    paymentGroupId: nullableOrderGroup(row.paymentGroupId),
    shopId: decimalId(row.shopId),
    shopName: requiredString(row.shopName),
    total: integer(row.total),
    totalNum: integer(row.totalNum, 0, 2_147_483_647),
    actualTotal,
    actualTotalUnavailableReason,
    paymentUnavailableReason:
      row.paymentUnavailableReason === null ? null : requiredString(row.paymentUnavailableReason),
    afterSaleEligible,
    refundableFee,
    refundableQuantity,
    afterSaleUnavailableReason,
    ...(row.isPayed === undefined ? {} : { isPayed: row.isPayed as 0 | 1 | null }),
    status: Number(row.status) as Order['status'],
    version: integer(row.version, 1, 2_147_483_647),
    availableActions: row.availableActions as ConsumerOrderAction[],
    createTime: dateTime(row.createTime),
    orderItems,
    cancelRefundStatus: row.cancelRefundStatus as Order['cancelRefundStatus'],
  }
  if (
    detail &&
    (!row.unavailableReasons ||
      typeof row.unavailableReasons !== 'object' ||
      Array.isArray(row.unavailableReasons))
  )
    return invalidTradeResponse()
  const rawReasons = object(row.unavailableReasons ?? {})
  const unavailableReasons: Record<string, string> = {}
  for (const [key, reason] of Object.entries(rawReasons))
    unavailableReasons[key] = requiredString(reason)
  if (!detail) return base

  const detailReasons = { ...unavailableReasons }
  const fees =
    row.fees === null
      ? null
      : (() => {
          const value = object(row.fees)
          return {
            goodsFee: integer(value.goodsFee),
            discountFee: integer(value.discountFee),
            pointsFee: integer(value.pointsFee),
            freightFee: integer(value.freightFee),
            payableFee: integer(value.payableFee),
          }
        })()
  if (fees === null && !nonEmptyReason(detailReasons.fees)) return invalidTradeResponse()
  const allocations = row.allocations
  if (!Array.isArray(allocations)) return invalidTradeResponse()
  const parsedAllocations = allocations.map((value) => {
    const item = object(value)
    const nullableFields = [
      'shopCouponFee',
      'platformCouponFee',
      'pointsFee',
      'rewardPoints',
    ] as const
    const parsed = Object.fromEntries(
      nullableFields.map((key) => [
        key,
        key === 'rewardPoints'
          ? nullableInteger(item[key], 2_147_483_647)
          : nullableInteger(item[key]),
      ]),
    ) as Pick<OrderDetail['allocations'][number], (typeof nullableFields)[number]>
    const unavailableReason =
      item.unavailableReason === null ? null : requiredString(item.unavailableReason)
    if (nullableFields.some((key) => parsed[key] === null) && !nonEmptyReason(unavailableReason))
      return invalidTradeResponse()
    return {
      orderItemId: decimalId(item.orderItemId),
      skuId: decimalId(item.skuId),
      goodsFee: integer(item.goodsFee),
      shopCouponFee: parsed.shopCouponFee,
      platformCouponFee: parsed.platformCouponFee,
      pointsFee: parsed.pointsFee,
      payableGoodsFee: integer(item.payableGoodsFee),
      rewardPoints: parsed.rewardPoints,
      unavailableReason,
    }
  })
  const rawAddress = row.orderAddr
  const orderAddr =
    rawAddress === null
      ? null
      : (() => {
          const address = object(rawAddress)
          const result = {
            consignee: nullableString(address.consignee),
            mobile: nullableString(address.mobile),
            provinceId: nullableDecimalId(address.provinceId),
            cityId: nullableDecimalId(address.cityId),
            areaId: nullableDecimalId(address.areaId),
            province: nullableString(address.province),
            city: nullableString(address.city),
            area: nullableString(address.area),
            addr: nullableString(address.addr),
            postCode: nullableString(address.postCode),
            unavailableReason: nullableString(address.unavailableReason),
          }
          if (
            [result.provinceId, result.cityId, result.areaId].some((item) => item === null) &&
            !nonEmptyReason(result.unavailableReason)
          )
            return invalidTradeResponse()
          return result
        })()
  if (orderAddr === null && !nonEmptyReason(detailReasons.orderAddr)) return invalidTradeResponse()
  const invoice =
    row.invoice === null
      ? null
      : (() => {
          const value = object(row.invoice)
          if (!['NONE', 'ORDINARY', 'VAT'].includes(String(value.type)))
            return invalidTradeResponse()
          const fields = [
            'title',
            'taxNumber',
            'bankName',
            'bankAccount',
            'companyAddress',
            'companyPhone',
          ] as const
          const parsed: InvoiceInput = { type: value.type as InvoiceInput['type'] }
          for (const key of fields)
            if (value[key] !== undefined) parsed[key] = requiredString(value[key])
          return parsed
        })()
  if (invoice === null && !nonEmptyReason(detailReasons.invoice)) return invalidTradeResponse()
  const remarks = nullableString(row.remarks)
  if (remarks === null && !nonEmptyReason(detailReasons.remarks)) return invalidTradeResponse()
  const logistics = parseLogistics(row.logistics)
  return {
    ...base,
    isPayed: row.isPayed as 0 | 1 | null,
    fees,
    allocations: parsedAllocations,
    remarks,
    invoice,
    logistics,
    orderAddr,
    payTime: nullableDateTime(row.payTime),
    deliveryTime: nullableDateTime(row.deliveryTime),
    finallyTime: nullableDateTime(row.finallyTime),
    cancelTime: nullableDateTime(row.cancelTime),
    unavailableReasons: detailReasons,
  }
}

export function parseLogistics(value: unknown): Logistics {
  const row = object(value)
  if (
    ![
      'CREATED',
      'COLLECTED',
      'IN_TRANSIT',
      'OUT_FOR_DELIVERY',
      'DELIVERED',
      'EXCEPTION',
      'UNAVAILABLE',
    ].includes(String(row.status)) ||
    !Array.isArray(row.events)
  )
    return invalidTradeResponse()
  const events = row.events.map((value): LogisticsEvent => {
    const event = object(value)
    if (
      ![
        'CREATED',
        'COLLECTED',
        'IN_TRANSIT',
        'OUT_FOR_DELIVERY',
        'DELIVERED',
        'EXCEPTION',
      ].includes(String(event.status))
    )
      return invalidTradeResponse()
    return {
      time: dateTime(event.time),
      status: event.status as LogisticsEvent['status'],
      description: requiredString(event.description),
      location: requiredString(event.location),
    }
  })
  const mode = row.mode === null ? null : row.mode
  if (mode !== null && mode !== 'TEST' && mode !== 'LIVE') return invalidTradeResponse()
  return {
    carrierCode: nullableString(row.carrierCode),
    carrierName: nullableString(row.carrierName),
    trackingNumber: nullableString(row.trackingNumber),
    mode: mode as Logistics['mode'],
    status: row.status as Logistics['status'],
    events,
    updatedAt: nullableDateTime(row.updatedAt),
    unavailableReason: nullableString(row.unavailableReason),
  }
}

export function parseOrderPage(value: unknown): OrderPage {
  const row = object(value)
  if (!Array.isArray(row.list)) return invalidTradeResponse()
  const total = integer(row.total, 0, Number.MAX_SAFE_INTEGER)
  const pages = integer(row.pages, 0, Number.MAX_SAFE_INTEGER)
  const pageNum = integer(row.pageNum, 1, 500)
  const pageSize = integer(row.pageSize, 1, 100)
  if (pages !== Math.ceil(total / pageSize)) return invalidTradeResponse()
  return {
    list: row.list.map((item) => parseOrderSummary(item, false)),
    total,
    pages,
    pageNum,
    pageSize,
  }
}

export function parseOrderDetail(value: unknown): OrderDetail {
  return parseOrderSummary(value, true)
}
export interface CancelInput {
  version: number
  reason: string
}
export interface CancelResult {
  orderId: Id
  status: 1 | 2 | 3 | 5 | 6
  refundId: Id | null
  paymentGroupId: string | null
  requiresRequote: boolean
  replacementQuoteId: string | null
  operationState: 'COMPLETED' | 'PROCESSING' | 'UNKNOWN'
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
const user = '/mall4cloud_user'
const payment = '/mall4cloud_payment/a/payment'
function addressWriteResult(
  value: unknown,
  input: AddressWriteInput,
  previous?: AddressUpdateInput,
) {
  const address = parseAddress(value)
  const fields = [
    'consignee',
    'mobile',
    'provinceId',
    'cityId',
    'areaId',
    'province',
    'city',
    'area',
    'addr',
    'postCode',
  ] as const
  if (fields.some((field) => address[field] !== input[field]) || address.unavailableReason !== null)
    return invalidTradeResponse()
  if (
    previous &&
    (address.addrId !== previous.addrId ||
      address.version !== previous.version + 1 ||
      address.isDefault !== input.isDefault)
  )
    return invalidTradeResponse()
  if (!previous && (address.version !== 1 || (input.isDefault === 1 && address.isDefault !== 1)))
    return invalidTradeResponse()
  return address
}
export const tradeApi = {
  addresses: async (signal?: AbortSignal): Promise<Address[]> => {
    const rows = await request<unknown>('GET', `${user}/user_addr/list`, { signal })
    if (!Array.isArray(rows)) return invalidTradeResponse()
    return rows.map(parseAddress)
  },
  address: async (addrId: Id, signal?: AbortSignal): Promise<Address> =>
    parseAddress(
      await request<unknown>('GET', `${user}/user_addr`, { params: { addrId }, signal }),
    ),
  areas: async (parentId = '0', signal?: AbortSignal): Promise<Area[]> =>
    parseAreas(
      await request<unknown>('GET', `${user}/area/list_by_pid`, {
        params: { pid: parentId },
        signal,
      }),
      parentId,
    ),
  createAddress: async (data: AddressWriteInput): Promise<Address> =>
    addressWriteResult(await request<unknown>('POST', `${user}/user_addr`, { data }), data),
  updateAddress: async (data: AddressUpdateInput): Promise<Address> =>
    addressWriteResult(await request<unknown>('PUT', `${user}/user_addr`, { data }), data, data),
  deleteAddress: (addrId: Id, version: number) =>
    request<void>('DELETE', `${user}/user_addr`, { params: { addrId, version } }),
  quote: (data: QuoteInput, signal?: AbortSignal) =>
    request<Quote>('POST', `${order}/a/checkout/quote`, { data, signal }),
  buyNowQuote: (data: BuyNowQuoteInput, signal?: AbortSignal) =>
    request<Quote>('POST', `${order}/a/checkout/buy-now/quote`, { data, signal }),
  quoteRecovery: (quoteId: string) =>
    request<QuoteRecovery>('GET', `${order}/a/checkout/quotes/${encodeURIComponent(quoteId)}`),
  submit: (quoteId: string, key: string) =>
    request<TradeCreated>('POST', `${order}/a/checkout/submit`, {
      data: { quoteId },
      headers: { 'Idempotency-Key': key },
    }),
  requote: (data: RequoteInput, key?: string) =>
    request<Quote>('POST', `${order}/a/checkout/requote`, {
      data,
      headers: key ? { 'Idempotency-Key': key } : undefined,
    }),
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
  orders: async (params: OrderQueryInput = {}, signal?: AbortSignal): Promise<OrderPage> =>
    parseOrderPage(
      await request<unknown>('GET', `${order}/p/myOrder/search_order`, {
        params: { pageNum: 1, pageSize: 20, ...params },
        signal,
      }),
    ),
  order: async (orderId: Id, signal?: AbortSignal): Promise<OrderDetail> =>
    parseOrderDetail(
      await request<unknown>('GET', `${order}/p/myOrder/order_detail`, {
        params: { orderId },
        signal,
      }),
    ),
  cancel: (id: Id, data?: CancelInput, key?: string) =>
    request<CancelResult>('PUT', `${order}/p/myOrder/cancel/${encodeURIComponent(id)}`, {
      data,
      headers: key ? { 'Idempotency-Key': key } : undefined,
    }),
  cancelPaid: (id: Id, data: CancelInput, key: string) =>
    request<CancelResult>('POST', `${order}/a/orders/${encodeURIComponent(id)}/cancel-paid`, {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  deleteOrderRecord: (id: Id, version: number) =>
    request<void>('DELETE', `${order}/p/myOrder/${encodeURIComponent(id)}`, {
      params: { version },
    }),
  receipt: async (id: Id, data?: VersionInput): Promise<OrderDetail> =>
    parseOrderDetail(
      await request<unknown>('PUT', `${order}/p/myOrder/receipt/${encodeURIComponent(id)}`, {
        data,
      }),
    ),
}
