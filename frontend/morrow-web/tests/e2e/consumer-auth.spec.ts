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
      if (path.endsWith('/site-config'))
        data = { agreementVersion: '2026-12', privacyVersion: '2026-12' }
      else if (path.endsWith('/documents/PRIVACY'))
        data = {
          type: 'PRIVACY',
          version: '2026-12',
          title: '隐私政策',
          content: '合成隐私政策，仅用于浏览器检查。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }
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
  const handle = page.getByRole('slider', { name: '拼图位置', exact: true })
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
  await expect(page.getByText('《用户注册协议》', { exact: true })).toBeVisible()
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
  await page.getByText('我已阅读并同意上述注册协议、隐私政策和会员服务条款').click()
  await expect(page.getByRole('checkbox')).toBeChecked()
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
  await expect(page.getByRole('slider', { name: '拼图位置', exact: true })).toBeEnabled()
  const response = page.waitForResponse((result) => result.url().endsWith('/captcha/check'))
  releaseCheck()
  await response
  await expect(page.getByRole('slider', { name: '拼图位置', exact: true })).toBeEnabled()
  expect(api.smsBody()).toBeNull()
  await expect(page.getByText('本机测试模式', { exact: true })).toHaveCount(0)
})

test('captcha supports keyboard positioning and links to the actual local test endpoint', async ({
  page,
}) => {
  const api = await installAuth(page)
  await page.goto('/forgot-password')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await page.getByRole('button', { name: '获取验证码', exact: true }).click()
  const slider = page.getByRole('slider', { name: '拼图位置', exact: true })
  await expect(slider).toBeEnabled()
  await slider.press('ArrowRight')
  await expect(slider).toHaveAttribute('aria-valuenow', '1')
  await slider.press('Shift+ArrowRight')
  await expect(slider).toHaveAttribute('aria-valuenow', '11')
  await slider.press('Enter')
  await expect(page.getByText('本机测试模式', { exact: true })).toBeVisible()
  expect(api.smsBody()?.scene).toBe('RESET_PASSWORD')
  await expect(page.getByRole('link', { name: '读取本机测试验证码' })).toHaveAttribute(
    'href',
    'http://127.0.0.1:9101/ua/local-test/sms/19900000005/browser-sms-1',
  )
})

for (const interruption of ['pointercancel', 'lostpointercapture', 'blur'])
  test(`captcha ${interruption} cancels without checking and permits a fresh attempt`, async ({
    page,
  }) => {
    const api = await installAuth(page)
    await page.goto('/forgot-password')
    await page.getByLabel('手机号', { exact: true }).fill('19900000005')
    await page.getByRole('button', { name: '获取验证码', exact: true }).click()
    const slider = page.getByRole('slider', { name: '拼图位置', exact: true })
    await expect(slider).toBeEnabled()
    await slider.scrollIntoViewIfNeeded()
    await slider.evaluate((element) => {
      element.addEventListener(
        'pointerdown',
        (event) => {
          ;(element as HTMLElement).dataset.testPointerId = String(
            (event as PointerEvent).pointerId,
          )
        },
        { once: true },
      )
    })
    const box = await slider.boundingBox()
    if (!box) throw new Error('Captcha slider missing')
    await page.mouse.move(box.x + 20, box.y + 20)
    await page.mouse.down()
    await page.mouse.move(box.x + 55, box.y + 20)
    await expect(slider).toHaveClass(/dragging/)
    await expect(slider).toHaveAttribute('aria-valuenow', '35')
    const pointerId = Number(await slider.getAttribute('data-test-pointer-id'))
    expect(Number.isSafeInteger(pointerId)).toBe(true)
    if (interruption === 'blur') await page.evaluate(() => window.dispatchEvent(new Event('blur')))
    else if (interruption === 'lostpointercapture')
      await slider.evaluate((element, pointer) => element.releasePointerCapture(pointer), pointerId)
    else await slider.dispatchEvent('pointercancel', { pointerId })
    await page.mouse.up()
    await expect(slider).not.toHaveClass(/dragging/)
    expect(api.smsBody()).toBeNull()
    await slider.press('Home')
    await slider.press('ArrowRight')
    await slider.press('Enter')
    await expect(page.getByText('本机测试模式', { exact: true })).toBeVisible()
  })

