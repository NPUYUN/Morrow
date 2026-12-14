import { flushSession } from '../lib/secure-session'
import axios, {
  type AxiosRequestConfig,
  type AxiosResponse,
  type InternalAxiosRequestConfig,
} from 'axios'
import { parseResponse } from '../lib/json'
import {
  hasRefreshCredentials,
  readSessionCredentials,
  readSessionId,
  saveSessionCredentials,
  type TokenInfo,
} from '../lib/session-credentials'
import { clearSiteSessionStorage } from '../lib/site'

declare module 'axios' {
  interface AxiosRequestConfig {
    expectedSession?: string | null
    detached?: boolean
    sessionRetried?: boolean
  }
}

export type OperationState = 'REJECTED' | 'PROCESSING' | 'UNKNOWN'
export interface FieldError {
  field: string
  message: string
}
export interface ApiErrorDetails {
  fieldErrors?: FieldError[]
  relatedIds?: string[]
  retryable?: boolean
  operationState?: OperationState
  retryAfterSeconds?: number
  recoveryId?: string
}
export interface ApiEnvelope<T> {
  code: string
  data: T
  msg: string
  requestId: string
  serverTime: string
}
export interface ApiErrorEnvelope {
  code: string
  msg: string
  data: null
  requestId?: string
  details?: ApiErrorDetails
}

