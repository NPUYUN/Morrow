import { expect, test, type Page } from '@playwright/test'
import { fixtures, success } from './fixtures'

test.use({
  isMobile: true,
  hasTouch: true,
  viewport: { width: 390, height: 844 },
  userAgent:
    'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36',
})

const phone = '19900000005'
const password = 'Example#123'
const smsId = (sequence: number) => 'mobile-browser-test-sms-' + sequence

async function prepare(page: Page) {
  await fixtures(page)
  const sent: { path: string; body: Record<string, unknown> }[] = []
  const expiry = new Date(Date.now() + 600_000).toISOString()
  let smsCount = 0
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const request = route.request()
      const path = new URL(request.url()).pathname
      if (request.method() === 'POST') sent.push({ path, body: request.postDataJSON() })
      if (path.includes('/captcha/image/')) {
        return route.fulfill({
          contentType: 'image/svg+xml',
          body: '<svg xmlns="http://www.w3.org/2000/svg" width="330" height="155"><rect width="330" height="155" fill="#eeeeee"/></svg>',
        })
      }
      let data: unknown
      if (path.endsWith('/site-config')) data = { agreementVersion: 'v1', privacyVersion: 'v1' }
      else if (path.includes('/documents/'))
        data = {
          type: path.split('/').pop(),
          title: '合成条款',
          version: 'v1',
          content: '合成条款第一段。\n' + 'a'.repeat(120) + '\n合成条款末段。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }
      else if (path.endsWith('/captcha/get'))
        data = {
          captchaToken: 'mobile-captcha',
          backgroundUrl: '/api/captcha/image/bg',
          pieceUrl: '/api/captcha/image/piece',
          expiresAt: expiry,
        }
      else if (path.endsWith('/captcha/check'))
        data = { captchaVerification: 'mobile-proof', expiresAt: expiry }
      else if (path.endsWith('/ua/sms'))
        return route.fulfill({
          headers: { 'X-Morrow-Sms-Mode': 'TEST_SINK_NO_DELIVERY' },
          json: success({ requestId: smsId(++smsCount), cooldownSeconds: 60, expiresIn: 600 }),
        })
      else if (path.endsWith('/ua/sms/login'))
        data = { accessToken: 'test-session', sysType: 0, expiresIn: 1800 }
      else if (path.endsWith('/user/register') || path.endsWith('/password/reset')) data = null
      else return route.fallback()
      await route.fulfill({ json: success(data) })
    },
  )
  return (suffix: string) =>
    sent.filter(({ path }) => path.endsWith(suffix)).map(({ body }) => body)
}

async function fits(page: Page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  const sizes = await page
    .locator('form input:not([type="checkbox"])')
    .evaluateAll((inputs) => inputs.map((input) => parseFloat(getComputedStyle(input).fontSize)))
  expect(Math.min(...sizes)).toBeGreaterThanOrEqual(16)
}

async function sendCode(page: Page, recipient = phone) {
  const number = page.getByLabel('手机号', { exact: true })
  await expect(number).toHaveAttribute('inputmode', 'numeric')
  await number.tap()
  await number.fill(recipient)
  await page.getByRole('button', { name: '获取验证码' }).tap()
  const slider = page.getByRole('slider', { name: '拼图位置' })
  await expect(slider).toBeEnabled()
  await slider.scrollIntoViewIfNeeded()
  await fits(page)
  if (page.context().browser()?.browserType().name() === 'chromium') {
    const box = await slider.boundingBox()
    if (!box) throw new Error('Missing captcha handle')
    const session = await page.context().newCDPSession(page)
    try {
      const at = (offset: number) => [{ x: box.x + 20 + offset, y: box.y + 20 }]
      await session.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: at(0) })
      for (const offset of [20, 40, 60, 80])
        await session.send('Input.dispatchTouchEvent', {
          type: 'touchMove',
          touchPoints: at(offset),
        })
      await session.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    } finally {
      await session.detach()
    }
  } else {
    await slider.press('ArrowRight')
    await slider.press('Enter')
  }
  await expect(page.getByRole('button', { name: /s后重试/ })).toBeDisabled()
  const sms = page.getByLabel('短信验证码', { exact: true })
  await expect(sms).toHaveAttribute('autocomplete', 'one-time-code')
  await expect(sms).toHaveAttribute('inputmode', 'numeric')
  await sms.tap()
  await sms.pressSequentially('012345', { delay: 60 })
  await expect(sms).toHaveValue('012345')
}

