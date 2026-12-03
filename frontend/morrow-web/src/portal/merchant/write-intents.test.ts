import { describe, expect, it } from 'vitest'
import {
  clearMerchantWriteIntent,
  createMerchantWriteIntent,
  readMerchantWriteIntent,
} from './write-intents'

class TestStorage implements Storage {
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

describe('merchant write recovery', () => {
  it('stores the original body, version, key and a non-reversible account fingerprint', () => {
    const storage = new TestStorage()
    const body = { skuId: '4001', delta: 7, kind: 'REPLENISH', reason: '到货', version: 3 }
    const first = createMerchantWriteIntent(
      'inventory-replenish',
      '4001',
      'POST',
      '/mall4cloud_product/m/inventory/adjustments',
      body,
      'merchant-token-one',
      storage,
    )

    expect(first.body).toEqual(body)
    expect(first.idempotencyKey).toHaveLength(36)
    expect(first.tokenFingerprint).not.toContain('merchant-token-one')
    expect(
      readMerchantWriteIntent('inventory-replenish', '4001', 'merchant-token-one', storage),
    ).toEqual(first)
    expect(
      readMerchantWriteIntent('inventory-replenish', '4001', 'merchant-token-two', storage),
    ).toBeNull()
  })

  it('clears only the exact completed intent and leaves a newer retry intact', () => {
    const storage = new TestStorage()
    const older = createMerchantWriteIntent(
      'order-delivery',
      '5001',
      'POST',
      '/mall4cloud_order/m/order/delivery',
      { orderId: '5001', version: 5, carrierCode: 'YTO', trackingNumber: 'TEST20261130001' },
      'merchant-token',
      storage,
    )
    const newer = createMerchantWriteIntent(
      'order-delivery',
      '5001',
      'POST',
      '/mall4cloud_order/m/order/delivery',
      { orderId: '5001', version: 5, carrierCode: 'YTO', trackingNumber: 'TEST20261130002' },
      'merchant-token',
      storage,
    )

    clearMerchantWriteIntent('order-delivery', '5001', older.operationId, storage)
    expect(readMerchantWriteIntent('order-delivery', '5001', 'merchant-token', storage)).toEqual(
      newer,
    )
    clearMerchantWriteIntent('order-delivery', '5001', newer.operationId, storage)
    expect(readMerchantWriteIntent('order-delivery', '5001', 'merchant-token', storage)).toBeNull()
  })
})
