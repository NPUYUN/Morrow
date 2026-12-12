import { siteStorageKey } from '../../lib/site'

export type MerchantWriteKind =
  | 'product-status'
  | 'inventory-replenish'
  | 'order-delivery'
  | 'aftersale-review'
  | 'aftersale-inspect'
  | 'review-report'
  | 'review-audit'
  | 'review-reply'
  | 'return-address'
  | 'coupon-publish'
  | 'coupon-disable'

export interface MerchantWriteIntent {
  operationId: string
  tokenFingerprint: string
  method: 'PUT' | 'POST'
  path: string
  idempotencyKey: string
  body: Record<string, unknown>
  createdAt: string
}

function storageKey(kind: MerchantWriteKind, entityId: string) {
  return siteStorageKey(`merchantWrite.${kind}.${entityId}`)
}

export function fingerprintToken(token: string): string {
  let first = 0x811c9dc5
  let second = 0x9e3779b9
  for (let index = 0; index < token.length; index++) {
    const code = token.charCodeAt(index)
    first = Math.imul(first ^ code, 0x01000193) >>> 0
    second = Math.imul(second ^ code, 0x85ebca6b) >>> 0
  }
  return `${token.length.toString(36)}-${first.toString(36)}-${second.toString(36)}`
}

function randomId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random()
    .toString(36)
    .slice(2)}`
}

export function createMerchantWriteIntent(
  kind: MerchantWriteKind,
  entityId: string,
  method: MerchantWriteIntent['method'],
  path: string,
  body: object,
  token: string,
  storage: Storage = sessionStorage,
): MerchantWriteIntent {
  const operationId = randomId()
  const intent: MerchantWriteIntent = {
    operationId,
    tokenFingerprint: fingerprintToken(token),
    method,
    path,
    idempotencyKey: randomId(),
    body: JSON.parse(JSON.stringify(body)) as Record<string, unknown>,
    createdAt: new Date().toISOString(),
  }
  storage.setItem(storageKey(kind, entityId), JSON.stringify(intent))
  return intent
}

export function readMerchantWriteIntent(
  kind: MerchantWriteKind,
  entityId: string,
  token: string,
  storage: Storage = sessionStorage,
): MerchantWriteIntent | null {
  const value = storage.getItem(storageKey(kind, entityId))
  if (!value) return null
  try {
    const candidate = JSON.parse(value) as Partial<MerchantWriteIntent>
    if (
      typeof candidate.operationId !== 'string' ||
      typeof candidate.tokenFingerprint !== 'string' ||
      candidate.tokenFingerprint !== fingerprintToken(token) ||
      !['POST', 'PUT'].includes(String(candidate.method)) ||
      typeof candidate.path !== 'string' ||
      typeof candidate.idempotencyKey !== 'string' ||
      typeof candidate.createdAt !== 'string' ||
      typeof candidate.body !== 'object' ||
      candidate.body === null ||
      Array.isArray(candidate.body)
    ) {
      return null
    }
    return candidate as MerchantWriteIntent
  } catch {
    return null
  }
}

export function clearMerchantWriteIntent(
  kind: MerchantWriteKind,
  entityId: string,
  operationId: string,
  storage: Storage = sessionStorage,
) {
  const key = storageKey(kind, entityId)
  const existing = storage.getItem(key)
  if (!existing) return
  try {
    const value = JSON.parse(existing) as Partial<MerchantWriteIntent>
    if (value.operationId === operationId) storage.removeItem(key)
  } catch {
    storage.removeItem(key)
  }
}

export function merchantWriteStorageKey(kind: MerchantWriteKind, entityId: string) {
  return storageKey(kind, entityId)
}
