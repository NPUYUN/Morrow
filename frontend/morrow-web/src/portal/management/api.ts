import { ApiError, request } from '../../api/client'
import { parseManagedAddress, type AddressInput, type ManagedAddress } from '../../api/addresses'
import { validPublicId } from '../../api/public-commerce'
import { isZeroSettlementId } from './projection-ids'

export type ManagementRole = 'merchant' | 'platform'
export interface ManagementSession {
  sysType: 1 | 2
  tenantId: string
  employeeId: string
  roleIds: string[]
  permissions: string[]
  permissionVersion: number
}
export interface RequestContext {
  token: string
  signal?: AbortSignal
}
export interface ManagedPage<T> {
  list: T[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}
export interface PageQuery {
  pageNum: number
  pageSize: number
  keyword?: string
  status?: string
  replied?: boolean
}
export const aftersaleStatuses = [
  'PENDING_REVIEW',
  'WAIT_RETURN',
  'RETURNING',
  'WAIT_INSPECTION',
  'REFUNDING',
  'COMPLETED',
  'REJECTED',
  'PLATFORM_PENDING',
  'CLOSED',
] as const
export type AftersaleStatus = (typeof aftersaleStatuses)[number]
export interface ManagedAftersale {
  aftersaleId: string
  orderId: string
  shopId: string
  status: AftersaleStatus
  type: 'REFUND_ONLY' | 'RETURN_REFUND'
  items: { orderItemId: string; quantity: number; refundGoodsFee: number }[]
  refundGoodsFee: number
  refundFreightFee: number
  refundTotalFee: number
  reasonCode: string
  description: string
  createdAt: string
  reviewDeadline: string | null
  evidence: { fileId: string; url: string | null; contentType: string; status: string }[]
  returnAddress: ManagedAddress | null
  returnInfo: { method: string; carrierCode: string | null; trackingNumber: string | null } | null
  timeline: {
    time: string | null
    code: string
    title: string
    content: string
    actorType: string
  }[]
  refundId: string | null
  rejectionReason: string | null
  version: number
}
export interface ManagedReview {
  reviewId: string
  spuId: string
  orderItemId: string
  nickname: string
  rating: number
  content: string
  images: string[]
  appendContent: string | null
  appendImages: string[]
  createdAt: string | null
  appendCreatedAt: string | null
  merchantReply: string | null
  rewardGranted: boolean
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  rejectionReason: string | null
  version: number
}
export interface Decision {
  version: number
  decision: 'APPROVE' | 'REJECT'
  reason: string
}
export interface Inspection {
  version: number
  received: boolean
  resellable: boolean
  receivedQuantities: { orderItemId: string; quantity: number; resellableQuantity: number }[]
  evidenceFileIds: string[]
  remark: string
}
export const invalidManagement = (): never => {
  throw new ApiError(
    '返回的管理数据不完整或与当前记录不一致，请重新加载。',
    'INVALID_RESPONSE',
    502,
  )
}
const object = (value: unknown): Record<string, unknown> =>
  !value || typeof value !== 'object' || Array.isArray(value)
    ? invalidManagement()
    : (value as Record<string, unknown>)
const text = (value: unknown): string => (typeof value === 'string' ? value : invalidManagement())
const nullableText = (value: unknown): string | null => (value === null ? null : text(value))
const id = (value: unknown): string =>
  typeof value === 'string' && validPublicId(value) ? value : invalidManagement()
const integer = (value: unknown, min = 0, max = 2147483647): number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= min && value <= max
    ? value
    : invalidManagement()
const fee = (value: unknown) => integer(value, 0, 1_000_000_000_000)
const list = (value: unknown): unknown[] => (Array.isArray(value) ? value : invalidManagement())
const date = (value: unknown): string | null =>
  value === null
    ? null
    : typeof value === 'string' &&
        /T.*(?:Z|[+-]\d\d:\d\d)$/.test(value) &&
        Number.isFinite(Date.parse(value))
      ? value
      : invalidManagement()
export function mediaUrl(value: unknown): string | null {
  if (value === null) return null
  try {
    const url = new URL(text(value))
    if (['https:', 'http:'].includes(url.protocol) && !url.username && !url.password)
      return url.href
  } catch {
    /* handled below */
  }
  return invalidManagement()
}
export function parseManagementSession(value: unknown, role: ManagementRole): ManagementSession {
  const row = object(value),
    expected = role === 'merchant' ? 1 : 2
  if (
    row.sysType !== expected ||
    !(
      typeof row.tenantId === 'string' &&
      (validPublicId(row.tenantId) || (expected === 2 && row.tenantId === '0'))
    )
  )
    return invalidManagement()
  return {
    sysType: expected,
    tenantId: row.tenantId,
    employeeId: id(row.employeeId),
    roleIds: list(row.roleIds).map(id),
    permissions: list(row.permissions).map(text),
    permissionVersion: integer(row.permissionVersion),
  }
}
export function parseManagedPage<T>(
  value: unknown,
  query: PageQuery,
  parse: (row: unknown) => T,
  getId: (row: T) => string,
): ManagedPage<T> {
  const row = object(value),
    total = integer(row.total),
    pages = integer(row.pages)
  if (
    row.pageNum !== query.pageNum ||
    row.pageSize !== query.pageSize ||
    pages !== Math.ceil(total / query.pageSize)
  )
    return invalidManagement()
  const rows = list(row.list).map(parse)
  if (rows.length > query.pageSize || new Set(rows.map(getId)).size !== rows.length)
    return invalidManagement()
  return { list: rows, total, pages, pageNum: query.pageNum, pageSize: query.pageSize }
}
export function parseAftersale(
  value: unknown,
  shopId: string,
  requestedId?: string,
): ManagedAftersale {
  const row = object(value),
    aftersaleId = id(row.aftersaleId)
  if (
    row.shopId !== shopId ||
    (requestedId && aftersaleId !== requestedId) ||
    !aftersaleStatuses.includes(row.status as AftersaleStatus) ||
    !['REFUND_ONLY', 'RETURN_REFUND'].includes(row.type as string)
  )
    return invalidManagement()
  const items = list(row.items).map((value) => {
    const item = object(value)
    return {
      orderItemId: id(item.orderItemId),
      quantity: integer(item.quantity, 1, 999),
      refundGoodsFee: fee(item.refundGoodsFee),
    }
  })
  const refundGoodsFee = fee(row.refundGoodsFee),
    refundFreightFee = fee(row.refundFreightFee),
    refundTotalFee = fee(row.refundTotalFee)
  if (
    !items.length ||
    new Set(items.map((item) => item.orderItemId)).size !== items.length ||
    items.reduce((sum, item) => sum + item.refundGoodsFee, 0) !== refundGoodsFee ||
    refundGoodsFee + refundFreightFee !== refundTotalFee
  )
    return invalidManagement()
  const info = row.returnInfo === null ? null : object(row.returnInfo)
  return {
    aftersaleId,
    orderId: id(row.orderId),
    shopId,
    status: row.status as AftersaleStatus,
    type: row.type as ManagedAftersale['type'],
    items,
    refundGoodsFee,
    refundFreightFee,
    refundTotalFee,
    reasonCode: text(row.reasonCode),
    description: text(row.description),
    createdAt: date(row.createdAt) || invalidManagement(),
    reviewDeadline: date(row.reviewDeadline),
    evidence: list(row.evidence).map((value) => {
      const item = object(value)
      return {
        fileId: id(item.fileId),
        url: mediaUrl(item.url),
        contentType: text(item.contentType),
        status: text(item.status),
      }
    }),
    returnAddress: row.returnAddress === null ? null : parseManagedAddress(row.returnAddress),
    returnInfo: info
      ? {
          method: text(info.method),
          carrierCode: nullableText(info.carrierCode),
          trackingNumber: nullableText(info.trackingNumber),
        }
      : null,
    timeline: list(row.timeline).map((value) => {
      const event = object(value)
      return {
        time: date(event.time),
        code: text(event.code),
        title: text(event.title),
        content: text(event.content),
        actorType: text(event.actorType),
      }
    }),
    refundId:
      row.refundId === null || isZeroSettlementId(row.refundId) ? row.refundId : id(row.refundId),
    rejectionReason: nullableText(row.rejectionReason),
    version: integer(row.version, 1),
  }
}
export function parseManagedReview(
  value: unknown,
  role: ManagementRole,
  requestedId?: string,
): ManagedReview {
  const row = object(value),
    reviewId = id(row.reviewId),
    rating = integer(row.rating, 1, 5)
  if (
    (requestedId && reviewId !== requestedId) ||
    !['PENDING', 'APPROVED', 'REJECTED'].includes(row.status as string) ||
    (role === 'merchant' && row.status !== 'APPROVED')
  )
    return invalidManagement()
  return {
    reviewId,
    spuId: id(row.spuId),
    orderItemId: id(row.orderItemId),
    nickname: text(row.nickname),
    rating,
    content: text(row.content),
    images: list(row.images).map((url) => mediaUrl(url) || invalidManagement()),
    appendContent: nullableText(row.appendContent),
    appendImages: list(row.appendImages).map((url) => mediaUrl(url) || invalidManagement()),
    createdAt: date(row.createdAt),
    appendCreatedAt: date(row.appendCreatedAt),
    merchantReply: nullableText(row.merchantReply),
    rewardGranted: row.rewardGranted === true,
    status: row.status as ManagedReview['status'],
    rejectionReason: nullableText(row.rejectionReason),
    version: integer(row.version, 1),
  }
}
const options = (context: RequestContext) => ({
  expectedSession: context.token,
  signal: context.signal,
})
export const managementApi = {
  permissions: async (role: ManagementRole, context: RequestContext) =>
    parseManagementSession(
      await request<unknown>('GET', '/mall4cloud_rbac/session', options(context)),
      role,
    ),
  aftersales: async (query: PageQuery, shopId: string, context: RequestContext) =>
    parseManagedPage(
      await request<unknown>('GET', '/mall4cloud_order/m/aftersales/page', {
        ...options(context),
        params: query,
      }),
      query,
      (value) => parseAftersale(value, shopId),
      (row) => row.aftersaleId,
    ),
  aftersale: async (id: string, shopId: string, context: RequestContext) =>
    parseAftersale(
      await request<unknown>(
        'GET',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(id)}`,
        options(context),
      ),
      shopId,
      id,
    ),
  decideAftersale: async (
    id: string,
    shopId: string,
    data: Decision,
    key: string,
    context: RequestContext,
  ) => {
    const value = parseAftersale(
      await request<unknown>(
        'POST',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(id)}/review`,
        {
          ...options(context),
          expectedSession: context.token,
          headers: { 'Idempotency-Key': key },
          data,
        },
      ),
      shopId,
      id,
    )
    if (value.version <= data.version) return invalidManagement()
    return value
  },
  inspect: async (
    id: string,
    shopId: string,
    data: Inspection,
    key: string,
    context: RequestContext,
  ) => {
    const value = parseAftersale(
      await request<unknown>(
        'POST',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(id)}/inspect`,
        {
          ...options(context),
          expectedSession: context.token,
          headers: { 'Idempotency-Key': key },
          data,
        },
      ),
      shopId,
      id,
    )
    if (value.version <= data.version) return invalidManagement()
    return value
  },
  returnAddress: async (context: RequestContext) => {
    const value = await request<unknown>(
      'GET',
      '/mall4cloud_multishop/m/return-address',
      options(context),
    )
    return value === null ? null : parseManagedAddress(value)
  },
  saveReturnAddress: async (data: AddressInput & { version: number }, context: RequestContext) => {
    const value = parseManagedAddress(
      await request<unknown>('PUT', '/mall4cloud_multishop/m/return-address', {
        ...options(context),
        data,
      }),
    )
    if (value.version <= data.version) return invalidManagement()
    return value
  },
  reviewPage: async (role: ManagementRole, query: PageQuery, context: RequestContext) =>
    parseManagedPage(
      await request<unknown>(
        'GET',
        `/mall4cloud_product/${role === 'merchant' ? 'm' : 'p'}/reviews/page`,
        { ...options(context), params: query },
      ),
      query,
      (value) => parseManagedReview(value, role),
      (row) => row.reviewId,
    ),
  review: async (role: ManagementRole, id: string, context: RequestContext) =>
    parseManagedReview(
      await request<unknown>(
        'GET',
        `/mall4cloud_product/${role === 'merchant' ? 'm' : 'p'}/reviews/${encodeURIComponent(id)}`,
        options(context),
      ),
      role,
      id,
    ),
  reply: async (id: string, data: { version: number; reply: string }, context: RequestContext) => {
    const value = parseManagedReview(
      await request<unknown>(
        'POST',
        `/mall4cloud_product/m/reviews/${encodeURIComponent(id)}/reply`,
        { ...options(context), data },
      ),
      'merchant',
      id,
    )
    if (value.version <= data.version || value.merchantReply !== data.reply)
      return invalidManagement()
    return value
  },
  auditReview: async (id: string, data: Decision, key: string, context: RequestContext) => {
    const value = parseManagedReview(
      await request<unknown>(
        'POST',
        `/mall4cloud_product/p/reviews/${encodeURIComponent(id)}/review`,
        {
          ...options(context),
          expectedSession: context.token,
          headers: { 'Idempotency-Key': key },
          data,
        },
      ),
      'platform',
      id,
    )
    // A replay returns the current record; a subsequent append may already be pending again.
    if (value.version <= data.version) return invalidManagement()
    return value
  },
}
