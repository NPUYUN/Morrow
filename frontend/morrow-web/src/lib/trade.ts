import { siteStorageKey } from './site'

export function displayTime(value?: string | null) {
  if (!value || Number.isNaN(Date.parse(value))) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(new Date(value))
}

export function orderStatus(status: number) {
  return (
    ({ 1: '待付款', 2: '待发货', 3: '待收货', 5: '已完成', 6: '已关闭' } as Record<number, string>)[
      status
    ] || '状态待确认'
  )
}

export type IntentState = 'NEW' | 'REJECTED' | 'PROCESSING' | 'UNKNOWN' | 'COMPLETED'
export const closeGroupReason = '消费者确认关闭支付组并重新报价'
interface StoredIntent {
  fingerprint: string
  key: string
  state: IntentState
}

function canonical(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonical).join(',')}]`
  if (value && typeof value === 'object') {
    return `{${Object.entries(value as Record<string, unknown>)
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([key, item]) => `${JSON.stringify(key)}:${canonical(item)}`)
      .join(',')}}`
  }
  return JSON.stringify(value) ?? 'null'
}

function newKey() {
  return typeof crypto !== 'undefined' && 'randomUUID' in crypto
    ? crypto.randomUUID()
    : `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`
}

export class IntentRecoveryRequired extends Error {
  constructor() {
    super('该操作结果尚未确定，请先查询同一操作状态。')
    this.name = 'IntentRecoveryRequired'
  }
}

export function idempotencyKey(scope: string, intent: unknown = scope) {
  const storageKey = siteStorageKey(`idempotency.${scope}`)
  const fingerprint = canonical(intent)
  let current: StoredIntent | null = null
  try {
    current = JSON.parse(sessionStorage.getItem(storageKey) || 'null') as StoredIntent | null
  } catch {
    sessionStorage.removeItem(storageKey)
  }
  if (current?.fingerprint === fingerprint) return current.key
  if (current && ['UNKNOWN', 'PROCESSING'].includes(current.state))
    throw new IntentRecoveryRequired()
  const next: StoredIntent = { fingerprint, key: newKey(), state: 'NEW' }
  sessionStorage.setItem(storageKey, JSON.stringify(next))
  return next.key
}

export function markIntentState(scope: string, state: IntentState) {
  const storageKey = siteStorageKey(`idempotency.${scope}`)
  try {
    const current = JSON.parse(sessionStorage.getItem(storageKey) || 'null') as StoredIntent | null
    if (current) sessionStorage.setItem(storageKey, JSON.stringify({ ...current, state }))
  } catch {
    /* A missing local marker never changes the server outcome. */
  }
}

export function normalizePaymentStatus(status: unknown) {
  return typeof status === 'string' &&
    ['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'CLOSED'].includes(status)
    ? status
    : 'UNKNOWN'
}

/** The payment group is the only authority for final success. An attempt can lag settlement. */
export function paymentGroupStatus(groupValue: unknown, attemptValue?: unknown) {
  const group = normalizePaymentStatus(groupValue)
  if (group === 'SUCCEEDED' || group === 'CLOSED') return group
  if (group === 'UNKNOWN' || group === 'PROCESSING') return group
  if (attemptValue === undefined) return group
  const attempt = normalizePaymentStatus(attemptValue)
  if (attempt === 'SUCCEEDED') return 'PROCESSING'
  if (attempt === 'UNKNOWN' || attempt === 'PROCESSING') return attempt
  if (attempt === 'FAILED') return attempt
  return group
}
export function paymentStatus(status: string) {
  return (
    (
      {
        PENDING: '待支付',
        PROCESSING: '支付处理中',
        SUCCEEDED: '支付成功',
        FAILED: '支付未成功',
        UNKNOWN: '支付结果待确认',
        CLOSED: '支付已关闭',
      } as Record<string, string>
    )[status] || '支付结果待确认'
  )
}
export function paymentLink(value?: string | null) {
  if (!value) return ''
  try {
    const url = new URL(value)
    return url.protocol === 'https:' ||
      (url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname))
      ? url.href
      : ''
  } catch {
    return ''
  }
}

export function hasOrderAction(order: { availableActions?: string[] }, action: string) {
  return Array.isArray(order.availableActions) && order.availableActions.includes(action)
}

export function actualPaidTotal(actualTotal: number | null | undefined): number | null {
  return typeof actualTotal === 'number' && Number.isSafeInteger(actualTotal) && actualTotal >= 0
    ? actualTotal
    : null
}
