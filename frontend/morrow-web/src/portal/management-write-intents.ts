import { siteStorageKey } from '../lib/site'

export interface ManagementWriteIntent {
  operationId: string
  tokenFingerprint: string
  method: 'POST'
  path: string
  idempotencyKey: string
  body: Record<string, unknown>
  createdAt: string
}

export interface ReviewReplyIntent {
  operationId: string
  tokenFingerprint: string
  method: 'POST'
  path: string
  idempotencyKey?: string
  body: { reply: string; version: number }
  createdAt: string
}

type ManagementWriteKind =
  'aftersale-review' | 'aftersale-inspect' | 'platform-review' | 'refund-retry'

function key(kind: ManagementWriteKind | 'review-reply', entityId: string) {
  // The merchantWrite namespace is cleared by this site's logout and 401 handling.
  return siteStorageKey(`merchantWrite.management.${kind}.${entityId}`)
}

function randomKey() {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random()
    .toString(36)
    .slice(2)}`
}

export function managementTokenFingerprint(token: string) {
  let value = 0x811c9dc5
  for (let index = 0; index < token.length; index++) {
    value = Math.imul(value ^ token.charCodeAt(index), 0x01000193) >>> 0
  }
  return `${token.length.toString(36)}-${value.toString(36)}`
}

export function createManagementWriteIntent(
  kind: ManagementWriteKind,
  entityId: string,
  path: string,
  body: object,
  token: string,
  storage: Storage = sessionStorage,
): ManagementWriteIntent {
  const intent: ManagementWriteIntent = {
    operationId: randomKey(),
    tokenFingerprint: managementTokenFingerprint(token),
    method: 'POST',
    path,
    idempotencyKey: randomKey(),
    body: JSON.parse(JSON.stringify(body)) as Record<string, unknown>,
    createdAt: new Date().toISOString(),
  }
  storage.setItem(key(kind, entityId), JSON.stringify(intent))
  return intent
}

export function readManagementWriteIntent(
  kind: ManagementWriteKind,
  entityId: string,
  token: string,
  storage: Storage = sessionStorage,
): ManagementWriteIntent | null {
  const stored = storage.getItem(key(kind, entityId))
  if (!stored) return null
  try {
    const value = JSON.parse(stored) as Partial<ManagementWriteIntent>
    if (
      typeof value.operationId !== 'string' ||
      typeof value.tokenFingerprint !== 'string' ||
      value.tokenFingerprint !== managementTokenFingerprint(token) ||
      value.method !== 'POST' ||
      typeof value.path !== 'string' ||
      typeof value.idempotencyKey !== 'string' ||
      typeof value.createdAt !== 'string' ||
      typeof value.body !== 'object' ||
      value.body === null ||
      Array.isArray(value.body)
    )
      return null
    return value as ManagementWriteIntent
  } catch {
    // Keep malformed records in place until the original operation has been reconciled.
    return null
  }
}

export function clearManagementWriteIntent(
  kind: ManagementWriteKind,
  entityId: string,
  operationId: string,
  storage: Storage = sessionStorage,
) {
  const intentKey = key(kind, entityId)
  const stored = storage.getItem(intentKey)
  if (!stored) return
  try {
    const value = JSON.parse(stored) as Partial<ManagementWriteIntent>
    if (value.operationId === operationId) storage.removeItem(intentKey)
  } catch {
    storage.removeItem(intentKey)
  }
}

export const managementWriteStorageKey = key

export function createReviewReplyIntent(
  reviewId: string,
  body: { reply: string; version: number },
  token: string,
  storage: Storage = sessionStorage,
): ReviewReplyIntent {
  // The original body is needed only to replay the same idempotent operation after reload.
  // Keep it in this merchant-site session namespace (never localStorage) with token binding;
  // this key is removed by the existing merchant logout/401 cleanup.
  const intent: ReviewReplyIntent = {
    operationId: randomKey(),
    tokenFingerprint: managementTokenFingerprint(token),
    method: 'POST',
    path: `/mall4cloud_product/m/reviews/${reviewId}/reply`,
    idempotencyKey: randomKey(),
    body: { ...body },
    createdAt: new Date().toISOString(),
  }
  storage.setItem(key('review-reply', reviewId), JSON.stringify(intent))
  return intent
}

export function readReviewReplyIntent(
  reviewId: string,
  token: string,
  storage: Storage = sessionStorage,
): ReviewReplyIntent | null {
  const intentKey = key('review-reply', reviewId)
  const stored = storage.getItem(intentKey)
  if (!stored) return null
  try {
    const value = JSON.parse(stored) as Partial<ReviewReplyIntent>
    if (
      typeof value.operationId !== 'string' ||
      typeof value.tokenFingerprint !== 'string' ||
      value.tokenFingerprint !== managementTokenFingerprint(token) ||
      value.method !== 'POST' ||
      typeof value.path !== 'string' ||
      !value.body ||
      typeof value.body.reply !== 'string' ||
      !Number.isSafeInteger(value.body.version) ||
      typeof value.createdAt !== 'string'
    )
      return null
    const idempotencyKey =
      typeof value.idempotencyKey === 'string' &&
      /^[A-Za-z0-9_-]{16,128}$/.test(value.idempotencyKey)
        ? value.idempotencyKey
        : undefined
    if (idempotencyKey) return { ...value, idempotencyKey } as ReviewReplyIntent
    const { idempotencyKey: _invalidKey, ...legacy } = value
    return legacy as ReviewReplyIntent
  } catch {
    storage.removeItem(intentKey)
    return null
  }
}

export function clearReviewReplyIntent(
  reviewId: string,
  operationId: string,
  storage: Storage = sessionStorage,
) {
  const intentKey = key('review-reply', reviewId)
  const stored = storage.getItem(intentKey)
  if (!stored) return
  try {
    const value = JSON.parse(stored) as Partial<ReviewReplyIntent>
    if (value.operationId === operationId) storage.removeItem(intentKey)
  } catch {
    storage.removeItem(intentKey)
  }
}
