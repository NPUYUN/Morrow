import { test, expect } from '@playwright/test'
import { failure, fixtures, success } from './fixtures'
import { writeFile } from 'node:fs/promises'

test('search, price filter, pagination and browser back retain URL state', async ({ page }) => {
  await fixtures(page)
  await page.goto('/')
  await page.getByRole('combobox', { name: '搜索商品' }).fill('保温杯')
  await page.getByRole('button', { name: '搜索', exact: true }).click()
  await expect(page).toHaveURL(/keyword=/)
  await page.getByRole('button', { name: '销量', exact: true }).click()
  await expect(page).toHaveURL(/sort=2/)
  await page.getByRole('textbox', { name: '最低价' }).fill('10.01')
  await page.getByRole('textbox', { name: '最高价' }).fill('50')
  const searchRequest = page.waitForRequest((request) => request.url().includes('minPrice=1001'))
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await searchRequest
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page).toHaveURL(/page=2/)
  await page.getByRole('button', { name: '最新', exact: true }).click()
  await expect(page).not.toHaveURL(/page=2/)
  await page.goBack()
  await expect(page).toHaveURL(/page=2/)
  await expect(page.getByRole('textbox', { name: '最低价' })).toHaveValue('10.01')
})

test('SKU choice, login return and add-to-cart preserve intent without automatic purchase', async ({
  page,
}) => {
  const changes = await fixtures(page)
  await page.goto('/products/100')
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('请先选择有库存的商品规格')
  await expect(page.locator('.sku-picker')).toBeFocused()
  await expect(page.getByRole('button', { name: '浅绿色', exact: false })).toBeDisabled()
  await page.getByRole('button', { name: '深蓝色 · 500ml', exact: true }).click()
  await expect(page.locator('.detail-price')).toContainText('¥39.90')
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page).toHaveURL(/login/)
  await page.getByLabel('手机号', { exact: true }).fill('13800138000')
  await page.getByLabel('密码', { exact: true }).fill('Test12345')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/products\/100$/)
  await expect(page.getByRole('button', { name: '深蓝色 · 500ml', exact: true })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  expect(changes).toHaveLength(0)
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page.getByRole('status')).toContainText('已加入购物车')
  expect(changes).toEqual([{ spuId: '100', skuId: '202', count: 1 }])
})

test('cart sends quantity deltas, uses server amount and supports selection and deletion', async ({
  page,
}) => {
  const changes = await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.goto('/cart')
  await expect(page.locator('.cart-total')).toContainText('¥59.80')
  await page.getByRole('button', { name: 'increase number' }).click()
  await expect(page.locator('.cart-total')).toContainText('¥89.70')
  expect(changes[0]).toMatchObject({ count: 1, shopCartItemId: '301' })
  await page.getByRole('checkbox', { name: '全选', exact: true }).uncheck()
  await expect(page.locator('.cart-total')).toContainText('¥0.00')
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '撤销删除' })).toBeVisible()
  await page.getByRole('button', { name: '撤销删除' }).click()
  await expect(page.locator('.cart-row')).toHaveCount(1)
  await expect(
    page.getByRole('checkbox', { name: '选择 轻量保温杯 500ml 随行水杯' }),
  ).not.toBeChecked()
  await expect(changes.at(-1)).toMatchObject({ count: 3, spuId: '100', skuId: '201' })
  await page.getByRole('checkbox', { name: '选择 轻量保温杯 500ml 随行水杯' }).check()
  await page.getByRole('button', { name: '删除所选', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByText('购物车还是空的')).toBeVisible()
})

test('network error can retry and an empty response stays actionable', async ({ page }) => {
  await fixtures(page)
  let failed = true
  await page.route('**/api/**/simple_page*', async (route) => {
    if (failed)
      await route.fulfill({
        status: 503,
        json: failure('SERVICE_UNAVAILABLE', '服务暂不可用', 'UNKNOWN'),
      })
    else
      await route.fulfill({
        status: 200,
        json: success({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 20 }),
      })
  })
  await page.goto('/search')
  await expect(page.getByRole('alert')).toContainText('商品暂时无法加载')
  failed = false
  await page.getByRole('button', { name: '重新加载' }).click()
  await expect(page.getByRole('status')).toContainText('没有找到相关商品')
})

