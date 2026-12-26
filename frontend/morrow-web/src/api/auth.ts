import { ApiError, http, request } from './client'
import { sessionType, siteRole } from '../lib/site'
import type { TokenInfo } from '../lib/session-credentials'

export interface CaptchaChallenge {
  captchaToken: string
  backgroundUrl: string
  pieceUrl: string
  expiresAt: string
}

export interface CaptchaProof {
  captchaVerification: string
  expiresAt: string
}

export interface SmsSendResult {
  requestId: string
  cooldownSeconds: number
  expiresIn: number
  deliveryMode: string
}

export interface LegalDocument {
  type: 'TERMS' | 'PRIVACY' | 'SHOP_RULES'
  version: string
  title: string
  content: string
  effectiveAt: string
}

interface SiteConfig {
  agreementVersion: string
}

export function allowsLocalSmsTestLink(hostname: string): boolean {
  return ['127.0.0.1', 'localhost', '[::1]'].includes(hostname.toLowerCase())
}

function base64Url(bytes: Uint8Array): string {
  let binary = ''
  bytes.forEach((byte) => (binary += String.fromCharCode(byte)))
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
}

/** v1 challenge-point envelope: AES-GCM with an IV and token AAD; the server re-encodes it for Anji. */
export async function encryptCaptchaPoint(captchaToken: string, point: { x: number; y: number }) {
  const encoder = new TextEncoder()
  const keyBytes = await crypto.subtle.digest('SHA-256', encoder.encode(captchaToken))
  const key = await crypto.subtle.importKey('raw', keyBytes, { name: 'AES-GCM' }, false, [
    'encrypt',
  ])
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const ciphertext = new Uint8Array(
    await crypto.subtle.encrypt(
      { name: 'AES-GCM', iv, additionalData: encoder.encode(captchaToken) },
      key,
      encoder.encode(JSON.stringify(point)),
    ),
  )
  const packed = new Uint8Array(iv.length + ciphertext.length)
  packed.set(iv)
  packed.set(ciphertext, iv.length)
  return base64Url(packed)
}

export const authApi = {
  async loginSms(phone: string, smsRequestId: string, code: string, signal?: AbortSignal) {
    const result = await request<TokenInfo>('POST', '/mall4cloud_auth/ua/sms/login', {
      data: { phone, smsRequestId, code },
      signal,
    })
    if (!result?.accessToken || result.sysType !== 0) throw new Error('短信登录响应无效。')
    return result
  },
  async login(
    principal: string,
    credentials: string,
    captchaVerification?: string,
    signal?: AbortSignal,
  ) {
    const result = await request<TokenInfo>('POST', '/mall4cloud_auth/ua/login', {
      data: { principal, credentials, sysType: sessionType, captchaVerification },
      signal,
    })
    if (typeof result?.accessToken !== 'string' || !result.accessToken)
      throw new Error('登录响应缺少会话信息，请重试。')
    if (siteRole !== 'unified' && result.sysType !== sessionType)
      throw new Error('登录身份与当前网站不匹配，请使用对应账号。')
    return result
  },
  getCaptcha: (clientNonce: string) =>
    request<CaptchaChallenge>('POST', '/mall4cloud_auth/ua/captcha/get', {
      data: { captchaType: 'blockPuzzle', clientNonce },
    }),
  checkCaptcha: async (captchaToken: string, point: { x: number; y: number }) => {
    const encryptedPoint = await encryptCaptchaPoint(captchaToken, point)
    return request<CaptchaProof>('POST', '/mall4cloud_auth/ua/captcha/check', {
      data: { captchaToken, encryptedPoint },
    })
  },
  async sendSms(
    phone: string,
    scene:
      | 'REGISTER'
      | 'LOGIN'
      | 'CHANGE_PHONE'
      | 'BIND_WECHAT'
      | 'RESET_PASSWORD'
      | 'PAYMENT_PASSWORD'
      | 'ACTIVATE_MERCHANT',
    captchaVerification: string,
  ) {
    const response = await http.request<{
      code: string
      data: Omit<SmsSendResult, 'deliveryMode'>
      msg: string
      requestId: string
      serverTime: string
    }>({
      method: 'POST',
      url: '/mall4cloud_auth/ua/sms',
      data: { phone, scene, captchaVerification },
    })
    const body = response.data
    const data = body?.data
    if (
      body?.code !== '00000' ||
      !data ||
      typeof data.requestId !== 'string' ||
      !/^[A-Za-z0-9_-]{1,80}$/.test(data.requestId) ||
      !Number.isSafeInteger(data.cooldownSeconds) ||
      data.cooldownSeconds < 0 ||
      !Number.isSafeInteger(data.expiresIn) ||
      data.expiresIn <= 0
    ) {
      throw new ApiError('短信申请结果暂未确认，请稍后重新获取。', 'INVALID_RESPONSE', 502)
    }
    const headerMode = response.headers['x-morrow-sms-mode']
    return {
      ...data,
      deliveryMode:
        typeof headerMode === 'string' && /^[A-Za-z0-9_-]{1,40}$/.test(headerMode)
          ? headerMode
          : 'UNKNOWN',
    }
  },
  async privacy() {
    const [site, doc] = await Promise.all([
      request<SiteConfig & { privacyVersion: string }>(
        'GET',
        '/mall4cloud_platform/ua/site-config',
      ),
      request<LegalDocument>('GET', '/mall4cloud_platform/ua/documents/PRIVACY'),
    ])
    if (
      doc.type !== 'PRIVACY' ||
      !doc.version ||
      doc.version !== site.privacyVersion ||
      !doc.content?.trim()
    )
      throw new Error('隐私政策暂不可用，请重试。')
    return doc
  },
  async registrationAgreement() {
    const [site, terms] = await Promise.all([
      request<SiteConfig>('GET', '/mall4cloud_platform/ua/site-config'),
      request<LegalDocument>('GET', '/mall4cloud_platform/ua/documents/TERMS'),
    ])
    if (
      !site ||
      !terms ||
      typeof site.agreementVersion !== 'string' ||
      !site.agreementVersion.trim() ||
      typeof terms.version !== 'string' ||
      !terms.version.trim() ||
      site.agreementVersion !== site.agreementVersion.trim() ||
      terms.version !== terms.version.trim() ||
      site.agreementVersion !== terms.version ||
      terms.type !== 'TERMS' ||
      typeof terms.title !== 'string' ||
      !terms.title.trim() ||
      typeof terms.content !== 'string' ||
      !terms.content.trim() ||
      typeof terms.effectiveAt !== 'string' ||
      !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/.test(
        terms.effectiveAt,
      ) ||
      !Number.isFinite(Date.parse(terms.effectiveAt))
    )
      throw new Error('当前用户协议版本暂不可确认，请稍后再试。')
    return terms
  },
  register: (input: {
    userName: string
    password: string
    smsRequestId: string
    smsCode: string
    agreementVersion: string
    nickName?: string
  }) => request<null>('POST', '/mall4cloud_user/ua/user/register', { data: input }),
  resetPassword: (input: {
    phone: string
    smsRequestId: string
    code: string
    newPassword: string
  }) => request<null>('POST', '/mall4cloud_auth/ua/password/reset', { data: input }),
  logout: (accessToken: string) =>
    request<void>('POST', '/mall4cloud_auth/login_out', {
      detached: true,
      headers: { Authorization: accessToken },
    }),
}
