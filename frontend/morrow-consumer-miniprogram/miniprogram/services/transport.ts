import { gatewayUrl } from './config'

export interface Details {
  recoveryId?: string
  operationState?: 'REJECTED' | 'UNKNOWN' | 'PROCESSING'
  retryable?: boolean
  fieldErrors?: { field: string; message: string }[]
}

export class StoreError extends Error {
  constructor(
    message: string,
    readonly code: string,
    readonly status: number,
    readonly details: Details = {},
    readonly requestId?: string,
  ) {
    super(message)
  }
}

export const message = (error: unknown) => (error instanceof Error ? error.message : '请求未完成。')
export const unknownWrite = (error: unknown) =>
  !(error instanceof StoreError) || error.details.operationState !== 'REJECTED'

// wx.request runs with dataType=text. Quoting large integer lexemes must happen
// before JSON.parse converts those lexemes to Number.
function parseBody(raw: string): unknown {
  return JSON.parse(
    raw.replace(/"(?:[^"\\]|\\.)*"|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/g, (token) =>
      /^-?\d+$/.test(token) && !Number.isSafeInteger(Number(token)) ? '"' + token + '"' : token,
    ),
  )
}

export function invalid(message = '商城返回的数据不完整，请刷新后重试。'): never {
  throw new StoreError(message, 'INVALID_RESPONSE', 502, { operationState: 'UNKNOWN' })
}

export type Query = Record<string, string | number | boolean | undefined>
export type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'
type Body = string | object | ArrayBuffer

export function request<T>(
  method: Method,
  path: string,
  options: {
    data?: Body
    query?: Query
    token?: string
    key?: string
    onSmsMode?: (mode: string) => void
  } = {},
): Promise<T> {
  const entries = Object.entries(options.query || {}).filter(([, value]) => value !== undefined)
  const url =
    gatewayUrl(path) +
    (entries.length
      ? '?' +
        entries
          .map(([key, value]) => encodeURIComponent(key) + '=' + encodeURIComponent(String(value)))
          .join('&')
      : '')
  const header: Record<string, string> = { locale: 'zh_CN', 'Content-Type': 'application/json' }
  if (options.token) header.Authorization = options.token
  if (options.key) header['Idempotency-Key'] = options.key
  return new Promise<T>((resolve, reject) => {
    wx.request({
      url,
      method,
      header,
      data: options.data,
      dataType: '其他',
      responseType: 'text',
      timeout: 12000,
      success(res) {
        try {
          const payload = typeof res.data === 'string' ? parseBody(res.data) : invalid()
          const status = res.statusCode
          if (!payload || typeof payload !== 'object') return invalid()
          const row = payload as {
            code?: unknown
            msg?: unknown
            data?: T
            requestId?: string
            serverTime?: unknown
            details?: Details
          }
          if (status !== 200 || row.code !== '00000') {
            const code = typeof row.code === 'string' ? row.code : 'HTTP_' + status
            throw new StoreError(
              typeof row.msg === 'string' && row.msg ? row.msg : '商城请求暂时无法完成。',
              code,
              status,
              {
                ...row.details,
                operationState:
                  row.details?.operationState ||
                  (status >= 500 || (status === 200 && code === 'A00005') ? 'UNKNOWN' : 'REJECTED'),
              },
              row.requestId,
            )
          }
          if (
            !('data' in row) ||
            typeof row.msg !== 'string' ||
            typeof row.requestId !== 'string' ||
            typeof row.serverTime !== 'string'
          )
            return invalid()
          const smsMode = Object.entries(res.header).find(
            ([key]) => key.toLowerCase() === 'x-morrow-sms-mode',
          )?.[1]
          if (options.onSmsMode && typeof smsMode === 'string') options.onSmsMode(smsMode)
          resolve(row.data as T)
        } catch (error) {
          reject(
            error instanceof StoreError
              ? error
              : new StoreError('商城返回的数据无法读取。', 'INVALID_RESPONSE', res.statusCode, {
                  operationState: 'UNKNOWN',
                }),
          )
        }
      },
      fail() {
        reject(
          new StoreError('网络请求未确认，请检查连接后刷新。', 'NETWORK_ERROR', 0, {
            operationState: 'UNKNOWN',
          }),
        )
      },
    })
  })
}

export function row(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  return value as Record<string, unknown>
}

export function rows(value: unknown): unknown[] {
  if (!Array.isArray(value)) return invalid()
  return value
}

export const isId = (value: string) =>
  /^[1-9]\d{0,18}$/.test(value) && (value.length < 19 || value <= '9223372036854775807')

export function id(value: unknown): string {
  const text = typeof value === 'string' ? value : Number.isSafeInteger(value) ? String(value) : ''
  return isId(text) ? text : invalid()
}

export function integer(value: unknown, min = 0): number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min
    ? value
    : invalid()
}

export function string(value: unknown): string {
  if (typeof value !== 'string') return invalid()
  return value
}

export function optionalText(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

export function publicImage(value: unknown) {
  const url = optionalText(value)
  return /^https?:\/\/[^\s]+$/.test(url) ? url : ''
}

export function queryText(value?: string) {
  try {
    return decodeURIComponent(value || '')
  } catch {
    return value || ''
  }
}

export function putFileBytes(url: string, data: ArrayBuffer, contentType: string): Promise<void> {
  const desktop = wx.getSystemInfoSync().platform === 'devtools'
  if (
    !/^https:\/\/[^/@?#]+\//.test(url) &&
    !(desktop && /^http:\/\/(127\.0\.0\.1|localhost):\d+\//.test(url))
  )
    return Promise.reject(new Error('上传服务地址不可用。'))
  return new Promise((resolve, reject) => {
    wx.request({
      url,
      method: 'PUT',
      header: { 'Content-Type': contentType },
      data,
      dataType: '其他',
      responseType: 'text',
      timeout: 60000,
      success: ({ statusCode }) =>
        statusCode >= 200 && statusCode < 300
          ? resolve()
          : reject(
              new StoreError('上传服务拒绝了文件。', 'UPLOAD_REJECTED', statusCode, {
                operationState: statusCode >= 500 ? 'UNKNOWN' : 'REJECTED',
              }),
            ),
      fail: () =>
        reject(
          new StoreError('上传结果待确认，请刷新附件状态。', 'NETWORK_ERROR', 0, {
            operationState: 'UNKNOWN',
          }),
        ),
    })
  })
}

export async function wechatCode() {
  const result = await wx.login()
  if (!result.code) throw new Error('微信未返回有效登录code。')
  return result.code
}
