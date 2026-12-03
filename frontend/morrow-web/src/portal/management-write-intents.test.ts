import { beforeEach, describe, expect, it } from 'vitest'
import { clearSiteSessionStorage, siteRole } from '../lib/site'
import {
  clearManagementWriteIntent,
  clearReviewReplyIntent,
  createManagementWriteIntent,
  createReviewReplyIntent,
  managementWriteStorageKey,
  readManagementWriteIntent,
  readReviewReplyIntent,
} from './management-write-intents'

class MemoryStorage implements Storage {
  private values = new Map<string, string>()

  get length() {
    return this.values.size
  }

  clear() {
    this.values.clear()
  }

  getItem(key: string) {
    return this.values.get(key) ?? null
  }

  key(index: number) {
    return [...this.values.keys()][index] ?? null
  }

  removeItem(key: string) {
    this.values.delete(key)
  }

  setItem(key: string, value: string) {
    this.values.set(key, String(value))
  }
}

describe('management write recovery', () => {
  let storage: Storage

  beforeEach(() => {
    storage = new MemoryStorage()
  })

  it('keeps aftersale request bodies and the original key in this site namespace', () => {
    const body = { version: 4, decision: 'APPROVE', reason: '' }
    const first = createManagementWriteIntent(
      'aftersale-review',
      '9101',
      '/mall4cloud_order/m/aftersales/9101/review',
      body,
      'merchant-one-token',
      storage,
    )
    const key = managementWriteStorageKey('aftersale-review', '9101')
    expect(key).toContain('merchantWrite.')
    expect(
      readManagementWriteIntent('aftersale-review', '9101', 'merchant-one-token', storage),
    ).toEqual(first)
    expect(
      readManagementWriteIntent('aftersale-review', '9101', 'merchant-two-token', storage),
    ).toBeNull()

    const recovered = readManagementWriteIntent(
      'aftersale-review',
      '9101',
      'merchant-one-token',
      storage,
    )
    expect(recovered?.idempotencyKey).toBe(first.idempotencyKey)
    expect(recovered?.body).toEqual(body)
    clearManagementWriteIntent('aftersale-review', '9101', first.operationId, storage)
    expect(storage.getItem(key)).toBeNull()
  })

  it('reply recovery retains the original versioned body and stable site-scoped idempotency key', () => {
    const intent = createReviewReplyIntent(
      '9401',
      { reply: '感谢反馈。', version: 3 },
      'merchant-one-token',
      storage,
    )
    expect(readReviewReplyIntent('9401', 'merchant-one-token', storage)).toEqual(intent)
    expect(intent.idempotencyKey).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
    expect(
      JSON.parse(storage.getItem(managementWriteStorageKey('review-reply', '9401')) || '{}'),
    ).toMatchObject({
      tokenFingerprint: intent.tokenFingerprint,
      idempotencyKey: intent.idempotencyKey,
      body: { reply: '感谢反馈。', version: 3 },
    })
    expect(readReviewReplyIntent('9401', 'merchant-two-token', storage)).toBeNull()
    clearReviewReplyIntent('9401', intent.operationId, storage)
    expect(readReviewReplyIntent('9401', 'merchant-one-token', storage)).toBeNull()
  })

  it('recognizes a legacy reply marker without a key so the UI can keep it read-only and frozen', () => {
    const current = createReviewReplyIntent(
      '9401',
      { reply: '旧版回复正文。', version: 3 },
      'merchant-one-token',
      storage,
    )
    const { idempotencyKey: _idempotencyKey, ...legacy } = current
    storage.setItem(managementWriteStorageKey('review-reply', '9401'), JSON.stringify(legacy))

    const restored = readReviewReplyIntent('9401', 'merchant-one-token', storage)
    expect(restored).toMatchObject(legacy)
    expect(restored).not.toHaveProperty('idempotencyKey')
    expect(readReviewReplyIntent('9401', 'merchant-two-token', storage)).toBeNull()
    storage.setItem(
      managementWriteStorageKey('review-reply', '9401'),
      JSON.stringify({ ...legacy, idempotencyKey: 'malformed' }),
    )
    expect(readReviewReplyIntent('9401', 'merchant-one-token', storage)).not.toHaveProperty(
      'idempotencyKey',
    )
  })

  it('retains the original refund ID, version and retry key through an uncertain response', () => {
    const intent = createManagementWriteIntent(
      'refund-retry',
      '9601',
      '/mall4cloud_payment/m/refunds/9601/retry',
      { version: 7 },
      'merchant-one',
      storage,
    )
    expect(readManagementWriteIntent('refund-retry', '9601', 'merchant-one', storage)).toEqual(
      intent,
    )
    expect(readManagementWriteIntent('refund-retry', '9602', 'merchant-one', storage)).toBeNull()
    expect(readManagementWriteIntent('refund-retry', '9601', 'merchant-two', storage)).toBeNull()
    expect(intent.body).toEqual({ version: 7 })
    expect(intent.idempotencyKey).toBeTruthy()
  })

  it('logout cleanup removes this site recovery keys without touching another site', () => {
    const merchant = createManagementWriteIntent(
      'aftersale-inspect',
      '9101',
      '/mall4cloud_order/m/aftersales/9101/inspect',
      { version: 4 },
      'merchant-token',
      storage,
    )
    storage.setItem('morrow.platform.merchantWrite.management.platform-review.9401', 'other-site')
    const merchantKey = managementWriteStorageKey('aftersale-inspect', '9101')
    clearSiteSessionStorage(storage, siteRole)
    expect(storage.getItem(merchantKey)).toBeNull()
    expect(storage.getItem('morrow.platform.merchantWrite.management.platform-review.9401')).toBe(
      'other-site',
    )
    expect(merchant.operationId).toBeTruthy()
  })
})
