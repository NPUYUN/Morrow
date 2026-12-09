import { AxiosError, type AxiosAdapter, type AxiosResponse } from 'axios'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  ApiError,
  apiErrorFrom,
  http,
  mayStartCorrectedIntent,
  operationState,
  request,
  requiresSameIntentRecovery,
} from './client'
import { clearSiteSessionStorage, sessionType, siteStorageKey, tokenKey } from '../lib/site'
import { readSessionId, saveSessionCredentials } from '../lib/session-credentials'

afterEach(() => vi.unstubAllGlobals())

describe('v1 API error handling', () => {
  it('keeps HTTP status, code, message, field errors, and rejection state', () => {
    const body = {
      code: 'OUT_OF_STOCK',
      msg: '库存不足',
      requestId: 'REQ_1',
      details: {
        fieldErrors: [{ field: 'count', message: '超过可售数量' }],
        relatedIds: ['9910001'],
        retryable: false,
        operationState: 'REJECTED',
      },
    }
    const error = apiErrorFrom(409, body)
    expect(error).toMatchObject({
      status: 409,
      code: 'OUT_OF_STOCK',
      message: '库存不足',
      requestId: 'REQ_1',
    })
    expect(error.details.fieldErrors?.[0].field).toBe('count')
    expect(mayStartCorrectedIntent(error)).toBe(true)
    expect(requiresSameIntentRecovery(error)).toBe(false)
  })

  it.each(['UNKNOWN', 'PROCESSING'] as const)('requires same-intent recovery for %s', (state) => {
    const error = apiErrorFrom(503, {
      code: 'SERVICE_UNAVAILABLE',
      msg: '结果待查询',
      details: { operationState: state, retryable: true },
    })
    expect(operationState(error)).toBe(state)
    expect(requiresSameIntentRecovery(error)).toBe(true)
    expect(mayStartCorrectedIntent(error)).toBe(false)
  })

  it('treats legacy A00005 as uncertain even before services emit the v1 details block', () => {
    const error = apiErrorFrom(200, { code: 'A00005', msg: '服务错误' })
    expect(error.details.operationState).toBe('UNKNOWN')
  })

  it('does not claim a definite rejection for a missing network response', () => {
    const error = apiErrorFrom(0, null)
    expect(error).toBeInstanceOf(ApiError)
    expect(error.details.operationState).toBe('UNKNOWN')
  })
})

describe('refreshing a site session', () => {
  const refreshUrl = '/mall4cloud_auth/ua/token/refresh'
  const recoveryKey = siteStorageKey('checkout.pendingSubmission')
  const originalAdapter = http.defaults.adapter
  const tokens = (suffix: string) => ({
    accessToken: 'access-' + suffix,
    refreshToken: 'refresh-' + suffix,
    expiresIn: 60,
    refreshExpiresIn: 3600,
    sysType: sessionType,
  })
  const envelope = (data: unknown, code = '00000') => ({
    code,
    msg: code === '00000' ? 'ok' : '请求未完成',
    data,
    requestId: 'fixture',
    serverTime: '2026-12-08T00:00:00Z',
  })

  function installSession(adapter: AxiosAdapter, expired = false) {
    const values = new Map<string, string>([[recoveryKey, 'original-write']])
    const storage = {
      get length() {
        return values.size
      },
      key: (index: number) => [...values.keys()][index] ?? null,
      getItem: (key: string) => values.get(key) ?? null,
      setItem: (key: string, value: string) => values.set(key, value),
      removeItem: (key: string) => values.delete(key),
    }
    vi.stubGlobal('sessionStorage', storage)
    const dispatchEvent = vi.fn()
    vi.stubGlobal('window', { dispatchEvent })
    saveSessionCredentials(tokens('one'), 'account-one', Date.now() - (expired ? 61_000 : 0))
    http.defaults.adapter = adapter
    return { values, dispatchEvent }
  }

  afterEach(() => {
    http.defaults.adapter = originalAdapter
  })

  it('rotates once before sending concurrent reads and writes and keeps their account and intent', async () => {
    const seen: { url?: string; authorization: unknown; body: unknown }[] = []
    const { values } = installSession(async (config) => {
      seen.push({
        url: config.url,
        authorization: config.headers.get('Authorization'),
        body: config.data && JSON.parse(config.data),
      })
      const data = config.url === refreshUrl ? tokens('two') : 'done'
      return { config, data: envelope(data), status: 200, statusText: 'OK', headers: {} }
    }, true)
    await expect(
      Promise.all([
        request('GET', '/read', { expectedSession: 'account-one' }),
        request('POST', '/write', { data: { count: 1 } }),
      ]),
    ).resolves.toEqual(['done', 'done'])
    expect(seen).toEqual([
      { url: refreshUrl, authorization: undefined, body: { refreshToken: 'refresh-one' } },
      { url: '/read', authorization: 'access-two', body: undefined },
      { url: '/write', authorization: 'access-two', body: { count: 1 } },
    ])
    expect(readSessionId()).toBe('account-one')
    expect(values.get(recoveryKey)).toBe('original-write')
    expect(values.get(siteStorageKey('sessionCredentials'))).toContain('refresh-two')
  })

  it('recovers a server-expired read and leaves a sent write for its original recovery path', async () => {
    const seen: Record<string, number> = {}
    const { values, dispatchEvent } = installSession(async (config) => {
      const url = config.url!
      seen[url] = (seen[url] || 0) + 1
      const data =
        url === refreshUrl
          ? envelope(tokens('two'))
          : config.headers.get('Authorization') === 'access-one'
            ? envelope(null, 'A00004')
            : envelope('current')
      return { config, data, status: 200, statusText: 'OK', headers: {} }
    })

    const outcomes = await Promise.allSettled([
      request('GET', '/read'),
      request('POST', '/write', { data: { count: 1 } }),
    ])
    expect(outcomes).toMatchObject([
      { status: 'fulfilled', value: 'current' },
      { status: 'rejected', reason: { code: 'A00004' } },
    ])
    expect(seen).toEqual({ '/read': 2, '/write': 1, [refreshUrl]: 1 })
    expect(values.get(recoveryKey)).toBe('original-write')
    expect(dispatchEvent).not.toHaveBeenCalled()
  })

  it('does not send an unsent mutation when refresh fails', async () => {
    const adapter = vi.fn<AxiosAdapter>(async (config) => ({
      config,
      data: envelope(null, 'A00009'),
      status: 200,
      statusText: 'OK',
      headers: {},
    }))
    const { values, dispatchEvent } = installSession(adapter, true)
    await expect(request('POST', '/write', { data: { count: 1 } })).rejects.toMatchObject({
      code: 'A00004',
      details: { operationState: 'REJECTED' },
    })
    expect(adapter).toHaveBeenCalledOnce()
    expect(adapter.mock.calls[0]?.[0].url).toBe(refreshUrl)
    expect(values.get(tokenKey)).toBeUndefined()
    expect(dispatchEvent).toHaveBeenCalledOnce()
  })

  it.each(['logout', 'switch'])('discards a late refresh after %s', async (action) => {
    let release!: () => void
    let started!: () => void
    const refreshing = new Promise<void>((resolve) => {
      started = resolve
    })
    const adapter = vi.fn<AxiosAdapter>(async (config) => {
      await new Promise<void>((resolve) => {
        release = resolve
        started()
      })
      return {
        config,
        data: envelope(tokens('old-rotation')),
        status: 200,
        statusText: 'OK',
        headers: {},
      }
    })
    const { values, dispatchEvent } = installSession(adapter, true)
    const pending = expect(request('GET', '/protected')).rejects.toMatchObject({
      code: 'ERR_CANCELED',
    })
    await refreshing
    clearSiteSessionStorage(sessionStorage)
    if (action === 'switch')
      saveSessionCredentials(tokens('new-account'), 'account-two', Date.now())
    release()
    await pending
    expect(values.get(tokenKey)).toBe(action === 'switch' ? 'access-new-account' : undefined)
    expect(adapter).toHaveBeenCalledOnce()
    expect(dispatchEvent).not.toHaveBeenCalled()
  })
})

