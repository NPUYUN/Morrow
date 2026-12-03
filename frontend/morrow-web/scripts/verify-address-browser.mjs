import { chromium, expect } from '@playwright/test'

const report = { result: 'RUNNING', checks: [], fixtureOnly: true, realGateway: true }
let browser,
  phase = 'preflight'
const check = (name, value) => {
  report.checks.push({ name, passed: Boolean(value) })
  if (!value) throw new Error('Check failed')
}
try {
  if (
    !/^199000000[89]\d$/.test(process.env.MORROW_ADDRESS_UI_PHONE || '') ||
    !process.env.MORROW_ADDRESS_UI_PASSWORD
  )
    throw new Error('Isolated fixture credentials required')
  browser = await chromium.launch({
    executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
  })
  const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } })
  phase = 'login'
  await page.goto('http://127.0.0.1:5180/login?redirect=/account/addresses')
  await page.getByLabel('手机号', { exact: true }).fill(process.env.MORROW_ADDRESS_UI_PHONE)
  await page.getByLabel('密码', { exact: true }).fill(process.env.MORROW_ADDRESS_UI_PASSWORD)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '收货地址', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
  const originalDefault = await page
    .locator('article.public-address')
    .filter({ has: page.getByText('默认地址', { exact: true }) })
    .getAttribute('data-address-id')
  const before = await page.locator('article.public-address').count()
  check('fixture has one free address slot', before === 9 && Boolean(originalDefault))
  phase = 'create'
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  await page.getByLabel('收货人', { exact: true }).fill('浏览器合成收件人')
  await page.getByLabel('手机号', { exact: true }).fill(process.env.MORROW_ADDRESS_UI_PHONE)
  await page.getByLabel('省份', { exact: true }).selectOption('61')
  await page.getByLabel('城市', { exact: true }).selectOption('6101')
  await page.getByLabel('区县', { exact: true }).selectOption('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('浏览器合成地址一号楼')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  const added = page
    .locator('article.public-address')
    .filter({ has: page.getByRole('heading', { name: '浏览器合成收件人', exact: true }) })
  await expect(added).toBeVisible()
  check(
    'real create appears in refreshed list',
    (await page.locator('article.public-address').count()) === before + 1,
  )
  phase = 'update'
  await added.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('浏览器合成地址二号楼')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(added).toContainText('浏览器合成地址二号楼')
  check('real edit persisted', true)
  phase = 'default'
  await added.getByRole('button', { name: '设为默认', exact: true }).click()
  await expect(added.getByText('默认地址', { exact: true })).toBeVisible()
  const old = page.locator(`article[data-address-id="${originalDefault}"]`)
  await old.getByRole('button', { name: '设为默认', exact: true }).click()
  await expect(old.getByText('默认地址', { exact: true })).toBeVisible()
  check('default switch and restoration use refreshed versions', true)
  phase = 'delete'
  await added.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()
  await expect(added).toHaveCount(0)
  check(
    'real delete restored fixture address count',
    (await page.locator('article.public-address').count()) === before,
  )
  check(
    'exactly one default remains',
    (await page.locator('article.public-address .order-state').count()) === 1,
  )
  report.result = 'PASS'
} catch (error) {
  report.result = 'FAILED'
  report.phase = phase
  report.failure = error?.name || 'Error'
  process.exitCode = 1
} finally {
  await browser?.close()
}
// No credentials, tokens, raw browser errors or addresses are written to this report.
console.log(JSON.stringify(report))
