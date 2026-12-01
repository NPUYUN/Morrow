import { expect, test, type Page } from '@playwright/test'
import { success } from './fixtures'

async function installAuth(page: Page, deferSms = false) {
  let submitted: Record<string, unknown> | null = null
  let smsBody: Record<string, unknown> | null = null
  let allowSms = () => {}
  const smsGate = new Promise<void>((resolve) => {
    allowSms = resolve
  })
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const path = new URL(route.request().url()).pathname
      if (path.includes('/captcha/image/')) {
        await route.fulfill({
          contentType: 'image/svg+xml',
          body: '<svg xmlns="http://www.w3.org/2000/svg" width="330" height="155"><rect width="330" height="155" fill="#d6dbe2"/></svg>',
        })
        return
      }
      let data: unknown = null
      if (path.endsWith('/site-config')) data = { agreementVersion: '2026-12' }
      else if (path.endsWith('/documents/TERMS'))
        data = {
          type: 'TERMS',
          version: '2026-12',
          title: '消费者用户协议',
          content: '本页协议内容来自服务端。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }
      else if (path.endsWith('/captcha/get'))
        data = {
          captchaToken: 'browser-challenge',
          backgroundUrl: '/api/captcha/image/background',
          pieceUrl: '/api/captcha/image/piece',
          expiresAt: '2027-12-01T00:00:00Z',
        }
      else if (path.endsWith('/captcha/check')) {
        const body = route.request().postDataJSON()
        expect(body.captchaToken).toBe('browser-challenge')
        expect(body.encryptedPoint).toMatch(/^[A-Za-z0-9_-]+$/)
        expect(body.encryptedPoint).not.toContain('"x"')
        data = { captchaVerification: 'browser-proof', expiresAt: '2027-12-01T00:00:00Z' }
      } else if (path.endsWith('/ua/sms')) {
        smsBody = route.request().postDataJSON()
        if (deferSms) await smsGate
        await route.fulfill({
          json: success({ requestId: 'browser-sms-1', cooldownSeconds: 60, expiresIn: 600 }),
          headers: { 'X-Morrow-Sms-Mode': 'TEST_SINK_NO_DELIVERY' },
        })
        return
      } else if (path.endsWith('/user/register') || path.endsWith('/password/reset')) {
        submitted = route.request().postDataJSON()
      } else if (path.endsWith('/shop_cart/info')) data = { shopCarts: [], totalMoney: 0 }
      await route.fulfill({ json: success(data) })
    },
  )
  return { submitted: () => submitted, smsBody: () => smsBody, allowSms: () => allowSms() }
}

async function requestSms(page: Page) {
  await page.getByRole('button', { name: '获取验证码', exact: true }).click()
  const handle = page.getByRole('button', { name: '向右拖动拼图块', exact: true })
  await expect(handle).toBeEnabled()
  await handle.scrollIntoViewIfNeeded()
  const box = await handle.boundingBox()
  if (!box) throw new Error('Captcha handle was not rendered')
  await page.mouse.move(box.x + 20, box.y + 20)
  await page.mouse.down()
  await page.mouse.move(box.x + 100, box.y + 20, { steps: 5 })
  await page.mouse.up()
}

test('registration validates matching passwords and returns to login without a session', async ({
  page,
}) => {
  const api = await installAuth(page)
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: '消费者用户协议' })).toBeVisible()
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await requestSms(page)
  await expect(page.getByText('本机测试模式', { exact: true })).toBeVisible()
  expect(api.smsBody()).toEqual({
    phone: '19900000005',
    scene: 'REGISTER',
    captchaVerification: 'browser-proof',
  })
  await page.getByLabel('短信验证码', { exact: true }).fill('123456')
  await page.getByLabel('设置密码', { exact: true }).fill('Example#123')
  await page.getByLabel('确认密码', { exact: true }).fill('Different#123')
  await page.getByRole('checkbox').check()
  await expect(page.getByRole('button', { name: '注册并前往登录' })).toBeDisabled()
  await page.getByLabel('确认密码', { exact: true }).fill('Example#123')
  await page.getByRole('button', { name: '注册并前往登录' }).click()
  await expect(page).toHaveURL(/login\?registered=1/)
  await expect(page.getByText('注册完成，请使用手机号和新密码登录。')).toBeVisible()
  expect(api.submitted()).toEqual({
    userName: '19900000005',
    password: 'Example#123',
    smsRequestId: 'browser-sms-1',
    smsCode: '123456',
    agreementVersion: '2026-12',
  })
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.accessToken'))).toBeNull()
})

test('password reset uses its own SMS scene and no implicit login', async ({ page }) => {
  const api = await installAuth(page)
  await page.goto('/forgot-password')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await requestSms(page)
  await expect(page.getByText('本机测试模式', { exact: true })).toBeVisible()
  expect(api.smsBody()?.scene).toBe('RESET_PASSWORD')
  await page.getByLabel('短信验证码', { exact: true }).fill('123456')
  await page.getByLabel('新密码', { exact: true }).fill('Example#123')
  await page.getByLabel('确认密码', { exact: true }).fill('Example#123')
  await page.getByRole('button', { name: '确认重设密码' }).click()
  await expect(page).toHaveURL(/login\?passwordReset=1/)
  expect(api.submitted()).toEqual({
    phone: '19900000005',
    smsRequestId: 'browser-sms-1',
    code: '123456',
    newPassword: 'Example#123',
  })
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.accessToken'))).toBeNull()
})

test('a late SMS response cannot restore a proof for a changed phone', async ({ page }) => {
  const api = await installAuth(page, true)
  await page.goto('/register')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await requestSms(page)
  await expect.poll(() => api.smsBody()?.phone).toBe('19900000005')
  await page.getByLabel('手机号', { exact: true }).fill('19900000006')
  const response = page.waitForResponse((result) => result.url().endsWith('/ua/sms'))
  api.allowSms()
  await response
  await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeEnabled()
  await expect(page.getByText('本机测试模式', { exact: true })).toHaveCount(0)
  await page.getByLabel('短信验证码', { exact: true }).fill('123456')
  await page.getByLabel('设置密码', { exact: true }).fill('Example#123')
  await page.getByLabel('确认密码', { exact: true }).fill('Example#123')
  await page.getByRole('checkbox').check()
  await expect(page.getByRole('button', { name: '注册并前往登录' })).toBeDisabled()
})

test('an old captcha check cannot request SMS after the phone and challenge changed', async ({
  page,
}) => {
  const api = await installAuth(page)
  let checkStarted = false
  let releaseCheck = () => {}
  const checkGate = new Promise<void>((resolve) => {
    releaseCheck = resolve
  })
  await page.route('**/mall4cloud_auth/ua/captcha/check', async (route) => {
    checkStarted = true
    await checkGate
    await route.fulfill({
      json: success({ captchaVerification: 'old-proof', expiresAt: '2027-12-01T00:00:00Z' }),
    })
  })
  await page.goto('/register')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await requestSms(page)
  await expect.poll(() => checkStarted).toBe(true)
  await page.getByLabel('手机号', { exact: true }).fill('19900000006')
  await page.getByRole('button', { name: '获取验证码', exact: true }).click()
  await expect(page.getByRole('button', { name: '向右拖动拼图块', exact: true })).toBeEnabled()
  const response = page.waitForResponse((result) => result.url().endsWith('/captcha/check'))
  releaseCheck()
  await response
  await expect(page.getByRole('button', { name: '向右拖动拼图块', exact: true })).toBeEnabled()
  expect(api.smsBody()).toBeNull()
  await expect(page.getByText('本机测试模式', { exact: true })).toHaveCount(0)
})
