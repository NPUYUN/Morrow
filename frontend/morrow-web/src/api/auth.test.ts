import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  request: vi.fn(),
  httpRequest: vi.fn(),
}))

vi.mock('./client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./client')>()
  return {
    ...actual,
    request: mocks.request,
    http: { request: mocks.httpRequest },
  }
})
vi.mock('../lib/site', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../lib/site')>()),
  sessionType: 0,
  siteRole: 'consumer',
}))

import { allowsLocalSmsTestLink, authApi, encryptCaptchaPoint } from './auth'

describe('consumer authentication API adapter', () => {
  beforeEach(() => {
    mocks.request.mockReset()
    mocks.httpRequest.mockReset()
  })

  it.each(['127.0.0.1', 'localhost', '[::1]'])(
    'allows the local test link on loopback host %s',
    (host) => {
      expect(allowsLocalSmsTestLink(host)).toBe(true)
    },
  )

  it.each(['morrow.example', '192.168.1.4', '127.0.0.2'])(
    'hides the local test link on non-loopback host %s',
    (host) => {
      expect(allowsLocalSmsTestLink(host)).toBe(false)
    },
  )

  it('keeps registration on AUTH-008 and sends only the frozen fields', async () => {
    mocks.request.mockResolvedValue(null)
    const input = {
      userName: '19900000001',
      password: 'Morrow#123',
      smsRequestId: 'req_123',
      smsCode: '123456',
      agreementVersion: '2026-11',
    }
    await expect(authApi.register(input)).resolves.toBeNull()
    expect(mocks.request).toHaveBeenCalledWith('POST', '/mall4cloud_user/ua/user/register', {
      data: input,
    })
  })

  it('sends reset credentials to AUTH-009 without an idempotency header', async () => {
    mocks.request.mockResolvedValue(null)
    const input = {
      phone: '19900000001',
      smsRequestId: 'req_123',
      code: '123456',
      newPassword: 'Morrow#456',
    }
    await authApi.resetPassword(input)
    expect(mocks.request).toHaveBeenCalledWith('POST', '/mall4cloud_auth/ua/password/reset', {
      data: input,
    })
  })

  it('keeps SMS code out of the response and exposes only the transport mode header', async () => {
    mocks.httpRequest.mockResolvedValue({
      data: {
        code: '00000',
        data: { requestId: 'req_123', cooldownSeconds: 60, expiresIn: 600 },
      },
      headers: { 'x-morrow-sms-mode': 'TEST_SINK_NO_DELIVERY' },
    })
    await expect(authApi.sendSms('19900000001', 'REGISTER', 'proof')).resolves.toEqual({
      requestId: 'req_123',
      cooldownSeconds: 60,
      expiresIn: 600,
      deliveryMode: 'TEST_SINK_NO_DELIVERY',
    })
    expect(mocks.httpRequest.mock.calls[0][0]).toMatchObject({
      method: 'POST',
      url: '/mall4cloud_auth/ua/sms',
      data: { phone: '19900000001', scene: 'REGISTER', captchaVerification: 'proof' },
    })
  })

  it.each([
    null,
    {},
    { requestId: '   ', cooldownSeconds: 60, expiresIn: 600 },
    { requestId: 'req_123', cooldownSeconds: '60', expiresIn: 600 },
    { requestId: 'req_123', cooldownSeconds: 60.5, expiresIn: 600 },
    { requestId: 'req_123', cooldownSeconds: -1, expiresIn: 600 },
    { requestId: 'req_123', cooldownSeconds: 60, expiresIn: 0 },
    { requestId: 'req/123', cooldownSeconds: 60, expiresIn: 600 },
  ])('keeps malformed SMS success unknown and rejects it (%j)', async (data) => {
    mocks.httpRequest.mockResolvedValue({
      data: { code: '00000', data },
      headers: { 'x-morrow-sms-mode': 'TEST_SINK_NO_DELIVERY' },
    })
    await expect(authApi.sendSms('19900000001', 'REGISTER', 'proof')).rejects.toMatchObject({
      name: 'ApiError',
      code: 'INVALID_RESPONSE',
      status: 502,
      details: { operationState: 'UNKNOWN', retryable: true },
    })
  })

  it('does not treat a missing or malformed SMS mode header as confirmed delivery', async () => {
    mocks.httpRequest.mockResolvedValue({
      data: {
        code: '00000',
        data: { requestId: 'req_123', cooldownSeconds: 60, expiresIn: 600 },
      },
      headers: { 'x-morrow-sms-mode': 'not a mode' },
    })
    await expect(authApi.sendSms('19900000001', 'REGISTER', 'proof')).resolves.toMatchObject({
      deliveryMode: 'UNKNOWN',
    })
  })

  it('refuses registration when the public agreement and document versions disagree', async () => {
    mocks.request.mockResolvedValueOnce({ agreementVersion: '2026-11' }).mockResolvedValueOnce({
      type: 'TERMS',
      version: '2026-10',
      title: 'Terms',
      content: 'text',
      effectiveAt: '2026-11-01T00:00:00Z',
    })
    await expect(authApi.registrationAgreement()).rejects.toThrow('当前用户协议暂不可用')
  })

  it.each([
    null,
    {
      type: 'TERMS',
      version: ' 2026-11 ',
      title: 'Terms',
      content: 'text',
      effectiveAt: '2026-11-01T00:00:00Z',
    },
    {
      type: 'PRIVACY',
      version: '2026-11',
      title: 'Terms',
      content: 'text',
      effectiveAt: '2026-11-01T00:00:00Z',
    },
    {
      type: 'TERMS',
      version: '2026-11',
      title: ' ',
      content: 'text',
      effectiveAt: '2026-11-01T00:00:00Z',
    },
    {
      type: 'TERMS',
      version: '2026-11',
      title: 'Terms',
      content: ' ',
      effectiveAt: '2026-11-01T00:00:00Z',
    },
    {
      type: 'TERMS',
      version: '2026-11',
      title: 'Terms',
      content: 'text',
      effectiveAt: 'not-a-date',
    },
  ])('refuses incomplete or wrong-type agreement content (%j)', async (terms) => {
    mocks.request
      .mockResolvedValueOnce({ agreementVersion: '2026-11' })
      .mockResolvedValueOnce(terms)
    await expect(authApi.registrationAgreement()).rejects.toThrow('当前用户协议暂不可用')
  })

  it.each([
    { site: null, document: null },
    { site: {}, document: null },
    {
      site: { privacyVersion: '2026-11' },
      document: null,
    },
    {
      site: { privacyVersion: '2026-11' },
      document: {
        type: 'TERMS',
        version: '2026-11',
        title: '隐私政策',
        content: 'text',
        effectiveAt: '2026-11-01T00:00:00Z',
      },
    },
    {
      site: { privacyVersion: '2026-11' },
      document: {
        type: 'PRIVACY',
        version: '2026-10',
        title: '隐私政策',
        content: 'text',
        effectiveAt: '2026-11-01T00:00:00Z',
      },
    },
    {
      site: { privacyVersion: '2026-11' },
      document: {
        type: 'PRIVACY',
        version: '2026-11',
        title: ' ',
        content: 'text',
        effectiveAt: '2026-11-01T00:00:00Z',
      },
    },
    {
      site: { privacyVersion: '2026-11' },
      document: {
        type: 'PRIVACY',
        version: '2026-11',
        title: '隐私政策',
        content: ' ',
        effectiveAt: '2026-11-01T00:00:00Z',
      },
    },
    {
      site: { privacyVersion: '2026-11' },
      document: {
        type: 'PRIVACY',
        version: '2026-11',
        title: '隐私政策',
        content: 'text',
        effectiveAt: 'bad-date',
      },
    },
  ])('rejects an incomplete privacy response safely (%j)', async ({ site, document }) => {
    mocks.request.mockResolvedValueOnce(site).mockResolvedValueOnce(document)
    await expect(authApi.privacy()).rejects.toThrow('当前隐私政策暂不可用')
  })

  it('hides transport details when privacy requests fail', async () => {
    mocks.request.mockRejectedValueOnce(
      new Error("Cannot read properties of null (reading 'type')"),
    )
    await expect(authApi.privacy()).rejects.toThrow('当前隐私政策暂不可用，请检查网络后重试。')
  })

  it('encodes captcha coordinates as an opaque URL-safe value', async () => {
    const encrypted = await encryptCaptchaPoint('captcha_abc123', { x: 124, y: 5 })
    expect(encrypted).toMatch(/^[A-Za-z0-9_-]+$/)
    expect(encrypted).not.toContain('124')
  })
})
