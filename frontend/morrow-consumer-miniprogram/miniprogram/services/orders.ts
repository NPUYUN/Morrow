import { money } from './catalog'
import { protectedRequest } from './session'
import { id, integer, invalid, optionalText, publicImage, row, rows, string } from './transport'

const checkout = '/mall4cloud_order/a/checkout'
const orders = '/mall4cloud_order/p/myOrder'
const payments = '/mall4cloud_payment/a/payment'

export const opaque = (value: unknown) =>
  typeof value === 'string' && /^[A-Za-z0-9_-]{1,160}$/.test(value) ? value : invalid()
const nullMoney = (value: unknown) =>
  value === null || value === undefined ? null : integer(value)
export const amount = (value: unknown) => {
  const fee = nullMoney(value)
  return fee === null ? '待确认' : '¥' + money(fee)
}
export const dateText = (value: unknown) => optionalText(value).replace('T', ' ').slice(0, 16)

function liveUntil(expiresAt: unknown, serverTime: unknown) {
  const difference = Date.parse(string(expiresAt)) - Date.parse(string(serverTime))
  if (!Number.isFinite(difference)) return invalid()
  return Date.now() + Math.max(0, difference)
}

export interface QuoteItem {
  id: string
  name: string
  skuName: string
  count: number
  image: string
  total: string
}
export interface QuoteCoupon {
  couponId: string
  shopId: string | null
  name: string
  available: boolean
}
export interface Quote {
  availableCoupons: QuoteCoupon[]
  availablePoints: number
  id: string
  deadline: number
  fees: { goods: string; discount: string; points: string; freight: string; payable: string }
  shops: { id: string; name: string; items: QuoteItem[]; payable: string }[]
}
function feeFields(value: Record<string, unknown>) {
  return {
    goods: amount(integer(value.goodsFee)),
    discount: amount(integer(value.discountFee)),
    points: amount(integer(value.pointsFee)),
    freight: amount(integer(value.freightFee)),
    payable: amount(integer(value.payableFee)),
  }
}
function quote(value: unknown): Quote {
  const data = row(value)
  return {
    availablePoints: integer(data.availablePoints),
    availableCoupons: rows(data.availableCoupons).map((value) => {
      const item = row(value)
      return {
        couponId: id(item.couponId),
        shopId: item.shopId == null ? null : id(item.shopId),
        name: string(item.name),
        available: item.available === true,
      }
    }),
    id: opaque(data.quoteId),
    deadline: liveUntil(data.expiresAt, data.serverTime),
    fees: feeFields(data),
    shops: rows(data.shops).map((value) => {
      const shop = row(value)
      return {
        id: id(shop.shopId),
        name: string(shop.shopName),
        payable: amount(integer(shop.payableFee)),
        items: rows(shop.items).map((value): QuoteItem => {
          const data = row(value)
          return {
            id: id(data.skuId),
            name: string(data.name),
            skuName: string(data.skuName),
            count: integer(data.count, 1),
            image: publicImage(data.imgUrl),
            total: amount(integer(data.itemTotalFee)),
          }
        }),
      }
    }),
  }
}
export type QuoteInput = (
  { cartItemIds: string[]; addressId: string } | { skuId: string; count: number; addressId: string }
) & {
  platformCouponId?: string
  shopCouponIds?: Record<string, string>
  points?: number
  remarksByShop?: Record<string, string>
  invoice?: Record<string, string>
}

export async function makeQuote(input: QuoteInput) {
  return quote(
    await protectedRequest('POST', checkout + ('skuId' in input ? '/buy-now/quote' : '/quote'), {
      data: input,
    }),
  )
}
function trade(value: unknown) {
  const data = row(value)
  const paymentGroupId = opaque(data.paymentGroupId)
  const orderIds = rows(data.orders).map((value) => id(row(value).orderId))
  if (!orderIds.length) return invalid()
  return { paymentGroupId, orderIds }
}
export const submitQuote = async (quoteId: string, key: string) =>
  trade(
    await protectedRequest('POST', checkout + '/submit', {
      data: { quoteId: opaque(quoteId) },
      key,
    }),
  )

export async function recoverQuote(quoteId: string) {
  const data = row(await protectedRequest('GET', checkout + '/quotes/' + opaque(quoteId)))
  const status = string(data.status)
  if (!['VALID', 'EXPIRED', 'SUBMITTING', 'SUBMITTED', 'REJECTED'].includes(status))
    return invalid()
  const current = data.quote == null ? null : quote(data.quote)
  if (current && current.id !== quoteId) return invalid()
  const created = data.trade == null ? null : trade(data.trade)
  if (status === 'SUBMITTED' && !created) return invalid()
  return { status, quote: current, trade: created }
}

