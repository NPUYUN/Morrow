import axios, { type AxiosResponse } from 'axios'
import { parseResponse } from '../lib/json'
import { clearSiteSessionStorage, tokenKey } from '../lib/site'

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

function clearExpiredSession(error: ApiError, requestToken: unknown) {
  if (error.status === 403) return
  if (error.status !== 401 && !['A00004', 'A00008', 'A00009'].includes(error.code)) return
  if (
    typeof requestToken !== 'string' ||
    !requestToken ||
    requestToken !== sessionStorage.getItem(tokenKey)
  )
    return
  clearSiteSessionStorage(sessionStorage)
  window.dispatchEvent(new Event('morrow:session-expired'))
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

http.interceptors.request.use((config) => {
  config.headers.locale = 'zh_CN'
  if (!config.headers.Authorization) {
    const token = sessionStorage.getItem(tokenKey)
    if (token) config.headers.Authorization = token
  }
  return config
})

http.interceptors.response.use(
  (response: AxiosResponse) => {
    const body = response.data
    // Error envelopes do not carry the success-only serverTime field.
    if (
      body &&
      typeof body === 'object' &&
      typeof body.code === 'string' &&
      body.code !== '00000'
    ) {
      const error = apiErrorFrom(response.status, body)
      clearExpiredSession(error, response.config.headers.get('Authorization'))
      throw error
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
    clearExpiredSession(apiError, error.config?.headers?.get?.('Authorization'))
    return Promise.reject(apiError)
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
  } = {},
): Promise<T> {
  const response = await http.request<ApiEnvelope<T>>({ method, url, ...options })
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
