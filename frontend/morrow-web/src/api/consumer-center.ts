import { ApiError, request } from './client'
import { validPublicId } from './public-commerce'
import type { Product } from './shop'

export interface ConsumerPage<T> {
  list: T[]
  total: number
  pageNum: number
  pageSize: number
  pages: number
}

export interface FavoriteCard extends Product {
  shopId: string
  shopName: string
  saleStatus: string
  unavailableReason?: string | null
}

export interface ShopSearchCard {
  shopId: string
  shopName: string
  logoUrl: string | null
  description: string
  businessStatus: 'OPEN' | 'CLOSED' | 'NOT_OPEN'
}

export interface ConsumerProfile {
  nickname: string
  avatarUrl: string | null
  phone?: string
  gender?: 'UNDISCLOSED' | 'FEMALE' | 'MALE'
  birthday?: string | null
  email?: string
  memberLevel?: string
  version?: number
}

export interface ProfileEdit {
  nickname: string
  gender: ConsumerProfile['gender']
  birthday: string | null
  email: string
  avatarFileId?: string
  version: number
}

export interface Coupon {
  couponId: string
  couponInstanceId?: string
  name: string
  scope: 'SHOP' | 'PLATFORM'
  thresholdFee: number
  discountFee: number
  remainingQuantity: number
  expiresAt: string
  status: string
  canClaim?: boolean
  reason?: string | null
  instanceStatus?: string
  unavailableReason?: string | null
}

export interface Activity {
  productsStatus?: 'AVAILABLE' | 'EMPTY' | 'UNAVAILABLE' | 'NOT_REQUESTED'
  transactionEnabled?: boolean
  serverTime?: string
  activityId: string
  name: string
  bannerUrl: string
  startsAt: string
  endsAt: string
  status: 'SCHEDULED' | 'ACTIVE' | 'ENDED'
  products: Product[]
}

export interface PointsAccount {
  version: number
  availablePoints: number
  reservedPoints: number
  expiringPoints: number
  nextExpiryAt: string | null
  signedToday: boolean
  consecutiveDays: number
}

export interface PointsEntry {
  entryId: string
  remark: string
  type: string
  delta: number
  balanceAfter: number
  createdAt: string
}

export interface ExchangeProduct {
  exchangeProductId: string
  name: string
  imgUrl: string
  pointsRequired: number
  availableStock: number
  perUserLimit: number
  skuName: string
  version: number
  status: number
}

export interface ExchangeOrder {
  exchangeOrderId: string
  orderId: string
  pointsUsed: number
  freightFee: number
  freightPaymentGroupId: string | null
  status: string
  createdAt: string
  version: number
  orderType: 'POINT_EXCHANGE'
}

export interface AccountMessage {
  messageId: string
  title: string
  content: string
  type: string
  createdAt: string
  readAt: string | null
  target: {
    type: 'ORDER' | 'AFTERSALE' | 'POINTS' | 'SHOP_APPLICATION' | 'SECURITY' | 'NONE'
    id: string | null
  }
}

export interface Balance {
  balanceFee: number
  reservedFee: number
  availableFee: number
  currency: 'CNY'
  mode: 'TEST' | 'LIVE'
  version: number
  paymentPasswordSet: boolean
}

export interface BalanceEntry {
  entryId: string
  type: string
  deltaFee: number
  balanceAfterFee: number
  reservedAfterFee: number
  remark: string
  businessId: string
  createdAt: string
}

export interface Preferences {
  siteMessages: boolean
  smsExpiryReminder: boolean
  wechatExpiryReminder: boolean
  version: number
}

export interface ApplicationDraft {
  shopName: string
  contactName: string
  contactPhone: string
  categoryIds: string[]
  description: string
  businessAddress: string
  qualificationFileIds: string[]
  version: number
}

export interface ShopApplication extends ApplicationDraft {
  applicationId: string
  status: 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'REJECTED'
  rejectionReason: string | null
  shopId: string | null
  merchantUserName: string | null
  merchantActivated: boolean
}

const user = '/mall4cloud_user/a'
const product = '/mall4cloud_product/a'
const promo = '/mall4cloud_multishop/ua'
const application = '/mall4cloud_multishop/a/shop-application'
const order = '/mall4cloud_order/a'
const balance = '/mall4cloud_payment/a/balance'
const auth = '/mall4cloud_auth'

const invalid = () => new ApiError('商城返回的数据不完整，请刷新重试。', 'INVALID_RESPONSE', 502)

function pathId(id: string) {
  if (!validPublicId(id)) throw new Error('编号格式不正确。')
  return encodeURIComponent(id)
}

