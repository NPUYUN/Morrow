import { ApiError, request } from '../api/client'
import { prototypeMode } from '../lib/mode'
export interface Row {
  id: string
  [key: string]: unknown
}
export interface DashboardOrderItem {
  orderItemId: string
  spuId: string
  skuId: string
  spuName: string
  skuName: string
  count: number
  price: number
  refundableFee: number | null
  refundableQuantity: number | null
  aftersaleEligible: boolean
}
export interface OrderSummary {
  orderId: string
  paymentGroupId: string | null
  shopId: string
  shopName: string
  status: 1 | 2 | 3 | 5 | 6
  actualTotal: number | null
  total: number
  totalNum: number
  createTime: string
  orderItems: DashboardOrderItem[]
  version: number
  availableActions: string[]
  cancelRefundStatus: 'PENDING' | 'REFUNDING' | 'COMPLETED' | 'FAILED' | null
}
export interface ShopApplication {
  shopName: string
  contactName: string
  contactPhone: string
  categoryIds: string[]
  description: string
  businessAddress: string
  qualificationFileIds: string[]
  version: number
  applicationId: string
  status: 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'REJECTED'
  submittedAt: string | null
  decisionAt: string | null
  rejectionReason: string | null
  shopId: string | null
  merchantUserName: string | null
  merchantActivated: boolean
}
export interface Dashboard {
  pendingOrders: number
  pendingAftersales: number
  pendingApplications: number
  pendingProducts: number
  unrepliedReviews: number
  recentOrders: OrderSummary[]
  recentApplications: ShopApplication[]
  generatedAt: string
}

const dashboardCounts = [
  'pendingOrders',
  'pendingAftersales',
  'pendingApplications',
  'pendingProducts',
  'unrepliedReviews',
] as const

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
function isId(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0
}
function isNullableId(value: unknown): value is string | null {
  return value === null || isId(value)
}
function isCount(value: unknown): value is number {
  return Number.isSafeInteger(value) && Number(value) >= 0 && Number(value) <= 2147483647
}
function isNonnegativeInteger(value: unknown): value is number {
  return Number.isSafeInteger(value) && Number(value) >= 0
}
function isUtcTimestamp(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(value) &&
    !Number.isNaN(Date.parse(value))
  )
}
function isDashboardOrderItem(value: unknown): value is DashboardOrderItem {
  if (!isRecord(value)) return false
  return (
    isId(value.orderItemId) &&
    isId(value.spuId) &&
    isId(value.skuId) &&
    typeof value.spuName === 'string' &&
    typeof value.skuName === 'string' &&
    isCount(value.count) &&
    Number(value.count) > 0 &&
    isNonnegativeInteger(value.price) &&
    (value.refundableFee === null || isNonnegativeInteger(value.refundableFee)) &&
    (value.refundableQuantity === null || isCount(value.refundableQuantity)) &&
    typeof value.aftersaleEligible === 'boolean'
  )
}
function isOrderSummary(value: unknown): value is OrderSummary {
  if (!isRecord(value)) return false
  return (
    isId(value.orderId) &&
    isNullableId(value.paymentGroupId) &&
    isId(value.shopId) &&
    typeof value.shopName === 'string' &&
    typeof value.status === 'number' &&
    [1, 2, 3, 5, 6].includes(value.status) &&
    (value.actualTotal === null || isNonnegativeInteger(value.actualTotal)) &&
    isNonnegativeInteger(value.total) &&
    isCount(value.totalNum) &&
    Number(value.totalNum) > 0 &&
    isUtcTimestamp(value.createTime) &&
    Array.isArray(value.orderItems) &&
    value.orderItems.every(isDashboardOrderItem) &&
    isNonnegativeInteger(value.version) &&
    Array.isArray(value.availableActions) &&
    value.availableActions.every((item) => typeof item === 'string') &&
    (value.cancelRefundStatus === null ||
      ['PENDING', 'REFUNDING', 'COMPLETED', 'FAILED'].includes(String(value.cancelRefundStatus)))
  )
}
function isShopApplication(value: unknown): value is ShopApplication {
  if (!isRecord(value)) return false
  return (
    typeof value.shopName === 'string' &&
    typeof value.contactName === 'string' &&
    typeof value.contactPhone === 'string' &&
    Array.isArray(value.categoryIds) &&
    value.categoryIds.every(isId) &&
    typeof value.description === 'string' &&
    typeof value.businessAddress === 'string' &&
    Array.isArray(value.qualificationFileIds) &&
    value.qualificationFileIds.every(isId) &&
    isNonnegativeInteger(value.version) &&
    isId(value.applicationId) &&
    ['DRAFT', 'SUBMITTED', 'APPROVED', 'REJECTED'].includes(String(value.status)) &&
    (value.submittedAt === null || isUtcTimestamp(value.submittedAt)) &&
    (value.decisionAt === null || isUtcTimestamp(value.decisionAt)) &&
    (value.rejectionReason === null || typeof value.rejectionReason === 'string') &&
    isNullableId(value.shopId) &&
    (value.merchantUserName === null || typeof value.merchantUserName === 'string') &&
    typeof value.merchantActivated === 'boolean'
  )
}

