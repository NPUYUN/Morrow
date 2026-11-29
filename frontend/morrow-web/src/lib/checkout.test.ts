import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { InvoiceInput, QuoteInput } from '../api/trade'
import {
  buildInvoiceInput,
  invoiceValidationError,
  quoteInputMatches,
  useCheckoutSubmissionRecovery,
} from './checkout'
import { idempotencyKey, markIntentState } from './trade'

beforeEach(() => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  })
  vi.stubGlobal('crypto', { randomUUID: () => 'same-checkout-key' })
})
afterEach(() => vi.unstubAllGlobals())

const input = (): QuoteInput => ({
  cartItemIds: ['11'],
  addressId: '21',
  invoice: { type: 'NONE' },
})

describe('checkout submission recovery', () => {
  it('persists and freezes the original quote input across a reload after a lost response', () => {
    const original = input()
    const first = useCheckoutSubmissionRecovery()
    first.begin('quote-1', original)
    const key = idempotencyKey('checkout-submit-quote-1', { quoteId: 'quote-1' })
    markIntentState('checkout-submit-quote-1', 'UNKNOWN')
    original.addressId = '22'

    const restored = useCheckoutSubmissionRecovery()
    expect(restored.frozen.value).toBe(true)
    expect(restored.pending.value?.input.addressId).toBe('21')
    expect(restored.pending.value?.quoteId).toBe('quote-1')
    expect(() => restored.begin('quote-2', input())).toThrow()
    restored.begin('quote-1', original)
    expect(restored.pending.value?.input.addressId).toBe('21')
    expect(idempotencyKey('checkout-submit-quote-1', { quoteId: 'quote-1' })).toBe(key)
  })

  it('permits a new quote only after explicitly resolving the submission', () => {
    const state = useCheckoutSubmissionRecovery()
    state.begin('quote-1', input())
    state.resolve()
    expect(state.frozen.value).toBe(false)
    expect(useCheckoutSubmissionRecovery().pending.value).toBeNull()
    state.begin('quote-2', input())
    expect(state.pending.value?.quoteId).toBe('quote-2')
  })

  it.each(['address', 'coupon', 'points', 'invoice', 'remarks', 'items'])(
    'invalidates the quote when %s changes',
    (kind) => {
      const quoted = input()
      const snapshot = JSON.stringify(quoted)
      const changed = input()
      if (kind === 'address') changed.addressId = '22'
      if (kind === 'coupon') changed.platformCouponId = '31'
      if (kind === 'points') changed.points = 1
      if (kind === 'invoice')
        changed.invoice = { type: 'ORDINARY', title: '企业', taxNumber: 'TAX' }
      if (kind === 'remarks') changed.remarksByShop = { '41': '修改备注' }
      if (kind === 'items') changed.cartItemIds = ['12']
      expect(quoteInputMatches(snapshot, quoted)).toBe(true)
      expect(quoteInputMatches(snapshot, changed)).toBe(false)
    },
  )
})

describe('invoice input', () => {
  it('emits only the fields allowed by NONE and ORDINARY', () => {
    expect(buildInvoiceInput({ type: 'NONE', title: 'stale' })).toEqual({ type: 'NONE' })
    expect(
      buildInvoiceInput({
        type: 'ORDINARY',
        title: ' 企业 ',
        taxNumber: ' TAX ',
        bankName: 'stale',
      }),
    ).toEqual({ type: 'ORDINARY', title: '企业', taxNumber: 'TAX' })
    expect(invoiceValidationError({ type: 'ORDINARY', title: '企业' })).toContain('纳税人识别号')
  })

  it('requires all VAT fields and enforces the contract lengths without changing account digits', () => {
    const vat: InvoiceInput = {
      type: 'VAT',
      title: '企业',
      taxNumber: 'TAX',
      bankName: '银行',
      bankAccount: '000123',
      companyAddress: '注册地址',
      companyPhone: '01000000000',
    }
    expect(invoiceValidationError(buildInvoiceInput(vat))).toBeNull()
    expect(buildInvoiceInput(vat).bankAccount).toBe('000123')
    expect(invoiceValidationError({ ...vat, companyAddress: '' })).toContain('企业地址')
    expect(invoiceValidationError({ ...vat, taxNumber: '1'.repeat(31) })).toContain('30')
    expect(invoiceValidationError({ ...vat, bankAccount: '1'.repeat(41) })).toContain('40')
  })
})
