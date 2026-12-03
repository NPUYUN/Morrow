import { AxiosError, type AxiosResponse } from 'axios'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  ApiError,
  apiErrorFrom,
  http,
  mayStartCorrectedIntent,
  operationState,
  requiresSameIntentRecovery,
} from './client'
import { siteStorageKey, tokenKey } from '../lib/site'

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

      await expect(pending).rejects.toMatchObject({ code: 'A00004' })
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
