import { afterEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useSession } from './session'

vi.mock('../api/shop', () => ({ shopApi: {} }))

class MemoryStorage {
  [key: string]: unknown

  getItem(key: string): string | null {
    const value = this[key]
    return typeof value === 'string' ? value : null
  }

  setItem(key: string, value: string) {
    this[key] = value
  }

  removeItem(key: string) {
    delete this[key]
  }
}

afterEach(() => vi.unstubAllGlobals())

it('clears the previous account checkout snapshot along with payment recovery on session end', () => {
  const storage = new MemoryStorage()
  const accountKeys = [
    'morrow.accessToken',
    'morrow.checkout.quoteId',
    'morrow.checkout.pendingSubmission',
    'morrow.payment.group',
    'morrow.idempotency.checkout-submit-quote',
  ]
  for (const key of accountKeys) storage.setItem(key, 'previous-account-data')
  storage.setItem('unrelated-preference', 'keep')
  vi.stubGlobal('sessionStorage', storage)
  setActivePinia(createPinia())

  const session = useSession()
  session.clear()

  expect(session.loggedIn).toBe(false)
  for (const key of accountKeys) expect(storage.getItem(key)).toBeNull()
  expect(storage.getItem('unrelated-preference')).toBe('keep')
})
