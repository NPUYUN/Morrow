import { afterEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useSession } from './session'
import { clearSiteSessionStorage, isSiteRecoveryKey, siteStorageKeyFor } from '../lib/site'

vi.mock('../api/auth', () => ({ authApi: {} }))

class MemoryStorage {
  private values: Record<string, string> = {}

  get length() {
    return Object.keys(this.values).length
  }

  key(index: number) {
    return Object.keys(this.values)[index] ?? null
  }

  getItem(key: string): string | null {
    return this.values[key] ?? null
  }

  setItem(key: string, value: string) {
    this.values[key] = value
  }

  removeItem(key: string) {
    delete this.values[key]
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
    'morrow.merchantWrite.inventory-replenish.4001',
    'morrow.files.upload.abc',
    'morrow.serviceWrite.aftersale.apply.5001',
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

it('uses distinct token and recovery keys for the three standalone roles', () => {
  const roles = ['consumer', 'merchant', 'platform'] as const
  const tokens = roles.map((role) => siteStorageKeyFor(role, 'accessToken'))
  const attempts = roles.map((role) => siteStorageKeyFor(role, 'idempotency.payment-attempt'))
  const merchantOperations = roles.map((role) =>
    siteStorageKeyFor(role, 'merchantWrite.inventory-replenish.4001'),
  )
  expect(new Set(tokens).size).toBe(3)
  expect(new Set(attempts).size).toBe(3)
  expect(tokens).not.toContain('morrow.accessToken')
  for (const [index, role] of roles.entries()) {
    expect(isSiteRecoveryKey(attempts[index], role)).toBe(true)
    expect(isSiteRecoveryKey(merchantOperations[index], role)).toBe(true)
    expect(isSiteRecoveryKey(attempts[index], roles[(index + 1) % roles.length])).toBe(false)
    expect(isSiteRecoveryKey(merchantOperations[index], roles[(index + 1) % roles.length])).toBe(
      false,
    )
  }
})

it('clears only the selected standalone role and its checkout/payment recovery data', () => {
  const storage = new MemoryStorage() as MemoryStorage & Storage
  const owned = [
    siteStorageKeyFor('merchant', 'accessToken'),
    siteStorageKeyFor('merchant', 'checkout.pendingSubmission'),
    siteStorageKeyFor('merchant', 'payment.intent.group-1'),
    siteStorageKeyFor('merchant', 'idempotency.submit'),
    siteStorageKeyFor('merchant', 'merchantWrite.inventory-replenish.4001'),
    siteStorageKeyFor('merchant', 'files.upload.abc'),
    siteStorageKeyFor('merchant', 'serviceWrite.aftersale.apply.5001'),
    siteStorageKeyFor('merchant', 'address.write-unknown'),
  ]
  const other = [
    siteStorageKeyFor('consumer', 'accessToken'),
    siteStorageKeyFor('consumer', 'checkout.pendingSubmission'),
    siteStorageKeyFor('platform', 'accessToken'),
    'morrow.accessToken',
    siteStorageKeyFor('consumer', 'files.upload.abc'),
    siteStorageKeyFor('consumer', 'address.write-unknown'),
    siteStorageKeyFor('platform', 'serviceWrite.aftersale.apply.5001'),
    'unrelated-preference',
  ]
  for (const key of [...owned, ...other]) storage.setItem(key, 'kept')

  clearSiteSessionStorage(storage, 'merchant')

  for (const key of owned) expect(storage.getItem(key)).toBeNull()
  for (const key of other) expect(storage.getItem(key)).toBe('kept')
})