const statusLabels: Record<number, string> = {
  1: '待付款',
  2: '待发货',
  3: '待收货',
  5: '已完成',
  6: '已关闭',
}
export interface OrderItem {
  id: string
  productId: string
  title: string
  skuName: string
  image: string
  count: number
  unitPrice: string
  reviewable: boolean
  appendReviewable: boolean
}
export interface Order {
  id: string
  shop: string
  status: number
  statusText: string
  payable: string
  payableReason: string
  paymentGroupId: string
  paymentUnavailableReason: string
  createdAt: string
  items: OrderItem[]
  version: number
  canPay: boolean
  canCancel: boolean
  canReceive: boolean
  canHide: boolean
  canApply: boolean
  canReview: boolean
  canAppend: boolean
  canLogistics: boolean
  address: { name: string; mobile: string; text: string } | null
}
function order(value: unknown): Order {
  const data = row(value),
    status = integer(data.status, 1),
    actions = rows(data.availableActions).map(string)
  if (!statusLabels[status]) return invalid()
  const recipient = data.orderAddr ? row(data.orderAddr) : null
  const paymentGroupId = data.paymentGroupId == null ? '' : opaque(data.paymentGroupId)
  return {
    id: id(data.orderId),
    shop: string(data.shopName),
    status,
    statusText: statusLabels[status],
    payable: amount(data.actualTotal),
    payableReason: optionalText(data.actualTotalUnavailableReason),
    paymentGroupId,
    paymentUnavailableReason: optionalText(data.paymentUnavailableReason),
    createdAt: dateText(data.createTime),
    items: rows(data.orderItems).map((value): OrderItem => {
      const entry = row(value)
      return {
        id: id(entry.orderItemId),
        productId: id(entry.spuId),
        title: string(entry.spuName),
        skuName: string(entry.skuName),
        image: publicImage(entry.pic),
        count: integer(entry.count, 1),
        unitPrice: amount(integer(entry.price)),
        reviewable: entry.reviewable === true,
        appendReviewable: entry.appendReviewable === true,
      }
    }),
    version: integer(data.version, 1),
    canPay: Boolean(paymentGroupId) && actions.includes('PAY'),
    canCancel: actions.includes('CANCEL_UNPAID') || actions.includes('CANCEL_PAID'),
    canReceive: actions.includes('CONFIRM_RECEIPT'),
    canHide: actions.includes('DELETE_RECORD'),
    canApply: actions.includes('APPLY_AFTERSALE'),
    canReview: actions.includes('REVIEW'),
    canAppend: actions.includes('APPEND_REVIEW'),
    canLogistics: actions.includes('VIEW_LOGISTICS'),
    address: recipient
      ? {
          name: optionalText(recipient.consignee),
          mobile: optionalText(recipient.mobile),
          text: [recipient.province, recipient.city, recipient.area, recipient.addr]
            .map(optionalText)
            .filter(Boolean)
            .join(' '),
        }
      : null,
  }
}
export async function readOrders(status?: number, pageNum = 1) {
  const data = row(
    await protectedRequest('GET', orders + '/search_order', {
      query: { status, pageNum, pageSize: 20 },
    }),
  )
  return { list: rows(data.list).map(order), pages: integer(data.pages) }
}
export async function readOrder(orderId: string) {
  const data = order(
    await protectedRequest('GET', orders + '/order_detail', { query: { orderId: id(orderId) } }),
  )
  if (data.id !== orderId) return invalid()
  return data
}
export const cancelOrder = (
  orderId: string,
  input: { version: number; reason: string },
  key: string,
  paid = false,
) =>
  protectedRequest(
    paid ? 'POST' : 'PUT',
    paid
      ? '/mall4cloud_order/a/orders/' + id(orderId) + '/cancel-paid'
      : orders + '/cancel/' + id(orderId),
    { data: input, key },
  )
export const receiveOrder = (entry: Order) =>
  protectedRequest('PUT', orders + '/receipt/' + id(entry.id), { data: { version: entry.version } })
export const hideOrder = (entry: Order) =>
  protectedRequest('DELETE', orders + '/' + id(entry.id), { query: { version: entry.version } })