test('a second pointer cannot move or cancel the active captcha gesture', async ({ page }) => {
  const api = await installAuth(page)
  const pageErrors: string[] = []
  page.on('pageerror', (error) => pageErrors.push(error.message))
  await page.goto('/forgot-password')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await page.getByRole('button', { name: '获取验证码', exact: true }).click()
  const slider = page.getByRole('slider', { name: '拼图位置', exact: true })
  await expect(slider).toBeEnabled()
  await slider.scrollIntoViewIfNeeded()
  await slider.evaluate((element) => {
    element.addEventListener(
      'pointerdown',
      (event) => {
        ;(element as HTMLElement).dataset.testPointerId = String((event as PointerEvent).pointerId)
      },
      { once: true },
    )
  })
  const box = await slider.boundingBox()
  if (!box) throw new Error('Captcha slider missing')
  await page.mouse.move(box.x + 20, box.y + 20)
  await page.mouse.down()
  await page.mouse.move(box.x + 50, box.y + 20)
  await expect(slider).toHaveClass(/dragging/)
  await expect(slider).toHaveAttribute('aria-valuenow', '30')
  const pointerId = Number(await slider.getAttribute('data-test-pointer-id'))
  expect(Number.isSafeInteger(pointerId)).toBe(true)
  const secondPointerId = pointerId + 1
  const position = await slider.getAttribute('aria-valuenow')
  await slider.dispatchEvent('pointerdown', {
    pointerId: secondPointerId,
    clientX: box.x + 50,
    button: 0,
  })
  await slider.dispatchEvent('pointermove', { pointerId: secondPointerId, clientX: box.x + 200 })
  await slider.dispatchEvent('pointercancel', { pointerId: secondPointerId })
  await expect(slider).toHaveAttribute('aria-valuenow', position!)
  await expect(slider).toHaveClass(/dragging/)
  expect(api.smsBody()).toBeNull()
  await page.mouse.up()
  await expect(page.getByText('本机测试模式', { exact: true })).toBeVisible()
  expect(pageErrors).toEqual([])
})

test('an unavailable agreement blocks SMS and can be retried without losing the phone', async ({
  page,
}) => {
  await installAuth(page)
  let reads = 0
  await page.route('**/mall4cloud_platform/ua/documents/TERMS', async (route) => {
    if (++reads === 1) {
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          msg: '协议暂不可用',
          requestId: 'agreement-test',
          details: { operationState: 'REJECTED', retryable: true },
        },
      })
    } else
      await route.fulfill({
        json: success({
          type: 'TERMS',
          version: '2026-12',
          title: '消费者用户协议',
          content: '合成协议，仅用于浏览器检查。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }),
      })
  })
  await page.goto('/register')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await expect(page.getByRole('alert')).toContainText('用户协议暂时无法加载')
  await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '重新加载协议与隐私政策', exact: true }).click()
  await expect(page.getByText('《用户注册协议》', { exact: true })).toBeVisible()
  await expect(page.getByLabel('手机号', { exact: true })).toHaveValue('19900000005')
  await expect(page.getByRole('checkbox')).not.toBeChecked()
  await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeEnabled()
})

const privacyFailures: { name: string; response: 'null' | 'missing' | 'version' | 'network' }[] = [
  { name: 'null document', response: 'null' },
  { name: 'missing document fields', response: 'missing' },
  { name: 'version mismatch', response: 'version' },
  { name: 'network failure', response: 'network' },
]

for (const scenario of privacyFailures)
  test(`registration stays locked for a ${scenario.name} privacy response and recovers on retry`, async ({
    page,
  }) => {
    await installAuth(page)
    let broken = true
    let reads = 0
    await page.route('**/mall4cloud_platform/ua/documents/PRIVACY', async (route) => {
      reads++
      if (!broken) {
        await route.fulfill({
          json: success({
            type: 'PRIVACY',
            version: '2026-12',
            title: '隐私政策',
            content: '恢复后的隐私政策。',
            effectiveAt: '2026-12-01T00:00:00Z',
          }),
        })
      } else if (scenario.response === 'null') {
        await route.fulfill({ json: success(null) })
      } else if (scenario.response === 'missing') {
        await route.fulfill({ json: success({ type: 'PRIVACY', version: '2026-12' }) })
      } else if (scenario.response === 'version') {
        await route.fulfill({
          json: success({
            type: 'PRIVACY',
            version: '2026-11',
            title: '隐私政策',
            content: '版本不匹配。',
            effectiveAt: '2026-12-01T00:00:00Z',
          }),
        })
      } else await route.abort('failed')
    })
    const pageErrors: string[] = []
    page.on('pageerror', (error) => pageErrors.push(error.message))
    await page.goto('/register')
    await page.getByLabel('手机号', { exact: true }).fill('19900000005')
    await expect(page.getByRole('alert')).toContainText('隐私政策暂时无法加载')
    await expect(page.getByRole('alert')).not.toContainText('Cannot read properties')
    await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeDisabled()
    await expect(page.getByRole('button', { name: '注册并前往登录' })).toBeDisabled()
    await expect(page.getByRole('checkbox')).toHaveCount(0)

    broken = false
    await page.getByRole('button', { name: '重新加载协议与隐私政策', exact: true }).click()
    await expect(page.getByText('《隐私政策》', { exact: true })).toBeVisible()
    await expect(page.getByLabel('手机号', { exact: true })).toHaveValue('19900000005')
    await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeEnabled()
    expect(reads).toBeGreaterThanOrEqual(2)
    expect(pageErrors).toEqual([])
  })

