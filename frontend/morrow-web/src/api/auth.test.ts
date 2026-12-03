import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  request: vi.fn(),
  httpRequest: vi.fn(),
}))

vi.mock('./client', () => ({
  request: mocks.request,
  http: { request: mocks.httpRequest },
}))
vi.mock('../lib/site', () => ({ sessionType: 0, siteRole: 'consumer' }))

import { authApi, encryptCaptchaPoint } from './auth'

describe('consumer authentication API adapter', () => {
  beforeEach(() => {
    mocks.request.mockReset()
    mocks.httpRequest.mockReset()
  })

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
      data: { data: { requestId: 'req_123', cooldownSeconds: 60, expiresIn: 600 } },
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

  it('refuses registration when the public agreement and document versions disagree', async () => {
    mocks.request.mockResolvedValueOnce({ agreementVersion: '2026-11' }).mockResolvedValueOnce({
      type: 'TERMS',
      version: '2026-10',
      title: 'Terms',
      content: 'text',
      effectiveAt: '2026-11-01T00:00:00Z',
    })
    await expect(authApi.registrationAgreement()).rejects.toThrow('当前用户协议版本暂不可确认')
  })

  it('encodes captcha coordinates as an opaque URL-safe value', async () => {
    const encrypted = await encryptCaptchaPoint('captcha_abc123', { x: 124, y: 5 })
    expect(encrypted).toMatch(/^[A-Za-z0-9_-]+$/)
    expect(encrypted).not.toContain('124')
  })
})
