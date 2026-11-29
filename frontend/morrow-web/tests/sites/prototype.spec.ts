import { test, expect } from '@playwright/test'
import { merchantResources, platformResources } from '../../src/portal/schema'
import { consumerPaths } from './paths'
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
test('all business deep links render without developer chrome after refresh', async ({
  page,
}, info) => {
  test.setTimeout(120000)
  const { role, base } = identity(info.project.name),
    errors: string[] = [],
    resourceFailures: string[] = [],
    api: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.on('requestfailed', (request) =>
    resourceFailures.push(`${request.url()}: ${request.failure()?.errorText || 'failed'}`),
  )
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.startsWith('/api/')) api.push(r.url())
  })
  const paths =
    role === 'consumer'
      ? consumerPaths
      : [
          '/',
          '/login',
          ...(role === 'merchant' ? merchantResources : platformResources).map(
            (resource) => '/' + resource.key,
          ),
          ...(role === 'merchant' ? ['/products/new', '/products/1001/edit'] : []),
        ]
  expect(paths).toHaveLength(role === 'consumer' ? 34 : role === 'merchant' ? 18 : 23)
  for (const path of paths) {
    await page.goto(base + path)
    const heading = page.locator('h1,h2').first()
    try {
      await expect(heading, `business deep link ${path}`).toBeVisible()
    } catch {
      throw new Error(
        `business deep link ${path} has no visible heading; url=${page.url()}; pageErrors=${errors.join('; ')}; resourceFailures=${resourceFailures.join('; ')}; body=${(await page.locator('body').innerText()).slice(0, 500)}`,
      )
    }
    await expect(page.locator('.detail-loading,.skeleton-card').first()).toBeHidden()
    await expect(
      page.locator('.prototype-toolbar,.prototype-directory,.admin-directory'),
    ).toHaveCount(0)
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      path,
    ).toBe(true)
  }
  expect(errors).toEqual([])
  expect(api).toEqual([])
})
test('site has no preview tools or directory; business link still opens the mall', async ({
  page,
}, info) => {
  const { role } = identity(info.project.name)
  await page.goto('/prototype')
  await expect(page.getByText('页面不存在', { exact: true }).first()).toBeVisible()
  await page.goto('/')
  await expect(page.getByRole('navigation', { name: '预览角色' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '预览工具' })).toHaveCount(0)
  await expect(page.getByRole('link', { name: '页面目录', exact: true })).toHaveCount(0)
  if (role !== 'consumer') {
    const link = page.getByRole('link', { name: '查看商城', exact: true })
    await expect(link).toHaveAttribute('href', 'http://127.0.0.1:5190/')
    await link.click()
    await expect(page).toHaveURL('http://127.0.0.1:5190/')
    await expect(page.locator('.site-header')).toBeVisible()
  }
})
test('storage stays on its own origin when switching sites', async ({ page }, info) => {
  const { key, index, base } = identity(info.project.name),
    next = (index + 1) % 3
  await page.goto('/')
  await expect(page.locator('.prototype-toolbar,.admin-directory')).toHaveCount(0)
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
test('independent prototype login stays on this role without aggregate member APIs', async ({
  page,
}, info) => {
  const { role, key } = identity(info.project.name)
  const apiCalls: string[] = []
  page.on('request', (request) => {
    if (new URL(request.url()).pathname.startsWith('/api/')) apiCalls.push(request.url())
  })
  await page.goto('/login')
  await page
    .getByLabel(role === 'consumer' ? '手机号' : '登录账号', { exact: true })
    .fill(role === 'consumer' ? '13800000000' : 'preview-staff')
  await page.getByLabel('密码', { exact: true }).fill('Example_123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/:\d+\/$/)
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('prototype-session')
  expect(apiCalls).toEqual([])
})
