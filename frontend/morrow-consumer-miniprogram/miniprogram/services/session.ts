import { remoteMode } from './config'
import {
  integer,
  invalid,
  type Method,
  type Query,
  request,
  row,
  StoreError,
  string,
} from './transport'

const prefix = 'morrow.consumerMini.remote.'
const sessionKey = prefix + 'session.v1'
const auth = '/mall4cloud_auth'

interface Credentials {
  accessToken: string
  refreshToken: string
  accessExpiresAt: number
  refreshExpiresAt: number
}

let session: Credentials | null | undefined
let era = 0
let refresh: { era: number; value: Promise<Credentials> } | undefined
let identityChanging = false

export const accountEra = () => era
export const sameAccount = (expected: number) => expected === era

function readSession(): Credentials | null {
  if (session !== undefined) return session
  try {
    const saved = wx.getStorageSync(sessionKey) as Credentials | undefined
    if (
      saved &&
      typeof saved.accessToken === 'string' &&
      saved.accessToken &&
      typeof saved.refreshToken === 'string' &&
      saved.refreshToken &&
      Number.isSafeInteger(saved.accessExpiresAt) &&
      Number.isSafeInteger(saved.refreshExpiresAt)
    ) {
      session = saved
      return saved
    }
  } catch {
    /* An unavailable store does not grant access. */
  }
  session = null
  return session
}

export const signedIn = () => remoteMode && Boolean(readSession())

function credentials(value: unknown, started: number): Credentials {
  const data = row(value)
  if (data.sysType !== 0) return invalid('返回的账号身份不适用于消费者端。')
  const accessToken = string(data.accessToken),
    refreshToken = string(data.refreshToken)
  if (!accessToken || !refreshToken || accessToken === refreshToken) return invalid()
  return {
    accessToken,
    refreshToken,
    accessExpiresAt: started + integer(data.expiresIn, 1) * 1000,
    refreshExpiresAt: started + integer(data.refreshExpiresIn, 1) * 1000,
  }
}

function save(next: Credentials) {
  wx.setStorageSync(sessionKey, next)
  session = next
}

function clear() {
  era++
  session = null
  wx.removeStorageSync(sessionKey)
}

function expired() {
  return new StoreError('请登录后继续。', 'A00004', 401, { operationState: 'REJECTED' })
}

function switched() {
  return new StoreError('账号已切换，请刷新当前页面。', 'ACCOUNT_CHANGED', 409, {
    operationState: 'REJECTED',
  })
}

function checkEra(expected: number) {
  if (!sameAccount(expected)) throw switched()
}

async function revoke(token: string) {
  await request('POST', auth + '/login_out', { token })
}

async function rotate(expected: number): Promise<Credentials> {
  checkEra(expected)
  if (refresh?.era === expected) return refresh.value
  const current = readSession()
  const started = Date.now()
  if (!current || current.refreshExpiresAt <= started) {
    clear()
    throw expired()
  }
  const value = (async () => {
    try {
      const replacement = credentials(
        await request('POST', auth + '/ua/token/refresh', {
          data: { refreshToken: current.refreshToken },
        }),
        started,
      )
      if (!sameAccount(expected)) {
        void revoke(replacement.accessToken).catch(() => undefined)
        throw switched()
      }
      save(replacement)
      return replacement
    } catch (error) {
      if (!sameAccount(expected)) throw switched()
      clear()
      throw expired()
    } finally {
      if (refresh?.era === expected) refresh = undefined
    }
  })()
  refresh = { era: expected, value }
  return value
}

export async function protectedRequest<T>(
  method: Method,
  path: string,
  options: { data?: object | string; query?: Query; key?: string } = {},
): Promise<T> {
  const expected = era
  let current = readSession()
  if (!current || identityChanging) throw expired()
  if (current.accessExpiresAt <= Date.now() || refresh?.era === expected)
    current = await rotate(expected)
  const send = (token: string) => request<T>(method, path, { ...options, token })
  try {
    const data = await send(current.accessToken)
    checkEra(expected)
    return data
  } catch (error) {
    checkEra(expected)
    if (
      error instanceof StoreError &&
      error.status !== 403 &&
      (error.status === 401 || error.code === 'A00004' || error.code === 'A00008')
    ) {
      if (error.code === 'A00008') {
        clear()
        throw expired()
      }
      if (method === 'GET') {
        const latest = readSession()
        const replacement =
          latest && latest.accessToken !== current.accessToken ? latest : await rotate(expected)
        const data = await send(replacement.accessToken)
        checkEra(expected)
        return data
      }
    }
    throw error
  }
}

export async function signIn(phone: string, password: string, proof?: string, active = () => true) {
  return authenticate(
    '/ua/login',
    { principal: phone, credentials: password, sysType: 0, captchaVerification: proof },
    active,
  )
}
export async function signInSms(
  phone: string,
  smsRequestId: string,
  code: string,
  active = () => true,
) {
  return authenticate('/ua/sms/login', { phone, smsRequestId, code }, active)
}
export async function signInWechat(code: string, active = () => true) {
  return authenticate('/ua/wechat/login', { code }, active)
}
export async function bindWechat(
  input: { bindTicket: string; phone: string; smsRequestId: string; code: string },
  key: string,
  active = () => true,
) {
  return authenticate('/ua/wechat/bind-phone', input, active, key)
}
async function authenticate(route: string, data: object, active: () => boolean, key?: string) {
  if (identityChanging) throw new Error('账号操作正在处理。')
  identityChanging = true
  const expected = ++era
  const previous = readSession()
  const started = Date.now()
  try {
    const next = credentials(await request('POST', auth + route, { data, key }), started)
    if (!sameAccount(expected) || !active()) {
      void revoke(next.accessToken).catch(() => undefined)
      throw switched()
    }
    save(next)
    if (previous) void revoke(previous.accessToken).catch(() => undefined)
  } finally {
    identityChanging = false
  }
}

export async function signOut() {
  const current = readSession()
  clear()
  if (current) await revoke(current.accessToken)
}

export function promptLogin() {
  if (!signedIn()) {
    wx.navigateTo({ url: '/pages/login/login' })
    return false
  }
  return true
}

export function newKey(): Promise<string> {
  return new Promise((resolve, reject) =>
    wx.getRandomValues({
      length: 16,
      success: ({ randomValues }) =>
        resolve(
          Array.from(new Uint8Array(randomValues), (byte) =>
            byte.toString(16).padStart(2, '0'),
          ).join(''),
        ),
      fail: () => reject(new Error('当前微信版本无法生成安全请求编号。')),
    }),
  )
}

export interface WriteIntent<T> {
  key: string
  input: T
}

function intentKey(operation: string, owner: string) {
  const current = readSession()
  if (!current) throw expired()
  return prefix + 'intent.' + owner + '.' + operation
}

// Pending writes survive token rotation. A new login uses an independent
// session but must also be able to resume writes belonging to the same account.
export function readIntent<T>(operation: string, owner: string): WriteIntent<T> | undefined {
  const entry = wx.getStorageSync(intentKey(operation, owner)) as
    { owner?: string; intent?: WriteIntent<T> } | undefined
  return entry?.owner === owner ? entry.intent : undefined
}

export function saveIntent<T>(operation: string, owner: string, intent: WriteIntent<T>) {
  wx.setStorageSync(intentKey(operation, owner), { owner, intent })
}

export function clearIntent(operation: string, owner: string) {
  const key = intentKey(operation, owner)
  if (readIntent(operation, owner)) wx.removeStorageSync(key)
}
