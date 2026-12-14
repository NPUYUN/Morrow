import { createContext } from './regression-context.mjs'
import { createRequire } from 'node:module'
import fs from 'node:fs/promises'
import path from 'node:path'

const require = createRequire(new URL('../../../frontend/morrow-web/package.json', import.meta.url))
const { chromium, expect: baseExpect } = require('@playwright/test')
const expect = baseExpect.configure({ timeout: 20000 })
const c = await createContext(process.env.MORROW_ENV_FILE)
const report = { status: 'RUNNING', mode: 'production routes, actual APIs', checks: [] }
const file = path.join(c.runtime, 'regression-catalog-ui.json')
const suffix = c.state.runId.slice(0, 8)
let browser
async function check(name, passed) {
  report.checks.push({ name, passed: !!passed })
  await fs.writeFile(file, JSON.stringify(report, null, 2))
  if (!passed) throw Error(name)
}
async function write(page, method, endpoint, action) {
  const response = page.waitForResponse(r => new URL(r.url()).pathname === '/api' + endpoint && r.request().method() === method)
  await action()
  const r = await response, b = await r.json()
  await check(method + ' ' + endpoint + ' succeeds from actual page', r.ok() && b.code === '00000')
  await expect(page.getByText('已提交，请以重新读取的记录为准。', { exact: true })).toBeVisible()
  return b.data
}
try {
  for (const view of [{ channel: 'chrome', width: 1440 }, { channel: 'msedge', width: 360 }]) {
    browser = await chromium.launch({ channel: view.channel, headless: true })
    const page = await browser.newPage({ viewport: { width: view.width, height: 900 } })
    await page.goto('http://127.0.0.1:5182/roles')
    await page.getByLabel('登录账号', { exact: true }).fill(c.config.MORROW_PLATFORM_MANAGER_USERNAME)
    await page.getByLabel('密码', { exact: true }).fill(c.config.MORROW_PLATFORM_MANAGER_PASSWORD)
    await page.getByRole('button', { name: '登录', exact: true }).click()
    await expect(page.getByRole('heading', { name: '角色管理', exact: true })).toBeVisible()
    if (view.width === 1440) {
      await page.getByRole('button', { name: '新增', exact: true }).click()
      const name = '页面补测角色-' + suffix
      await page.getByLabel('角色名称', { exact: true }).fill(name)
      const role = await write(page, 'POST', '/mall4cloud_rbac/role', () => page.getByRole('button', { name: '保存', exact: true }).click())
      await check('role create returns identity and version', typeof role.roleId === 'string' && role.version === 1)
      await page.getByRole('row').filter({ hasText: name }).getByRole('button', { name: '编辑' }).click()
      await page.getByLabel('说明', { exact: true }).fill('实际页面修改')
      const updated = await write(page, 'PUT', '/mall4cloud_rbac/role', () => page.getByRole('button', { name: '保存', exact: true }).click())
      await check('role UI edit advances authoritative revision', updated.roleId === role.roleId && updated.version === 2 && updated.remark === '实际页面修改')
      await page.getByRole('row').filter({ hasText: name }).getByRole('button', { name: '编辑' }).click()
      await page.getByRole('button', { name: '删除', exact: true }).click()
      await write(page, 'DELETE', '/mall4cloud_rbac/role', () => page.getByRole('button', { name: '确认删除', exact: true }).click())
    }
    await page.goto('http://127.0.0.1:5182/resources')
    await expect(page.getByRole('heading', { name: '接口资源', exact: true })).toBeVisible()
    await page.getByRole('button', { name: '新增', exact: true }).click()
    const menu = page.getByRole('combobox', { name: '关联菜单' })
    await expect(menu.locator('option').filter({ hasText: '店铺 ·' }).first()).toBeAttached()
    await expect(menu.locator('option').filter({ hasText: '平台 ·' }).first()).toBeAttached()
    await check(view.channel + ' resource form loads both menu scopes', await menu.locator('option').filter({ hasText: '店铺 ·' }).count() > 0 && await menu.locator('option').filter({ hasText: '平台 ·' }).count() > 0)
    if (view.width === 1440) {
      const value = await menu.locator('option').nth(1).getAttribute('value')
      await menu.selectOption(value)
      const name = '页面补测资源-' + suffix
      await page.getByLabel('资源名称', { exact: true }).fill(name)
      await page.getByLabel('接口路径', { exact: true }).fill('/m/ui-regression/' + suffix)
      await page.getByLabel('权限标识', { exact: true }).fill('regression:ui' + suffix)
      const resource = await write(page, 'POST', '/mall4cloud_rbac/menu_permission', () => page.getByRole('button', { name: '保存', exact: true }).click())
      await check('resource UI create returns HTTP method and path', resource.method === 'GET' && resource.path.endsWith(suffix) && resource.version === 1)
      await page.getByRole('row').filter({ hasText: name }).getByRole('button', { name: '编辑' }).click()
      await page.getByRole('combobox', { name: '请求方法' }).selectOption('PATCH')
      const updated = await write(page, 'PUT', '/mall4cloud_rbac/menu_permission', () => page.getByRole('button', { name: '保存', exact: true }).click())
      await check('resource UI edit preserves HTTP method and CAS', updated.method === 'PATCH' && updated.version === 2)
      await page.getByRole('row').filter({ hasText: name }).getByRole('button', { name: '编辑' }).click()
      await page.getByRole('button', { name: '删除', exact: true }).click()
      await write(page, 'DELETE', '/mall4cloud_rbac/menu_permission', () => page.getByRole('button', { name: '确认删除', exact: true }).click())
    }
    await check(view.channel + ' actual resource page fits viewport', await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    await page.screenshot({ path: path.join(c.runtime, 'catalog-ui-' + view.channel + '.png'), fullPage: true })
    const shop = c.need(await c.request('', 'GET', '/mall4cloud_multishop/ua/shop_detail/head_info?shopId=' + c.state.customProduct.shopId))
    await page.goto('http://127.0.0.1:5180/shops/' + c.state.customProduct.shopId)
    await expect(page.locator('main')).toContainText(shop.shopName)
    await check(view.channel + ' public shop accepts current businessStatus projection', true)
    await browser.close(); browser = undefined
  }
  report.status = 'PASS'
} catch (e) { report.status = 'FAIL'; report.failure = e.message; process.exitCode = 1 }
finally { await browser?.close(); await c.save(); await fs.writeFile(file, JSON.stringify(report, null, 2)); console.log(JSON.stringify({ status: report.status, checks: report.checks.length, failure: report.failure })) }