test('expired sessions return to login and do not show a successful cart update', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'expired'))
  await page.route('**/api/**/shop_cart/info', (route) =>
    route.fulfill({ status: 401, json: failure('A00004', '登录已过期，请重新登录。') }),
  )
  await page.goto('/cart')
  await expect(page).toHaveURL(/login\?redirect=/)
  await expect(page.getByRole('alert')).toContainText('登录已过期')
})

test('nested category tree uses first and third level upstream fields', async ({ page }) => {
  await fixtures(page)
  await page.goto('/search')
  const primary = page.waitForRequest((request) => request.url().includes('primaryCategoryId=1'))
  await page.getByRole('button', { name: '家居生活', exact: true }).click()
  await primary
  await page.getByRole('button', { name: '杯具', exact: true }).click()
  await expect(page.getByRole('heading', { name: '选择商品分类' })).toBeVisible()
  const leaf = page.waitForRequest((request) => request.url().includes('categoryId=4'))
  await page.locator('.category-choices').getByRole('button', { name: '保温杯' }).click()
  await leaf
  await expect(page.getByRole('heading', { name: '保温杯', exact: true })).toBeVisible()
})

test('capture desktop and narrow-screen contract states', async ({ page }, testInfo) => {
  await fixtures(page)
  const captures = [
    { route: '/', name: 'catalog-desktop', width: 1366, height: 900 },
    { route: '/search', name: 'catalog-mobile', width: 390, height: 844 },
    { route: '/products/100', name: 'product-desktop', width: 1366, height: 900 },
    { route: '/login', name: 'login-mobile', width: 390, height: 844 },
    { route: '/products/100', name: 'product-mobile', width: 390, height: 844 },
    { route: '/cart', name: 'cart-desktop', width: 1366, height: 900 },
    { route: '/cart', name: 'cart-mobile', width: 390, height: 844 },
  ]
  for (const capture of captures) {
    await page.setViewportSize({ width: capture.width, height: capture.height })
    if (capture.route === '/cart')
      await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
    await page.goto(capture.route)
    await expect(page.getByRole('heading').first()).toBeVisible()
    if (capture.route === '/' || capture.route === '/search')
      await expect(page.locator('.product-card').first()).toBeVisible()
    if (capture.route.startsWith('/products'))
      await page.getByRole('button', { name: '米白色 · 500ml', exact: true }).click()
    await page.screenshot({ path: testInfo.outputPath(`${capture.name}.png`), fullPage: true })
    if (capture.route === '/') {
      const cdp = await page.context().newCDPSession(page)
      await cdp.send('DOM.enable')
      await cdp.send('CSS.enable')
      const document = await cdp.send('DOM.getDocument')
      const evidence: Record<string, unknown> = {}
      for (const selector of ['.brand', '.price', 'h1']) {
        const node = await cdp.send('DOM.querySelector', { nodeId: document.root.nodeId, selector })
        evidence[selector] = await cdp.send('CSS.getPlatformFontsForNode', { nodeId: node.nodeId })
      }
      await writeFile(testInfo.outputPath('rendered-fonts.json'), JSON.stringify(evidence, null, 2))
      await cdp.detach()
    }
  }
  await page.goto('/search')
  await page.getByRole('button', { name: '筛选', exact: true }).click()
  await page.screenshot({ path: testInfo.outputPath('filters-mobile.png'), fullPage: true })
  await page.setViewportSize({ width: 1366, height: 900 })
  await page.goto('/search')
  await page.getByRole('button', { name: '销量', exact: true }).focus()
  await page.screenshot({ path: testInfo.outputPath('focus-desktop.png'), fullPage: false })
  await page.route('**/api/**/simple_page*', (route) =>
    route.fulfill({ status: 503, json: failure('SERVICE_UNAVAILABLE', '服务暂不可用', 'UNKNOWN') }),
  )
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('商品暂时无法加载')
  await page.screenshot({ path: testInfo.outputPath('error-desktop.png'), fullPage: true })
})

for (const width of [360, 390, 430, 1366, 1440, 1920]) {
  test(`catalog and detail fit ${width}px`, async ({ page }) => {
    await fixtures(page)
    await page.setViewportSize({ width, height: width < 760 ? 844 : 900 })
    for (const route of ['/search', '/products/100']) {
      await page.goto(route)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      ).toBeTruthy()
    }
  })
}
