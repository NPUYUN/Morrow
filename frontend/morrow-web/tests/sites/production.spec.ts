import { test, expect, type Page } from '@playwright/test'
import { fixtures } from '../e2e/fixtures'
const roles = ['consumer', 'merchant', 'platform'] as const
type Role = (typeof roles)[number]
function identity(project: string) {
  const role = project.split('-')[0] as Role
  return {
    role,
    sysType: roles.indexOf(role),
    key: 'morrow.' + role + '.accessToken',
    protectedPath:
      role === 'consumer' ? '/cart' : role === 'merchant' ? '/orders' : '/applications',
  }
}
async function fillLogin(page: Page, role: Role) {
  await page
    .getByLabel(role === 'consumer' ? '手机号' : '登录账号', { exact: true })
    .fill(role === 'consumer' ? '13800000000' : 'test-staff')
  await page.getByLabel('密码', { exact: true }).fill('Example_123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
}
async function mockApi(page: Page, role: Role) {
  if (role === 'consumer') await fixtures(page)
  else
    await page.route('**/api/**', (route) =>
      route.fulfill({ json: { code: '00000', data: { list: [], total: 0 } } }),
    )
}
test('built site rejects legacy and other-role sessions before protected requests', async ({
  page,
}, info) => {
  const { role, key, protectedPath } = identity(info.project.name)
  const calls: string[] = []
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.startsWith('/api/')) calls.push(r.url())
  })
  await page.addInitScript(
    ({ role }) => {
      sessionStorage.setItem('morrow.accessToken', 'legacy-token')
      sessionStorage.setItem(
        'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.accessToken',
        'other-role-token',
      )
    },
    { role },
  )
  await page.goto(protectedPath)
  await expect(page).toHaveURL(new RegExp('/login\\?redirect='))
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(calls).toEqual([])
})
test('role login sends sysType, preserves redirect and raw token, logout clears only this role', async ({
  page,
}, info) => {
  const { role, sysType, key, protectedPath } = identity(info.project.name)
  await mockApi(page, role)
  const logins: unknown[] = [],
    authorizations: string[] = []
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.startsWith('/api/') && !r.url().endsWith('/ua/login'))
      authorizations.push(r.headers().authorization || '')
  })
  await page.route('**/api/mall4cloud_auth/ua/login', async (route) => {
    logins.push(route.request().postDataJSON())
    await route.fulfill({
      json: { code: '00000', data: { accessToken: 'role-test-token', expiresIn: 1800, sysType } },
    })
  })
  await page.route('**/api/mall4cloud_auth/login_out', (route) =>
    route.fulfill({ json: { code: '00000', data: null } }),
  )
  await page.goto(protectedPath)
  await page.evaluate(() => sessionStorage.setItem('morrow.unrelated', 'keep'))
  await fillLogin(page, role)
  await expect(page).toHaveURL(new RegExp(protectedPath + '$'))
  await expect.poll(() => authorizations.includes('role-test-token')).toBe(true)
  expect(logins).toEqual([
    {
      principal: role === 'consumer' ? '13800000000' : 'test-staff',
      credentials: 'Example_123',
      sysType,
    },
  ])
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('role-test-token')
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect.poll(() => page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.unrelated'))).toBe('keep')
  if (role !== 'consumer') await expect(page).toHaveURL(/\/login$/)
})
test('login refuses a token issued for another role', async ({ page }, info) => {
  const { role, sysType, key } = identity(info.project.name)
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({
      json: {
        code: '00000',
        data: { accessToken: 'wrong-role-token', expiresIn: 1800, sysType: (sysType + 1) % 3 },
      },
    }),
  )
  await page.goto('/login')
  await fillLogin(page, role)
  await expect(page.getByText('登录身份与当前网站不匹配，请使用对应账号。')).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  await expect(page).toHaveURL(/\/login$/)
})
test('expired token returns to the same site login and keeps the requested page', async ({
  page,
}, info) => {
  const { key, protectedPath } = identity(info.project.name)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'expired-token'), key)
  await page.route('**/api/**', (route) =>
    route.fulfill({ json: { code: 'A00004', data: null, msg: 'expired' } }),
  )
  await page.goto(protectedPath)
  await expect(page).toHaveURL(new RegExp('/login\\?redirect='))
  await expect(page.getByText('登录已过期，请重新登录。').first()).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
})
test('403 keeps the session and shows permission failure', async ({ page }, info) => {
  const { key, protectedPath } = identity(info.project.name)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'valid-token'), key)
  await page.route('**/api/**', (route) =>
    route.fulfill({ status: 403, json: { code: 'FORBIDDEN', data: null } }),
  )
  await page.goto(protectedPath)
  await expect(page.getByText('没有权限执行此操作。').first()).toBeVisible()
  await expect(page).toHaveURL(new RegExp(protectedPath + '$'))
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('valid-token')
})
test('production has no preview directory or cross-role application routes', async ({
  page,
}, info) => {
  const { role } = identity(info.project.name)
  await page.goto('/prototype')
  await expect(page.getByText('页面不存在', { exact: true }).first()).toBeVisible()
  await expect(page.locator('.prototype-toolbar')).toHaveCount(0)
  await expect(page.getByRole('link', { name: '页面目录', exact: true })).toHaveCount(0)
  for (const path of role === 'consumer'
    ? ['/merchant', '/platform']
    : role === 'merchant'
      ? ['/applications', '/cart']
      : ['/inventory', '/products/1001/edit', '/cart']) {
    await page.goto(path)
    await expect(page.getByText('页面不存在', { exact: true }).first()).toBeVisible()
  }
})
test('login rejects external redirect destinations', async ({ page }, info) => {
  const { role, sysType } = identity(info.project.name)
  await mockApi(page, role)
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({
      json: { code: '00000', data: { accessToken: 'redirect-test', expiresIn: 1800, sysType } },
    }),
  )
  await page.goto('/login?redirect=' + encodeURIComponent('//untrusted.example/path'))
  await fillLogin(page, role)
  await expect(page).toHaveURL(/:\d+\/$/)
})

