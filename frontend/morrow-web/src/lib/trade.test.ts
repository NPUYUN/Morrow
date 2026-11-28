import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import {
  displayTime,
  idempotencyKey,
  normalizePaymentStatus,
  orderStatus,
  paymentLink,
  paymentStatus,
} from './trade'

beforeEach(() => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => values.get(key) || null,
    setItem: (key: string, value: string) => values.set(key, value),
  })
})
afterEach(() => vi.unstubAllGlobals())
it('reuses the same key across ambiguous retries and separates business inputs', () => {
  const first = idempotencyKey('checkout.q1')
  expect(idempotencyKey('checkout.q1')).toBe(first)
  expect(idempotencyKey('checkout.q2')).not.toBe(first)
})
it.each([
  'javascript:alert(1)',
  'data:text/html,test',
  'http://outside.example/pay',
  '//outside.example/pay',
  'file:///pay',
])('blocks unsafe payment action %s', (url) => expect(paymentLink(url)).toBe(''))
it('allows HTTPS payment actions and local test URLs', () => {
  expect(paymentLink('https://pay.example/pay')).toBe('https://pay.example/pay')
  expect(paymentLink('http://127.0.0.1:8000/pay')).toBe('http://127.0.0.1:8000/pay')
})
it('renders unknown states without inventing success', () => {
  expect(paymentStatus('UNRECOGNIZED')).toBe('支付结果待确认')
  expect(orderStatus(99)).toBe('状态待确认')
})
it.each(['UNRECOGNIZED', '', null, undefined, 1])(
  'normalizes unexpected payment status %s',
  (value) => expect(normalizePaymentStatus(value)).toBe('UNKNOWN'),
)
it('formats time explicitly in Beijing time and rejects missing values', () => {
  expect(displayTime()).toBe('—')
  expect(displayTime('bad')).toBe('—')
  expect(displayTime('2026-11-28T00:00:00Z')).toContain('08:00')
})