async function fillNewPassword(page: Page) {
  await page.locator('#consumer-password').tap()
  await page.locator('#consumer-password').fill(password)
  await page.locator('#consumer-confirm').tap()
  await page.locator('#consumer-confirm').fill(password)
}

test('320px touch registration reads all policies and returns to the same product after login', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 568 })
  const sent = await prepare(page)
  await page.goto('/login?redirect=' + encodeURIComponent('/products/100?skuId=201'))
  await page.getByRole('link', { name: '免费注册' }).tap()
  await expect(page.getByRole('heading', { name: '免费注册' })).toBeVisible()
  await sendCode(page)
  expect(sent('/ua/sms')).toEqual([
    { phone, scene: 'REGISTER', captchaVerification: 'mobile-proof' },
  ])
  await fillNewPassword(page)
  const submit = page.getByRole('button', { name: '注册并前往登录' })
  await expect(submit).toBeDisabled()
  await expect(page.getByText('请阅读并同意相关协议后再注册。')).toBeVisible()
  for (const title of ['《用户注册协议》', '《隐私政策》', '《会员服务条款》']) {
    const summary = page.getByText(title, { exact: true })
    expect((await summary.boundingBox())?.height).toBeGreaterThanOrEqual(44)
    await summary.tap()
    await expect(page.locator('.xd-terms details[open] p')).toBeVisible()
    await fits(page)
    await summary.tap()
  }
  await page.getByText('我已阅读并同意上述注册协议、隐私政策和会员服务条款').tap()
  await submit.tap()
  await expect(page.getByText('注册完成，请使用手机号和新密码登录。')).toBeVisible()
  expect(sent('/user/register')).toEqual([
    {
      userName: phone,
      password,
      smsRequestId: smsId(1),
      smsCode: '012345',
      agreementVersion: 'v1',
    },
  ])
  expect(sent('/ua/login')).toHaveLength(0)
  await page.locator('#account').fill(phone)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).tap()
  await expect(page).toHaveURL('/products/100?skuId=201')
  expect(sent('/ua/login')).toEqual([{ principal: phone, credentials: password, sysType: 0 }])
})

test('touch password reset keeps checkout return and a fresh SMS login proof', async ({ page }) => {
  const sent = await prepare(page)
  await page.goto('/checkout')
  await page.getByRole('link', { name: '忘记密码？' }).tap()
  await expect(page.getByRole('heading', { name: '重设密码' })).toBeVisible()
  await sendCode(page)
  await fillNewPassword(page)
  await page.getByRole('button', { name: '确认重设密码' }).tap()
  await expect(page.getByText('密码已重设，请使用新密码登录。')).toBeVisible()
  expect(sent('/password/reset')).toEqual([
    { phone, smsRequestId: smsId(1), code: '012345', newPassword: password },
  ])
  expect(sent('/ua/login')).toHaveLength(0)
  await page.getByRole('button', { name: '短信登录' }).tap()
  await expect(page.locator('.access-sms')).toBeVisible()
  await sendCode(page, '19900000006')
  const login = page.getByRole('button', { name: '登录', exact: true })
  await expect(login).toBeEnabled()
  await page.getByLabel('手机号', { exact: true }).fill(phone)
  await expect(page.getByLabel('短信验证码', { exact: true })).toHaveValue('')
  await expect(login).toBeDisabled()
  await expect(page.getByRole('button', { name: '获取验证码' })).toBeEnabled()
  await sendCode(page)
  await login.tap()
  await expect(page).toHaveURL('/checkout')
  expect(sent('/ua/sms').map((body) => body.scene)).toEqual(['RESET_PASSWORD', 'LOGIN', 'LOGIN'])
  expect(sent('/ua/sms/login')).toEqual([{ phone, smsRequestId: smsId(3), code: '012345' }])
})

test('landscape touch login keyboard hints and unsafe return fall back to home', async ({
  page,
}) => {
  await prepare(page)
  await page.setViewportSize({ width: 812, height: 375 })
  await page.goto('/login?redirect=' + encodeURIComponent('//outside.invalid'))
  await expect(page.locator('#account')).toHaveAttribute('inputmode', 'numeric')
  await expect(page.locator('#password')).toHaveAttribute('autocomplete', 'current-password')
  await expect(page.locator('#password')).toHaveAttribute('enterkeyhint', 'go')
  await fits(page)
  await page.locator('#account').fill(phone)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: '显示密码' }).tap()
  await expect(page.locator('#password')).toHaveAttribute('type', 'text')
  await page.getByRole('button', { name: '登录', exact: true }).tap()
  await expect(page).toHaveURL('/')
})