test('failed remote logout always clears this local session', async ({ page }, info) => {
  const { role, key, protectedPath } = identity(info.project.name)
  await mockApi(page, role)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'temporary-test-session'), key)
  await page.route('**/api/mall4cloud_auth/login_out', (route) => route.abort())
  await page.goto(protectedPath)
  await page.getByRole('button', { name: '退出登录', exact: true }).first().click()
  await expect.poll(() => page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  if (role !== 'consumer') await expect(page).toHaveURL(/\/login\?logout=local$/)
})

test('consumer evidence upload sends file bytes without the mall session to storage', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  const image = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a7x8AAAAASUVORK5CYII=',
    'base64',
  )
  await page.addInitScript(() =>
    sessionStorage.setItem('morrow.consumer.accessToken', 'mall-only-secret'),
  )
  await page.route('**/api/**', (route) => route.fulfill({ json: { code: '00000', data: {} } }))
  await page.route('**/api/**/order_detail?*', (route) =>
    route.fulfill({
      json: {
        code: '00000',
        data: {
          orderId: '904',
          status: 5,
          orderItems: [
            {
              orderItemId: '404',
              spuName: '通勤耳机',
              skuName: '标准款',
              count: 1,
              reviewable: true,
            },
          ],
        },
      },
    }),
  )
  let hash = '',
    uploaded = false,
    failUpload = true,
    submitted: any
  await page.route('**/api/mall4cloud_biz/a/files/upload-ticket', (route) => {
    if (failUpload)
      return route.fulfill({
        status: 503,
        json: { code: 'UPLOAD_UNAVAILABLE', msg: '上传暂不可用，请重试。', data: null },
      })
    const body = route.request().postDataJSON()
    hash = body.sha256
    expect(body.scene).toBe('REVIEW')
    expect(body.size).toBe(image.length)
    expect(hash).toHaveLength(64)
    return route.fulfill({
      json: {
        code: '00000',
        data: {
          fileId: '7001',
          uploadUrl: 'https://storage.example.test/proof',
          method: 'PUT',
          headers: { 'Content-Type': 'image/png' },
          maxSize: 10485760,
          expiresAt: new Date(Date.now() + 600000).toISOString(),
        },
      },
    })
  })
  await page.route('https://storage.example.test/proof', (route) => {
    expect(route.request().method()).toBe('PUT')
    expect(route.request().headers().authorization).toBeUndefined()
    expect(route.request().headers().cookie).toBeUndefined()
    expect(route.request().postDataBuffer()).toEqual(image)
    uploaded = true
    return route.fulfill({ status: 200, body: '' })
  })
  await page.route('**/api/mall4cloud_biz/a/files/7001/complete', (route) => {
    expect(uploaded).toBe(true)
    expect(route.request().postDataJSON()).toEqual({ sha256: hash })
    return route.fulfill({
      json: {
        code: '00000',
        data: {
          fileId: '7001',
          url: 'https://storage.example.test/view',
          status: 'READY',
          contentType: 'image/png',
          size: image.length,
        },
      },
    })
  })
  await page.route('**/api/mall4cloud_product/a/reviews', (route) => {
    submitted = route.request().postDataJSON()
    return route.fulfill({ json: { code: '00000', data: {} } })
  })
  await page.goto('/orders/904/review')
  await page.getByLabel('评价内容').fill('附件包含实际文件内容')
  await page
    .getByLabel('上传图片')
    .setInputFiles({ name: 'proof.png', mimeType: 'image/png', buffer: image })
  await expect(page.getByRole('button', { name: '提交评价', exact: true })).toBeDisabled()
  await expect(page.getByRole('alert')).not.toBeEmpty()
  await expect(page.getByLabel('评价内容')).toHaveValue('附件包含实际文件内容')
  failUpload = false
  await page
    .getByLabel('上传图片')
    .setInputFiles({ name: 'proof.png', mimeType: 'image/png', buffer: image })
  await expect(page.getByRole('alert')).toContainText('已上传 1 个文件')
  await page.getByRole('button', { name: '提交评价', exact: true }).click()
  await expect.poll(() => submitted?.imageFileIds).toEqual(['7001'])
  expect(submitted.orderItemId).toBe('404')
})

test('consumer account requests never carry an administrator role', async ({ page }, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  const submissions: any[] = []
  await page.route('**/api/**', (route) => {
    if (route.request().method() === 'POST') submissions.push(route.request().postDataJSON())
    return route.fulfill({ json: { code: '00000', data: null } })
  })
  for (const path of ['/register', '/forgot-password']) {
    await page.goto(path)
    await page.getByLabel('手机号', { exact: true }).fill('13800000000')
    await page.getByLabel('短信验证码').fill('123456')
    await page
      .getByLabel(path === '/register' ? '设置密码' : '密码', { exact: true })
      .fill('Example_123')
    await page.getByLabel('确认密码', { exact: true }).fill('Example_123')
    if (path === '/register') await page.getByRole('checkbox').check()
    await page
      .getByRole('button', { name: path === '/register' ? '注册' : '重设密码', exact: true })
      .click()
    await expect.poll(() => submissions.length).toBe(path === '/register' ? 1 : 2)
  }
  for (const body of submissions) expect(body.role).toBeUndefined()
})
