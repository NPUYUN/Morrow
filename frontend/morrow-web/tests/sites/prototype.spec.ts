import { test, expect } from '@playwright/test'
const roles = ['consumer', 'merchant', 'platform'] as const
type Role = (typeof roles)[number]
function identity(project: string) {
  const role = project.split('-')[0] as Role,
    index = roles.indexOf(role)
  return {
    role,
    index,
    key: 'morrow.' + role + '.accessToken',
    base: 'http://127.0.0.1:' + (5190 + index),
  }
}
test('directory covers this site only, all deep links render after refresh', async ({
  page,
}, info) => {
  test.setTimeout(120000)
  const { role, base } = identity(info.project.name),
    errors: string[] = [],
    api: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.startsWith('/api/')) api.push(r.url())
  })
  await page.goto('/prototype')
  await expect(page.locator('h1')).toContainText(
    role === 'consumer' ? '消费者' : role === 'merchant' ? '商家' : '平台',
  )
  const paths = await page
    .locator('.prototype-directory a')
    .evaluateAll((links) => links.map((link) => new URL((link as HTMLAnchorElement).href).pathname))
  expect(paths).toHaveLength(role === 'consumer' ? 34 : role === 'merchant' ? 18 : 23)
  for (const path of paths) {
    await page.goto(base + path)
    await expect(page.locator('h1,h2').first()).toBeVisible()
    await expect(page.locator('.detail-loading,.skeleton-card').first()).toBeHidden()
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      path,
    ).toBe(true)
  }
  expect(errors).toEqual([])
  expect(api).toEqual([])
})
test('role switch opens the other website rather than a prefixed route', async ({ page }, info) => {
  const { index } = identity(info.project.name),
    next = (index + 1) % 3
  await page.goto('/')
  const nav = page.getByRole('navigation', { name: '预览角色' })
  await expect(
    nav.getByRole('link', { name: ['消费者', '商家', '平台'][next], exact: true }),
  ).toHaveAttribute('href', 'http://127.0.0.1:' + (5190 + next) + '/')
  await nav.getByRole('link', { name: ['消费者', '商家', '平台'][next], exact: true }).click()
  await expect(page).toHaveURL('http://127.0.0.1:' + (5190 + next) + '/')
  await expect(page.locator(next === 0 ? '.site-header' : '.admin-shell')).toBeVisible()
})
test('storage stays on its own origin when switching sites', async ({ page }, info) => {
  const { key, index, base } = identity(info.project.name),
    next = (index + 1) % 3
  await page.goto('/')
  await page.evaluate(
    ({ key }) => {
      sessionStorage.setItem(key, 'retained-role')
      sessionStorage.setItem('morrow.isolation-test', 'source-site')
    },
    { key },
  )
  await page.goto('http://127.0.0.1:' + (5190 + next) + '/')
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.isolation-test'))).toBeNull()
  await page.goto(base + '/')
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('retained-role')
})
test('mobile layout and keyboard menu remain usable without a role prefix', async ({
  page,
}, info) => {
  const { role } = identity(info.project.name)
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  if (role !== 'consumer') {
    const toggle = page.getByRole('button', { name: '展开管理菜单' })
    await toggle.click()
    const dialog = page.getByRole('dialog', { name: '管理导航' })
    await expect(dialog).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(toggle).toBeFocused()
    await toggle.click()
    await dialog
      .getByRole('link', { name: role === 'merchant' ? '商品管理' : '商品审核', exact: true })
      .click()
    await expect(page).toHaveURL(new RegExp(role === 'merchant' ? '/products$' : '/product-audit$'))
    await expect(dialog).toHaveCount(0)
  } else {
    await page.goto('/products/100')
    await expect(page.locator('h1')).toBeVisible()
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
test('independent login retains this role and returns to its site root', async ({ page }, info) => {
  const { role, key } = identity(info.project.name)
  await page.goto('/login')
  await page
    .getByLabel(role === 'consumer' ? '手机号' : '登录账号', { exact: true })
    .fill(role === 'consumer' ? '13800000000' : 'preview-staff')
  await page.getByLabel('密码', { exact: true }).fill('Example_123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/:\d+\/$/)
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('prototype-session')
})