export class ApiError extends Error {
  constructor(
    message: string,
    public code = 'SERVICE_UNAVAILABLE',
    public status = 503,
    public details: ApiErrorDetails = { operationState: 'UNKNOWN', retryable: true },
    public requestId?: string,
    public responseBody?: unknown,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

function fallbackState(status: number): OperationState {
  return status >= 500 || status === 0 || status === 200 ? 'UNKNOWN' : 'REJECTED'
}

export function apiErrorFrom(
  status: number,
  payload: unknown,
  fallback = '请求未完成。',
): ApiError {
  if (payload && typeof payload === 'object' && 'code' in payload) {
    const body = payload as Partial<ApiErrorEnvelope>
    const legacyState = body.code === 'A00005' ? 'UNKNOWN' : fallbackState(status)
    const details = body.details || {
      operationState: legacyState,
      retryable: legacyState === 'UNKNOWN',
    }
    return new ApiError(
      body.msg || fallback,
      body.code || `HTTP_${status}`,
      status,
      details,
      body.requestId,
      payload,
    )
  }
  const state = fallbackState(status)
  return new ApiError(
    fallback,
    status >= 500 || status === 0 ? 'SERVICE_UNAVAILABLE' : `HTTP_${status}`,
    status || 503,
    { fieldErrors: [], relatedIds: [], retryable: state === 'UNKNOWN', operationState: state },
    undefined,
    payload,
  )
}

export function operationState(error: unknown): OperationState | undefined {
  return error instanceof ApiError ? error.details.operationState : undefined
}

export function requiresSameIntentRecovery(error: unknown): boolean {
  const state = operationState(error)
  return state === 'PROCESSING' || state === 'UNKNOWN'
}

export function mayStartCorrectedIntent(error: unknown): boolean {
  return operationState(error) === 'REJECTED'
}

function expireSession(id: string) {
  if (id !== readSessionId()) return
  clearSiteSessionStorage(sessionStorage)
  window.dispatchEvent(new Event('morrow:session-expired'))
}

const refreshes = new Map<string, Promise<string>>()
export const pendingSessionRefresh = (id: string) => refreshes.get(id)

function refreshSession(credentials: NonNullable<ReturnType<typeof readSessionCredentials>>) {
  const { id, refreshToken, refreshExpiresAt } = credentials
  if (refreshes.has(id)) return refreshes.get(id)
  const issuedAt = Date.now()
  if (!refreshToken || !refreshExpiresAt || refreshExpiresAt <= issuedAt) return
  const pending = request<TokenInfo>('POST', '/mall4cloud_auth/ua/token/refresh', {
    detached: true,
    data: { refreshToken },
  })
    .then(async (result) => {
      if (!hasRefreshCredentials(result))
        throw new ApiError('商城服务返回的会话信息不完整。', 'INVALID_RESPONSE', 502)
      if (readSessionId() === id) {
        saveSessionCredentials(result, id, issuedAt)
        await flushSession()
        checkSession(id)
      }
      return result.accessToken
    })
    .finally(() => refreshes.delete(id))
  refreshes.set(id, pending)
  return pending
}

function detachedRequest(config: AxiosRequestConfig) {
  return (
    config.detached ||
    (config.expectedSession === undefined && /^\/mall4cloud_[^/]+\/ua\//.test(config.url || ''))
  )
}

function checkSession(expected: string | null | undefined) {
  if (expected !== undefined && expected !== readSessionId()) {
    throw new axios.CanceledError('会话已切换。')
  }
}

function expiredError() {
  return new ApiError('登录已过期，请重新登录。', 'A00004', 401, {
    operationState: 'REJECTED',
    retryable: false,
  })
}

async function handleRequestError(error: ApiError, config?: InternalAxiosRequestConfig) {
  if (!config || detachedRequest(config)) throw error
  checkSession(config.expectedSession)
  const current = readSessionCredentials()
  if (!current || error.status === 403) throw error
  if (error.code === 'A00008') {
    if (current.accessToken === config.headers.get('Authorization')) expireSession(current.id)
    throw error
  }
  if (error.status !== 401 && error.code !== 'A00004') throw error

  const usedCurrentToken = current.accessToken === config.headers.get('Authorization')
  if (usedCurrentToken) {
    const refresh = config.sessionRetried ? undefined : refreshSession(current)
    if (!refresh) {
      expireSession(current.id)
      throw error
    }
    try {
      await refresh
    } catch {
      expireSession(current.id)
      throw error
    }
    checkSession(current.id)
  }
  // A request that reached the network keeps its original write result and recovery path.
  if (!config.sessionRetried && ['get', 'head'].includes(config.method?.toLowerCase() || 'get')) {
    return http.request({ ...config, sessionRetried: true })
  }
  throw error
}

export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 12000,
  transformResponse: [
    (value) => {
      try {
        return typeof value === 'string' ? parseResponse(value) : value
      } catch {
        throw new ApiError('商城服务返回的数据无法读取。', 'INVALID_RESPONSE', 502)
      }
    },
  ],
})

http.interceptors.request.use(async (config) => {
  config.headers.locale = 'zh_CN'
  if (detachedRequest(config)) return config

  const credentials = readSessionCredentials()
  if (config.expectedSession === undefined) config.expectedSession = credentials?.id ?? null
  checkSession(config.expectedSession)
  if (!credentials) return config

  let accessToken = credentials.accessToken
  const refresh =
    pendingSessionRefresh(credentials.id) ||
    (credentials.accessExpiresAt !== undefined && credentials.accessExpiresAt <= Date.now()
      ? refreshSession(credentials)
      : undefined)
  if (refresh) {
    try {
      accessToken = await refresh
    } catch {
      expireSession(credentials.id)
      throw expiredError()
    }
    checkSession(credentials.id)
  } else if (
    credentials.accessExpiresAt !== undefined &&
    credentials.accessExpiresAt <= Date.now()
  ) {
    expireSession(credentials.id)
    throw expiredError()
  }
  config.headers.set('Authorization', accessToken)
  return config
})

http.interceptors.response.use(
  (response: AxiosResponse) => {
    if (!detachedRequest(response.config)) checkSession(response.config.expectedSession)
    const body = response.data
    // Error envelopes do not carry the success-only serverTime field.
    if (
      body &&
      typeof body === 'object' &&
      typeof body.code === 'string' &&
      body.code !== '00000'
    ) {
      return handleRequestError(apiErrorFrom(response.status, body), response.config)
    }
    if (
      !body ||
      typeof body !== 'object' ||
      typeof body.code !== 'string' ||
      !('data' in body) ||
      typeof body.msg !== 'string' ||
      typeof body.requestId !== 'string' ||
      typeof body.serverTime !== 'string'
    ) {
      throw apiErrorFrom(response.status, body, '商城服务返回的数据不完整，请稍后重试。')
    }
    return response
  },
  (error) => {
    if (axios.isCancel(error)) return Promise.reject(error)
    if (error instanceof ApiError) return Promise.reject(error)
    const status = error.response?.status || 0
    const apiError = apiErrorFrom(
      status,
      error.response?.data,
      status === 403
        ? '没有权限执行此操作。'
        : status === 404
          ? '请求的内容不存在。'
          : status
            ? '请求未完成。'
            : '商城服务暂不可用，请查询本次操作状态。',
    )
    return handleRequestError(apiError, error.config)
  },
)

export async function request<T>(
  method: string,
  url: string,
  options: {
    params?: object
    data?: unknown
    signal?: AbortSignal
    headers?: Record<string, string>
    expectedSession?: string | null
    detached?: boolean
  } = {},
): Promise<T> {
  const config = { method, url, ...options }
  if (!detachedRequest(config) && config.expectedSession === undefined)
    config.expectedSession = readSessionId()
  const response = await http.request<ApiEnvelope<T>>(config)
  return response.data.data
}

export const errorMessage = (error: unknown) =>
  error instanceof Error ? error.message : '请求未完成。'

// Compatibility for the preserved prototype views; live writes use operationState.
// Only explicit precondition/authorization refusals prove a mutation was not accepted.
// Generic upstream A00005 and unknown errors may follow a committed transaction.
export const ambiguousResult = (error: unknown) =>
  !(error instanceof ApiError) ||
  ![
    '400',
    '401',
    '403',
    '404',
    '422',
    'A00004',
    'A00008',
    'OUT_OF_STOCK',
    'PRODUCT_UNAVAILABLE',
    'PRICE_CHANGED',
    'QUOTE_EXPIRED',
    'ADDRESS_REQUIRED',
    'COUPON_UNAVAILABLE',
    'PAYMENT_CHANNEL_UNAVAILABLE',
  ].includes(error.code)
