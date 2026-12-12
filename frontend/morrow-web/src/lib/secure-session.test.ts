import { beforeEach, expect, it, vi } from 'vitest'
import { installSecureSession, flushSession } from './secure-session'
import { readSessionCredentials, saveSessionCredentials } from './session-credentials'
import { clearSiteSessionStorage } from './site'
let value: string | null
let pending: Promise<void>
const storage = {
  getItem: vi.fn(() => null),
  setItem: vi.fn(),
  removeItem: vi.fn(),
  length: 0,
  key: vi.fn(),
}
beforeEach(() => {
  value = null
  pending = Promise.resolve()
  vi.clearAllMocks()
  vi.stubGlobal('sessionStorage', storage)
  installSecureSession({
    read: () => value,
    write: (next) => {
      value = next
    },
    clear: () => {
      value = null
    },
    flush: () => pending,
  })
})
it('native tokens and refresh credentials use only the secure adapter', async () => {
  saveSessionCredentials(
    {
      accessToken: 'private-token',
      refreshToken: 'private-refresh',
      sysType: 0,
      expiresIn: 30,
      refreshExpiresIn: 60,
    },
    'native-session',
    1000,
  )
  await flushSession()
  expect(readSessionCredentials()).toEqual({
    id: 'native-session',
    accessToken: 'private-token',
    refreshToken: 'private-refresh',
    accessExpiresAt: 31000,
    refreshExpiresAt: 61000,
  })
  expect(storage.setItem).not.toHaveBeenCalled()
  expect(storage.getItem).not.toHaveBeenCalled()
  clearSiteSessionStorage(sessionStorage)
  await flushSession()
  expect(readSessionCredentials()).toBeUndefined()
})
it('persistence failure is observable and clearing prevents session resurrection', async () => {
  saveSessionCredentials(
    {
      accessToken: 'private-token',
      refreshToken: 'private-refresh',
      sysType: 0,
      expiresIn: 30,
      refreshExpiresIn: 60,
    },
    'native-session',
    1000,
  )
  pending = Promise.reject(new Error('keystore unavailable'))
  await expect(flushSession()).rejects.toThrow('keystore unavailable')
  clearSiteSessionStorage(sessionStorage)
  expect(readSessionCredentials()).toBeUndefined()
})
it('corrupt native data fails closed without falling back to web tokens', () => {
  value = '{'
  expect(readSessionCredentials()).toBeUndefined()
  expect(storage.getItem).not.toHaveBeenCalled()
})