export function isDashboard(value: unknown): value is Dashboard {
  if (!isRecord(value)) return false
  const dashboard = value as Partial<Dashboard>
  return (
    dashboardCounts.every((field) => isCount(dashboard[field])) &&
    Array.isArray(dashboard.recentOrders) &&
    dashboard.recentOrders.length <= 5 &&
    dashboard.recentOrders.every(isOrderSummary) &&
    Array.isArray(dashboard.recentApplications) &&
    dashboard.recentApplications.length <= 5 &&
    dashboard.recentApplications.every(isShopApplication) &&
    isUtcTimestamp(dashboard.generatedAt)
  )
}

function readDashboard(value: unknown): Dashboard {
  if (!isDashboard(value)) {
    throw new ApiError('工作台返回的数据不符合 v1 契约。', 'INVALID_RESPONSE', 502, {
      operationState: 'UNKNOWN',
      retryable: true,
    })
  }
  return value
}

export const dashboardApi = {
  dashboard: async (role: 'merchant' | 'platform') =>
    readDashboard(
      await request<unknown>(
        'GET',
        role === 'merchant'
          ? '/mall4cloud_multishop/m/dashboard'
          : '/mall4cloud_platform/p/dashboard',
      ),
    ),
}

function unmigrated<T>(): Promise<T> {
  return Promise.reject(
    new ApiError('此功能暂未开放。', 'NOT_IMPLEMENTED', 501, {
      operationState: 'REJECTED',
      retryable: false,
    }),
  )
}
export const portalApi = {
  dashboard: (role: 'merchant' | 'platform') =>
    prototypeMode
      ? request<Record<string, number>>(
          'GET',
          role === 'merchant'
            ? '/mall4cloud_multishop/m/dashboard'
            : '/mall4cloud_platform/p/dashboard',
        )
      : dashboardApi.dashboard(role),
  member: (key: string): Promise<Record<string, any>> =>
    prototypeMode
      ? request<Record<string, any>>('GET', `/mall4cloud_user/a/member/${key}`)
      : unmigrated(),
  updateMember: (key: string, data: object): Promise<void> =>
    prototypeMode
      ? request<void>('POST', `/mall4cloud_user/a/member/${key}`, { data })
      : unmigrated(),
  adjustStock: (
    data: { skuId: string; delta: number; kind: 'REPLENISH'; reason: string; version: number },
    key: string,
  ) =>
    request<void>('POST', '/mall4cloud_product/m/inventory/adjustments', {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  list: (api: string, params: object = {}) =>
    request<{ list: Row[]; total: number }>('GET', `${api}/page`, { params }),
  save: (api: string, data: object, editing: boolean) =>
    request<void>(editing ? 'PUT' : 'POST', api, { data }),
  remove: (api: string, id: string) => request<void>('DELETE', `${api}/${encodeURIComponent(id)}`),
  action: (api: string, id: string, action: string, data: object = {}) =>
    request<void>('POST', `${api}/${encodeURIComponent(id)}/${action}`, { data }),
}
