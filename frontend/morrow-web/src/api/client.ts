import axios from 'axios'
import { tokenKey } from '../lib/site'
import { parseResponse } from '../lib/json'

export class ApiError extends Error {
  constructor(
    message: string,
    public code = 'NETWORK',
  ) {
    super(message)
    this.name = 'ApiError'
  }
}
export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 12000,
  transformResponse: [
    (value) => {
      try {
        return typeof value === 'string' ? parseResponse(value) : value
      } catch {
        throw new ApiError('商城服务返回的数据无法读取，请重试。', 'INVALID_RESPONSE')
      }
    },
  ],
})
http.interceptors.request.use((config) => {
  config.headers.locale = 'zh_CN'
  const token = sessionStorage.getItem(tokenKey)
  if (token) config.headers.Authorization = token
  return config
})
http.interceptors.response.use(
  (response) => {
    // Vite's proxy may return an empty HTTP 200 after a connection failure.
    if (
      !response.data ||
      typeof response.data !== 'object' ||
      typeof response.data.code !== 'string'
    ) {
      throw new ApiError('暂时无法连接商城服务，请稍后重试。')
    }
    const { code, msg } = response.data
    if (code === '00000') return response
    if (code === 'A00004' || code === 'A00008') {
      sessionStorage.removeItem(tokenKey)
      window.dispatchEvent(new Event('morrow:session-expired'))
      throw new ApiError('登录已过期，请重新登录。', code)
    }
    throw new ApiError(msg || '请求未完成，请重试。', code)
  },
  (error) => {
    if (axios.isCancel(error)) return Promise.reject(error)
    const status = error.response?.status
    if (status === 401) {
      sessionStorage.removeItem(tokenKey)
      window.dispatchEvent(new Event('morrow:session-expired'))
    }
    return Promise.reject(
      new ApiError(
        status === 401
          ? '登录已过期，请重新登录。'
          : status === 403
            ? '没有权限执行此操作。'
            : status === 404
              ? '请求的内容不存在。'
              : '暂时无法连接商城服务，请稍后重试。',
        String(status || 'NETWORK'),
      ),
    )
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
  const response = await http.request<{ code: string; data: T }>({ method, url, ...options })
  return response.data.data
}
export const errorMessage = (error: unknown) =>
  error instanceof Error ? error.message : '请求未完成，请重试。'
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