test('a missing site-config privacy version also keeps registration disabled and is retryable', async ({
  page,
}) => {
  await installAuth(page)
  let broken = true
  await page.route('**/mall4cloud_platform/ua/site-config', async (route) => {
    await route.fulfill({
      json: success(
        broken
          ? { agreementVersion: '2026-12' }
          : { agreementVersion: '2026-12', privacyVersion: '2026-12' },
      ),
    })
  })
  await page.goto('/register')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await expect(page.getByRole('alert')).toContainText('隐私政策暂时无法加载')
  await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeDisabled()
  broken = false
  await page.getByRole('button', { name: '重新加载协议与隐私政策', exact: true }).click()
  await expect(page.getByText('《隐私政策》', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeEnabled()
})

for (const path of ['/register', '/forgot-password'])
  test(`${path} explains incomplete and invalid phone numbers and clears the error when corrected`, async ({
    page,
  }) => {
    await installAuth(page)
    await page.goto(path)
    const phone = page.getByLabel('手机号', { exact: true })
    await phone.fill('123')
    await phone.blur()
    await expect(page.getByRole('alert')).toContainText('请输入11位有效手机号')
    await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeDisabled()
    await expect(
      page.getByRole('button', {
        name: path === '/register' ? '注册并前往登录' : '确认重设密码',
      }),
    ).toBeDisabled()

    await phone.fill('12345678901')
    await expect(page.getByRole('alert')).toContainText('手机号格式不正确')
    await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeDisabled()

    await phone.fill('19900000005')
    await expect(page.locator('#consumer-phone-error')).toBeEmpty()
    await expect(page.getByRole('button', { name: '获取验证码', exact: true })).toBeEnabled()
  })

test('malformed SMS success stays unknown and cannot enable registration', async ({ page }) => {
  await installAuth(page)
  await page.route('**/mall4cloud_auth/ua/sms', (route) => route.fulfill({ json: success(null) }))
  await page.goto('/register')
  await expect(page.getByText('《用户注册协议》', { exact: true })).toBeVisible()
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  await requestSms(page)
  await expect(page.getByRole('status')).toContainText('短信申请结果暂未确认')
  await expect(page.getByText('本机测试模式', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '注册并前往登录' })).toBeDisabled()
  await expect(page.getByRole('button', { name: /s后重试/ })).toBeDisabled()
})

test('password length, phone equality and confirmation errors are explained at the fields', async ({
  page,
}) => {
  await installAuth(page)
  await page.goto('/register')
  await page.getByLabel('手机号', { exact: true }).fill('19900000005')
  const password = page.getByLabel('设置密码', { exact: true })
  const confirm = page.getByLabel('确认密码', { exact: true })
  await password.fill('Ab#1')
  await confirm.click()
  await expect(page.getByRole('alert')).toContainText('密码须为6–20位')
  await password.fill('19900000005')
  await expect(page.getByRole('alert')).toContainText('密码不能与手机号相同')
  await password.fill('Example#123')
  await confirm.fill('Different#123')
  await confirm.press('Tab')
  await expect(page.getByRole('alert')).toContainText('两次输入的密码不一致')
  await confirm.fill('Example#123')
  await expect(page.getByRole('alert')).toHaveCount(0)
})

test('registration fits mobile and desktop without smaller-than-16px inputs', async ({
  page,
}, testInfo) => {
  await installAuth(page)
  for (const width of [320, 390, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/register')
    await expect(page.getByText('《用户注册协议》', { exact: true })).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    expect(
      await page
        .getByLabel('手机号', { exact: true })
        .evaluate((element) => parseFloat(getComputedStyle(element).fontSize)),
    ).toBeGreaterThanOrEqual(16)
    if (width !== 390)
      await page.screenshot({
        path: testInfo.outputPath(`auth-register-${width}.png`),
        fullPage: true,
      })
  }
})