async function page<T>(path: string, pageNum: number, query: object = {}, signal?: AbortSignal) {
  const value = await request<ConsumerPage<T>>('GET', path, {
    params: { pageNum, pageSize: 12, ...query },
    signal,
  })
  if (
    !value ||
    !Array.isArray(value.list) ||
    !Number.isSafeInteger(value.total) ||
    value.total < 0 ||
    !Number.isSafeInteger(value.pages) ||
    value.pages < 0 ||
    value.pageNum !== pageNum
  )
    throw invalid()
  return value
}

async function favoriteStatus(
  method: 'GET' | 'PUT',
  spuId: string,
  selected?: boolean,
  signal?: AbortSignal,
) {
  const path = `${product}/favorites`
  const result = await request<{ spuId: string; selected: boolean }>(
    method,
    method === 'GET' ? `${path}/${pathId(spuId)}` : path,
    { data: method === 'PUT' ? { spuId, selected } : undefined, signal },
  )
  if (result?.spuId !== spuId || typeof result.selected !== 'boolean') throw invalid()
  return result
}

const idempotent = <T>(path: string, key: string, data?: object) =>
  request<T>('POST', path, { data, headers: { 'Idempotency-Key': key } })

export const consumerCenter = {
  favorites: (number: number, signal?: AbortSignal) =>
    page<FavoriteCard>(`${product}/favorites/page`, number, {}, signal),
  favorite: (spuId: string, signal?: AbortSignal) =>
    favoriteStatus('GET', spuId, undefined, signal),
  setFavorite: (spuId: string, selected: boolean) => favoriteStatus('PUT', spuId, selected),
  searchShops: (number: number, keyword: string, signal?: AbortSignal) =>
    page<ShopSearchCard>(`${promo}/shops/page`, number, { keyword: keyword || undefined }, signal),
  async profile(signal?: AbortSignal): Promise<ConsumerProfile> {
    const value = await request<ConsumerProfile & { nickName?: string; pic?: string }>(
      'GET',
      `${user}/user/simple_info`,
      { signal },
    )
    if (!value || typeof (value.nickname ?? value.nickName) !== 'string') throw invalid()
    return {
      ...value,
      nickname: value.nickname ?? value.nickName ?? '',
      avatarUrl: value.avatarUrl ?? value.pic ?? null,
    }
  },
  updateProfile: (data: ProfileEdit) => request<ConsumerProfile>('POST', `${user}/user`, { data }),
  changePassword: (oldPassword: string, newPassword: string) =>
    request<null>('PUT', `${auth}/update_password`, { data: { oldPassword, newPassword } }),
  coupons: (number: number, signal?: AbortSignal) =>
    page<Coupon>(`${promo}/coupons/page`, number, {}, signal),
  productCoupons: (spuId: string, loggedIn: boolean, signal?: AbortSignal) =>
    page<Coupon>(
      loggedIn ? `${user}/coupons/eligibility` : `${promo}/coupons/available`,
      1,
      { spuId: pathId(spuId) },
      signal,
    ),
  myCoupons: (number: number, instanceStatus: string, signal?: AbortSignal) =>
    page<Coupon>(
      `${user}/coupons/page`,
      number,
      { instanceStatus: instanceStatus || undefined },
      signal,
    ),
  claim: (id: string, key: string) =>
    idempotent<Coupon>(`${user}/coupons/${pathId(id)}/claim`, key),
  activities: (number: number, signal?: AbortSignal) =>
    page<Activity>(`${promo}/activities/page`, number, {}, signal),
  activity: (id: string, signal?: AbortSignal) =>
    request<Activity>('GET', `${promo}/activities/${pathId(id)}`, { signal }),
  points: (signal?: AbortSignal) =>
    request<PointsAccount>('GET', `${user}/points/account`, { signal }),
  pointsLedger: (number: number, signal?: AbortSignal) =>
    page<PointsEntry>(`${user}/points/ledger`, number, {}, signal),
  signIn: (key: string) => idempotent<unknown>(`${user}/points/sign-in`, key),
  exchanges: (number: number, signal?: AbortSignal) =>
    page<ExchangeProduct>('/mall4cloud_product/ua/exchanges/page', number, {}, signal),
  exchangeOrders: (number: number, signal?: AbortSignal) =>
    page<ExchangeOrder>(`${order}/exchange-orders/page`, number, {}, signal),
  exchange: (
    data: { exchangeProductId: string; addressId: string; quantity: number },
    key: string,
  ) => idempotent<ExchangeOrder>(`${order}/exchange-orders`, key, data),
  cancelExchange: (id: string, data: { version: number; reason: string }, key: string) =>
    idempotent<ExchangeOrder>(`${order}/exchange-orders/${pathId(id)}/cancel`, key, data),
  exchangeOrder: (id: string, signal?: AbortSignal) =>
    request<ExchangeOrder>('GET', `${order}/exchange-orders/${pathId(id)}`, { signal }),
  messages: async (number: number, unreadOnly: boolean, signal?: AbortSignal) => {
    const value = await page<AccountMessage>(
      `${user}/messages/page`,
      number,
      { unreadOnly },
      signal,
    )
    const unreadCount = (value as ConsumerPage<AccountMessage> & { unreadCount: number })
      .unreadCount
    if (!Number.isSafeInteger(unreadCount) || unreadCount < 0) throw invalid()
    for (const item of value.list) {
      if (
        !item ||
        typeof item.messageId !== 'string' ||
        !validPublicId(item.messageId) ||
        typeof item.title !== 'string' ||
        typeof item.content !== 'string' ||
        !['ORDER', 'AFTERSALE', 'POINTS_EXPIRY', 'SYSTEM', 'SECURITY', 'SHOP_APPLICATION'].includes(
          item.type,
        ) ||
        !Number.isFinite(Date.parse(item.createdAt)) ||
        (item.readAt !== null && !Number.isFinite(Date.parse(item.readAt))) ||
        !item.target ||
        !['ORDER', 'AFTERSALE', 'POINTS', 'SHOP_APPLICATION', 'SECURITY', 'NONE'].includes(
          item.target.type,
        ) ||
        (['ORDER', 'AFTERSALE', 'SHOP_APPLICATION', 'SECURITY'].includes(item.target.type)
          ? typeof item.target.id !== 'string' || !validPublicId(item.target.id)
          : item.target.id !== null)
      )
        throw invalid()
    }
    return { ...value, unreadCount }
  },
  unreadMessages: async (signal?: AbortSignal) => {
    const value = await request<{ unreadCount: number }>('GET', `${user}/messages/unread-count`, {
      signal,
    })
    if (!value || !Number.isSafeInteger(value.unreadCount) || value.unreadCount < 0) throw invalid()
    return value.unreadCount
  },
  readMessages: (ids: string[], all = false) =>
    request<null>('PUT', `${user}/messages/read`, { data: { ids, all } }),
  preferences: (signal?: AbortSignal) =>
    request<Preferences>('GET', `${user}/notification-preferences`, { signal }),
  updatePreferences: (data: Preferences) =>
    request<Preferences>('PUT', `${user}/notification-preferences`, { data }),
  summary: (signal?: AbortSignal) =>
    request<{
      profile: ConsumerProfile
      points: PointsAccount
      availableCouponCount: number
      balanceFee: number
      favoriteCount: number
      unreadMessages: number
      orderCounts: Record<string, number>
    }>('GET', user + '/member/summary', { signal }),
  security: (signal?: AbortSignal) =>
    request<{
      maskedPhone: string
      paymentPasswordSet: boolean
      paymentPasswordVersion: number
      sessions: number
      version: number
    }>('GET', `${auth}/a/security`, { signal }),
  changePhone: (data: {
    newPhone: string
    oldSmsRequestId: string
    oldCode: string
    newSmsRequestId: string
    newCode: string
    version: number
  }) => request<unknown>('PUT', `${auth}/a/phone`, { data }),
  setPaymentPassword: (data: {
    smsRequestId: string
    smsCode: string
    newPassword: string
    version: number
  }) => request<null>('PUT', `${auth}/a/payment-password`, { data }),
  activateMerchant: (
    data: { shopId: string; smsRequestId: string; smsCode: string; newPassword: string },
    key: string,
  ) => idempotent<{ shopId: string }>(`${auth}/a/merchant-activation`, key, data),
  balance: (signal?: AbortSignal) => request<Balance>('GET', balance, { signal }),
  balanceLedger: (number: number, signal?: AbortSignal) =>
    page<BalanceEntry>(`${balance}/ledger`, number, {}, signal),
  shopNameAvailable: (shopName: string) =>
    request<boolean>('GET', `${promo}/shop_detail/check_shop_name`, { params: { shopName } }),
  application: (signal?: AbortSignal) =>
    request<ShopApplication | null>('GET', application, { signal }),
  saveApplication: (data: ApplicationDraft) =>
    request<ShopApplication>('PUT', `${application}/draft`, { data }),
  submitApplication: (data: ApplicationDraft, key: string) =>
    idempotent<ShopApplication>(`${application}/submit`, key, data),
}
