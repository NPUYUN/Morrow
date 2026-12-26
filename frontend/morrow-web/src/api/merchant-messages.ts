import { ApiError, request } from './client'
import type { ManagementContext } from '../portal/management-api'

export type MerchantMessageScope = 'ORDER' | 'AFTERSALE'
export interface MerchantMessage {
  messageId: string
  scope: MerchantMessageScope
  eventCode: string
  title: string
  content: string
  targetType: 'ORDER' | 'AFTERSALE'
  targetId: string
  createdAt: string
  read: boolean
}
export interface MerchantMessagePage {
  list: MerchantMessage[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}
export interface MerchantMessageUnread {
  orders: number | null
  aftersales: number | null
  total: number
}

export function merchantMessageTargetPath(
  message: Pick<MerchantMessage, 'targetType' | 'targetId'>,
) {
  const id = encodeURIComponent(decimalId(message.targetId))
  return message.targetType === 'ORDER' ? `/orders/${id}` : `/aftersales/${id}`
}

const invalid = (): never => {
  throw new ApiError('商家消息响应与当前契约不符，请重新加载。', 'INVALID_RESPONSE', 502)
}
const decimalId = (value: unknown): string => {
  if (typeof value !== 'string' || !/^[1-9]\d{0,18}$/.test(value)) return invalid()
  try {
    if (BigInt(value) > 9223372036854775807n) return invalid()
  } catch {
    return invalid()
  }
  return value
}
const nonnegativeInt = (value: unknown): number | null =>
  value === null
    ? null
    : Number.isSafeInteger(value) && Number(value) >= 0
      ? Number(value)
      : invalid()

export function parseMerchantMessage(value: unknown): MerchantMessage {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  const row = value as Record<string, unknown>
  if (
    (row.scope !== 'ORDER' && row.scope !== 'AFTERSALE') ||
    (row.targetType !== 'ORDER' && row.targetType !== 'AFTERSALE') ||
    typeof row.eventCode !== 'string' ||
    typeof row.title !== 'string' ||
    typeof row.content !== 'string' ||
    typeof row.createdAt !== 'string' ||
    !Number.isFinite(Date.parse(row.createdAt)) ||
    typeof row.read !== 'boolean' ||
    (row.scope === 'ORDER') !== (row.targetType === 'ORDER')
  )
    return invalid()
  return {
    messageId: decimalId(row.messageId),
    scope: row.scope,
    eventCode: row.eventCode,
    title: row.title,
    content: row.content,
    targetType: row.targetType,
    targetId: decimalId(row.targetId),
    createdAt: row.createdAt,
    read: row.read,
  }
}

export function parseMerchantMessagePage(value: unknown): MerchantMessagePage {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  const row = value as Record<string, unknown>
  if (
    !Array.isArray(row.list) ||
    !Number.isSafeInteger(row.total) ||
    Number(row.total) < 0 ||
    !Number.isSafeInteger(row.pages) ||
    Number(row.pages) < 0 ||
    !Number.isSafeInteger(row.pageNum) ||
    Number(row.pageNum) < 1 ||
    !Number.isSafeInteger(row.pageSize) ||
    Number(row.pageSize) < 1
  )
    return invalid()
  return {
    list: row.list.map(parseMerchantMessage),
    total: Number(row.total),
    pages: Number(row.pages),
    pageNum: Number(row.pageNum),
    pageSize: Number(row.pageSize),
  }
}

export function parseMerchantMessageUnread(value: unknown): MerchantMessageUnread {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  const row = value as Record<string, unknown>
  const orders = nonnegativeInt(row.orders)
  const aftersales = nonnegativeInt(row.aftersales)
  const total = nonnegativeInt(row.total)
  if (total === null || total !== (orders ?? 0) + (aftersales ?? 0)) return invalid()
  return { orders, aftersales, total }
}

export const merchantMessageApi = {
  page: async (
    query: { pageNum: number; pageSize: number; scope?: MerchantMessageScope },
    context: ManagementContext,
  ) =>
    parseMerchantMessagePage(
      await request<unknown>('GET', '/mall4cloud_order/m/messages/page', {
        params: query,
        expectedSession: context.sessionId,
        signal: context.signal,
      }),
    ),
  unreadCount: async (context: ManagementContext) =>
    parseMerchantMessageUnread(
      await request<unknown>('GET', '/mall4cloud_order/m/messages/unread-count', {
        expectedSession: context.sessionId,
        signal: context.signal,
      }),
    ),
  read: (scope: MerchantMessageScope, ids: string[], context: ManagementContext) =>
    request<number>('PUT', '/mall4cloud_order/m/messages/read', {
      data: { scope, ids, all: false },
      expectedSession: context.sessionId,
      signal: context.signal,
    }),
  readAll: (scope: MerchantMessageScope, context: ManagementContext) =>
    request<number>('PUT', '/mall4cloud_order/m/messages/read', {
      data: { scope, ids: [], all: true },
      expectedSession: context.sessionId,
      signal: context.signal,
    }),
}