describe('expired responses belong to the requesting account', () => {
  it.each([200, 401])(
    'preserves a newer account and its recovery data after an old HTTP %s expiry',
    async (status) => {
      const values = new Map<string, string>([[tokenKey, 'account-a']])
      const recoveryKey = siteStorageKey('merchantWrite.inventory-replenish.4001')
      const dispatchEvent = vi.fn()
      vi.stubGlobal('sessionStorage', {
        get length() {
          return values.size
        },
        key: (index: number) => [...values.keys()][index] ?? null,
        getItem: (key: string) => values.get(key) ?? null,
        removeItem: (key: string) => values.delete(key),
      })
      vi.stubGlobal('window', { dispatchEvent })
      let started!: () => void
      const adapterStarted = new Promise<void>((resolve) => (started = resolve))
      let finish!: () => void
      const pending = http.get('/protected', {
        adapter: (config) =>
          new Promise<AxiosResponse>((resolve, reject) => {
            expect(config.headers.get('Authorization')).toBe('account-a')
            finish = () => {
              const response: AxiosResponse = {
                config,
                status,
                statusText: 'Expired',
                headers: {},
                data: {
                  code: 'A00004',
                  data: null,
                  msg: '登录已过期',
                  requestId: 'old-request',
                  serverTime: '2026-11-30T01:00:00Z',
                },
              }
              if (status === 401)
                reject(new AxiosError('Expired', 'ERR_BAD_REQUEST', config, undefined, response))
              else resolve(response)
            }
            started()
          }),
      })
      await adapterStarted
      values.set(tokenKey, 'account-b')
      values.set(recoveryKey, 'new-account-intent')
      finish()

      await expect(pending).rejects.toMatchObject({ code: 'ERR_CANCELED' })
      expect(values.get(tokenKey)).toBe('account-b')
      expect(values.get(recoveryKey)).toBe('new-account-intent')
      expect(dispatchEvent).not.toHaveBeenCalled()
    },
  )

  it('still expires the current account and clears its recovery data', async () => {
    const recoveryKey = siteStorageKey('checkout.pendingSubmission')
    const values = new Map<string, string>([
      [tokenKey, 'account-a'],
      [recoveryKey, 'current-account-intent'],
    ])
    const dispatchEvent = vi.fn()
    vi.stubGlobal('sessionStorage', {
      get length() {
        return values.size
      },
      key: (index: number) => [...values.keys()][index] ?? null,
      getItem: (key: string) => values.get(key) ?? null,
      removeItem: (key: string) => values.delete(key),
    })
    vi.stubGlobal('window', { dispatchEvent })

    await expect(
      http.get('/protected', {
        adapter: async (config) => ({
          config,
          status: 200,
          statusText: 'OK',
          headers: {},
          data: {
            code: 'A00008',
            data: null,
            msg: '登录已过期',
            requestId: 'current-request',
            details: { operationState: 'REJECTED', retryable: false },
          },
        }),
      }),
    ).rejects.toMatchObject({ code: 'A00008' })
    expect(values.has(tokenKey)).toBe(false)
    expect(values.has(recoveryKey)).toBe(false)
    expect(dispatchEvent).toHaveBeenCalledOnce()
  })
})
