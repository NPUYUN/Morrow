import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  actualPaidTotal,
  hasOrderAction,
  idempotencyKey,
  markIntentState,
  normalizePaymentStatus,
  paymentGroupStatus,
} from './trade'

function memoryStorage() {
  const values = new Map<string, string>()
  return {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => {
      values.set(key, value)
    },
    removeItem: (key: string) => {
      values.delete(key)
    },
    clear: () => values.clear(),
    key: (index: number) => [...values.keys()][index] ?? null,
    get length() {
      return values.size
    },
  }
}

afterEach(() => vi.unstubAllGlobals())

describe('trade intent recovery and server-driven state', () => {
  it('reuses one key for the same intent across page reloads', () => {
    vi.stubGlobal('sessionStorage', memoryStorage())
    vi.stubGlobal('crypto', { randomUUID: () => 'stable-test-key' })
    const first = idempotencyKey('checkout-submit-Q1', { quoteId: 'Q1' })
    const afterReload = idempotencyKey('checkout-submit-Q1', { quoteId: 'Q1' })
    expect(first).toBe('stable-test-key')
    expect(afterReload).toBe(first)
  })

  it('does not rotate a key for a new intent while the prior result is unknown', () => {
    vi.stubGlobal('sessionStorage', memoryStorage())
    vi.stubGlobal('crypto', { randomUUID: () => 'first-key' })
    const first = idempotencyKey('payment-PG1', { channel: 'WECHAT', revision: 0 })
    markIntentState('payment-PG1', 'UNKNOWN')
    expect(idempotencyKey('payment-PG1', { channel: 'WECHAT', revision: 0 })).toBe(first)
    expect(() => idempotencyKey('payment-PG1', { channel: 'ALIPAY', revision: 0 })).toThrow()
  })

  it('allows a corrected intent only after a definite rejection', () => {
    vi.stubGlobal('sessionStorage', memoryStorage())
    let generated = 0
    vi.stubGlobal('crypto', { randomUUID: () => `key-${++generated}` })
    const first = idempotencyKey('payment-PG1', { channel: 'BALANCE', revision: 0 })
    markIntentState('payment-PG1', 'REJECTED')
    const corrected = idempotencyKey('payment-PG1', { channel: 'BALANCE', revision: 1 })
    expect(corrected).not.toBe(first)
  })

  it('does not treat missing payment state or actual total as a paid amount/action', () => {
    expect(normalizePaymentStatus(undefined)).toBe('UNKNOWN')
    expect(actualPaidTotal(null)).toBeNull()
    expect(actualPaidTotal(undefined)).toBeNull()
    expect(actualPaidTotal(0)).toBe(0)
    expect(hasOrderAction({ availableActions: [] }, 'PAY')).toBe(false)
    expect(hasOrderAction({ availableActions: ['CONFIRM_RECEIPT'] }, 'PAY')).toBe(false)
  })

  it('requires payment-group confirmation for final success', () => {
    expect(paymentGroupStatus('PENDING')).toBe('PENDING')
    expect(paymentGroupStatus(undefined)).toBe('UNKNOWN')
    expect(paymentGroupStatus('PENDING', 'INVALID')).toBe('UNKNOWN')
    expect(paymentGroupStatus('PENDING', 'SUCCEEDED')).toBe('PROCESSING')
    expect(paymentGroupStatus('PROCESSING', 'SUCCEEDED')).toBe('PROCESSING')
    expect(paymentGroupStatus('UNKNOWN', 'SUCCEEDED')).toBe('UNKNOWN')
    expect(paymentGroupStatus('SUCCEEDED', 'PENDING')).toBe('SUCCEEDED')
    expect(paymentGroupStatus('CLOSED', 'SUCCEEDED')).toBe('CLOSED')
    expect(paymentGroupStatus('PENDING', 'CLOSED')).toBe('PENDING')
    expect(paymentGroupStatus('PROCESSING', 'CLOSED')).toBe('PROCESSING')
    expect(paymentGroupStatus('UNKNOWN', 'CLOSED')).toBe('UNKNOWN')
  })
})
