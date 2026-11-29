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