export async function readLogistics(orderId: string) {
  const item = row(
    await protectedRequest('GET', '/mall4cloud_order/a/orders/' + id(orderId) + '/logistics'),
  )
  const labels: Record<string, string> = {
    CREATED: '等待揽收',
    COLLECTED: '已揽收',
    IN_TRANSIT: '运输中',
    OUT_FOR_DELIVERY: '派送中',
    DELIVERED: '已签收',
    EXCEPTION: '物流异常',
    UNAVAILABLE: '暂无物流',
  }
  const status = string(item.status)
  if (!labels[status]) return invalid()
  return {
    status: labels[status],
    carrier: optionalText(item.carrierName),
    trackingNumber: optionalText(item.trackingNumber),
    mode: optionalText(item.mode),
    reason: optionalText(item.unavailableReason),
    events: rows(item.events).map((value, index) => {
      const event = row(value)
      return {
        id: String(index),
        time: dateText(event.time),
        description: string(event.description),
        location: optionalText(event.location),
      }
    }),
  }
}

export const paymentLabels: Record<string, string> = {
  PENDING: '待支付',
  PROCESSING: '支付处理中',
  SUCCEEDED: '已支付',
  FAILED: '支付失败',
  UNKNOWN: '支付结果待确认',
  CLOSED: '已关闭',
}
const channelLabels: Record<string, string> = {
  ALIPAY: '支付宝',
  WECHAT: '微信支付',
  PAYPAL: 'PayPal',
  BALANCE: '余额支付',
}
export interface PaymentGroup {
  id: string
  status: string
  statusText: string
  payable: string
  deadline: number
  version: number
  orders: string[]
  channels: {
    code: string
    label: string
    enabled: boolean
    mode: string
    modeText: string
    reason: string
  }[]
}
export async function readPaymentGroup(groupId: string): Promise<PaymentGroup> {
  const data = row(await protectedRequest('GET', payments + '/groups/' + opaque(groupId)))
  const status = string(data.status)
  if (!paymentLabels[status] || opaque(data.paymentGroupId) !== groupId || data.currency !== 'CNY')
    return invalid()
  return {
    id: groupId,
    status,
    statusText: paymentLabels[status],
    payable: amount(integer(data.payableFee)),
    deadline: liveUntil(data.expiresAt, data.serverTime),
    version: integer(data.version, 1),
    orders: rows(data.orderIds).map(id),
    channels: rows(data.channels).map((value) => {
      const channel = row(value),
        code = string(channel.code),
        mode = string(channel.mode)
      if (!channelLabels[code] || !['TEST', 'SANDBOX', 'LIVE'].includes(mode)) return invalid()
      const usable = mode === 'TEST' || (mode === 'SANDBOX' && code !== 'WECHAT')
      return {
        code,
        label: channelLabels[code],
        enabled: channel.enabled === true && usable,
        mode,
        modeText: mode === 'TEST' ? '测试通道' : mode === 'SANDBOX' ? '官方沙箱' : '',
        reason:
          optionalText(channel.unavailableReason) || (!usable ? '该渠道暂未在小程序开通。' : ''),
      }
    }),
  }
}
export interface PaymentAttempt {
  id: string
  channel: string
  status: string
  statusText: string
  mode: string
  reason: string
  url: string
}
function paymentAttempt(value: unknown, groupId: string): PaymentAttempt {
  const data = row(value),
    status = string(data.status),
    mode = string(data.mode)
  if (
    !paymentLabels[status] ||
    opaque(data.paymentGroupId) !== groupId ||
    !['TEST', 'SANDBOX', 'LIVE'].includes(mode)
  )
    return invalid()
  const action = data.action ? row(data.action) : null
  const url =
    mode === 'SANDBOX' &&
    action &&
    ['REDIRECT', 'QR'].includes(String(action.type)) &&
    /^https:\/\/[^\s]+$/.test(String(action.url))
      ? String(action.url)
      : ''
  return {
    id: opaque(data.attemptId),
    channel: string(data.channel),
    status,
    statusText: paymentLabels[status],
    mode,
    reason: optionalText(data.failureReason),
    url,
  }
}
export const startPayment = async (
  groupId: string,
  channel: string,
  key: string,
  paymentPassword?: string,
) =>
  paymentAttempt(
    await protectedRequest('POST', payments + '/groups/' + opaque(groupId) + '/attempts', {
      data: channel === 'BALANCE' ? { channel, paymentPassword } : { channel },
      key,
    }),
    groupId,
  )
export const readAttempt = async (groupId: string, attemptId: string) =>
  paymentAttempt(
    await protectedRequest('GET', payments + '/attempts/' + opaque(attemptId)),
    groupId,
  )
export const closePayment = (
  groupId: string,
  input: { version: number; reason: string },
  key: string,
) =>
  protectedRequest('POST', payments + '/groups/' + opaque(groupId) + '/close', { data: input, key })
