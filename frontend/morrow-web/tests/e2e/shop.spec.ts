import { test, expect } from '@playwright/test'
import { success, fixtures } from './fixtures'
import { resolve } from 'node:path'
import { writeFile } from 'node:fs/promises'

test('search, price filter, pagination and browser back retain URL state', async ({ page }) => {
  await fixtures(page)
  await page.addInitScript(() =>
    localStorage.setItem('morrow.search.history', JSON.stringify(['保温杯', '保温壶'])),
  )
  await page.goto('/')
  const searchInput = page.getByRole('combobox', { name: '搜索商品' })
  await searchInput.fill('保温')
  const options = page.locator('#search-suggestions').getByRole('option')
  await expect(options).toHaveCount(2)
  await searchInput.press('ArrowUp')
  await expect(searchInput).toHaveAttribute('aria-activedescendant', 'search-option-1')
  await searchInput.press('Escape')
  await expect(searchInput).toHaveValue('保温')
  await expect(page.getByRole('listbox', { name: '搜索建议' })).toBeHidden()
  await page.getByRole('combobox', { name: '搜索商品' }).fill('保温杯')
  await page.getByRole('button', { name: '搜索', exact: true }).click()
  await expect(page).toHaveURL(/keyword=/)
  await page.getByRole('button', { name: '销量', exact: true }).click()
  await expect(page).toHaveURL(/sort=3/)
  await page.getByRole('textbox', { name: '最低价' }).fill('10.01')
  await page.getByRole('textbox', { name: '最高价' }).fill('50')
  await page.getByLabel('品牌', { exact: true }).fill('Morrow')
  await page.getByLabel('颜色', { exact: true }).fill('蓝色')
  await page.getByLabel('产地', { exact: true }).fill('陕西')
  await page.getByLabel('上市起始日期').fill('2026-01-01')
  await page.getByLabel('上市结束日期').fill('2026-12-31')
  const searchRequest = page.waitForRequest((request) => request.url().includes('minPrice=1001'))
  await page.getByRole('button', { name: '确定', exact: true }).click()
  const searchParams = new URL((await searchRequest).url()).searchParams
  expect(Object.fromEntries(searchParams)).toMatchObject({
    keyword: '保温杯',
    minPrice: '1001',
    maxPrice: '5000',
    brandName: 'Morrow',
    color: '蓝色',
    originPlace: '陕西',
    launchedFrom: '2026-01-01',
    launchedTo: '2026-12-31',
  })
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page).toHaveURL(/page=2/)
  await page.getByRole('button', { name: '最新', exact: true }).click()
  await expect(page).not.toHaveURL(/page=2/)
  await page.goBack()
  await expect(page).toHaveURL(/page=2/)
  await expect(page.getByRole('textbox', { name: '最低价' })).toHaveValue('10.01')
  await expect(page.getByLabel('产地', { exact: true })).toHaveValue('陕西')
})

test('catalog regression: default page size and page metadata agree', async ({ page }) => {
  await fixtures(page)
  const firstRequest = page.waitForRequest((request) => request.url().includes('/simple_page'))
  await page.goto('/search')
  const first = new URL((await firstRequest).url()).searchParams
  expect(first.get('pageNum')).toBe('1')
  expect(first.get('pageSize')).toBe('10')
  await expect(page.locator('.consumer-product-card')).toHaveCount(10)
  await expect(page.getByRole('navigation', { name: '商品分页' })).toContainText('1 / 4')

  const secondRequest = page.waitForRequest((request) => {
    const url = new URL(request.url())
    return url.pathname.endsWith('/simple_page') && url.searchParams.get('pageNum') === '2'
  })
  await page
    .getByRole('navigation', { name: '商品分页' })
    .getByRole('button', { name: '下一页' })
    .click()
  const second = new URL((await secondRequest).url()).searchParams
  expect(Object.fromEntries(second)).toMatchObject({ pageNum: '2', pageSize: '10' })
  await expect(page.locator('.consumer-product-card')).toHaveCount(10)
  await expect(page.getByRole('navigation', { name: '商品分页' })).toContainText('2 / 4')
})

test('catalog regression: sales toggles ascending and descending and page retains sort', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/search')
  const requests: string[] = []
  page.on('request', (request) => {
    const url = new URL(request.url())
    if (url.pathname.endsWith('/simple_page') && url.searchParams.has('sort'))
      requests.push(url.searchParams.get('sort') || '')
  })
  const sales = page.getByRole('button', { name: '销量', exact: true })
  for (const expected of ['3', '2', '3']) {
    const request = page.waitForRequest((item) => {
      const url = new URL(item.url())
      return url.pathname.endsWith('/simple_page') && url.searchParams.get('sort') === expected
    })
    await sales.click()
    await request
  }
  expect(requests).toEqual(['3', '2', '3'])
  await expect(sales).toHaveAttribute('aria-pressed', 'true')

  const nextPage = page.waitForRequest((item) => {
    const url = new URL(item.url())
    return url.pathname.endsWith('/simple_page') && url.searchParams.get('pageNum') === '2'
  })
  await page
    .getByRole('navigation', { name: '商品分页' })
    .getByRole('button', { name: '下一页' })
    .click()
  const pageRequest = new URL((await nextPage).url()).searchParams
  expect(pageRequest.get('sort')).toBe('3')

  for (const expected of ['5', '4']) {
    const request = page.waitForRequest((item) => {
      const url = new URL(item.url())
      return url.pathname.endsWith('/simple_page') && url.searchParams.get('sort') === expected
    })
    await page.getByLabel('价格排序').selectOption(expected)
    await request
  }
  await expect(page.getByLabel('价格排序')).toHaveValue('4')
})

test('catalog regression: layout switch preserves search state and fits narrow screens', async ({
  page,
}) => {
  await fixtures(page)
  for (const width of [320, 390, 1366]) {
    await page.setViewportSize({ width, height: width < 760 ? 844 : 900 })
    await page.goto(
      '/search?keyword=%E4%BF%9D%E6%B8%A9%E6%9D%AF&brandName=Morrow&originPlace=%E9%99%95%E8%A5%BF&launchedFrom=2026-01-01&launchedTo=2026-12-31&sort=3&page=2',
    )
    await expect(page.getByLabel('列表视图')).toBeVisible()
    await page.getByLabel('列表视图').click()
    await expect(page.getByLabel('列表视图')).toHaveAttribute('aria-pressed', 'true')
    await expect(page.locator('.catalog-list .consumer-product-card').first()).toBeVisible()
    await expect(page.locator('.catalog-list .consumer-product-card .price').first()).toBeVisible()
    await expect(page.locator('.catalog-list .consumer-card-favorite').first()).toBeVisible()
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
    ).toBeTruthy()

    const request = page.waitForRequest((item) => {
      const url = new URL(item.url())
      return url.pathname.endsWith('/simple_page') && url.searchParams.get('pageNum') === '1'
    })
    await page.getByLabel('卡片视图').click()
    await expect(page.getByLabel('卡片视图')).toHaveAttribute('aria-pressed', 'true')
    await page.getByRole('button', { name: '销量', exact: true }).click()
    const search = new URL((await request).url()).searchParams
    expect(search.get('keyword')).toBe('保温杯')
    expect(search.get('brandName')).toBe('Morrow')
    expect(search.get('originPlace')).toBe('陕西')
    expect(search.get('launchedFrom')).toBe('2026-01-01')
    expect(search.get('launchedTo')).toBe('2026-12-31')
    expect(search.get('sort')).toBe('2')
  }
})

test('catalog regression: combined facets reject reversed dates and clear together', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/search?keyword=%E4%BF%9D%E6%B8%A9%E6%9D%AF')
  await page.getByLabel('品牌', { exact: true }).fill('Morrow')
  await page.getByLabel('颜色', { exact: true }).fill('蓝色')
  await page.getByLabel('产地', { exact: true }).fill('陕西')
  await page.getByLabel('上市起始日期').fill('2026-01-01')
  await page.getByLabel('上市结束日期').fill('2026-12-31')
  const filteredRequest = page.waitForRequest((request) => {
    const url = new URL(request.url())
    return url.pathname.endsWith('/simple_page') && url.searchParams.get('brandName') === 'Morrow'
  })
  await page.getByRole('button', { name: '确定', exact: true }).click()
  const params = new URL((await filteredRequest).url()).searchParams
  expect(Object.fromEntries(params)).toMatchObject({
    brandName: 'Morrow',
    color: '蓝色',
    originPlace: '陕西',
    launchedFrom: '2026-01-01',
    launchedTo: '2026-12-31',
  })

  await page.getByLabel('上市起始日期').fill('2026-12-31')
  await page.getByLabel('上市结束日期').fill('2026-01-01')
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('上市结束日期不能早于开始日期')
  await expect(page).toHaveURL(/launchedFrom=2026-01-01/)

  const clearedRequest = page.waitForRequest((request) => request.url().includes('/simple_page'))
  await page.getByRole('button', { name: '清除筛选' }).click()
  const cleared = new URL((await clearedRequest).url()).searchParams
  for (const key of ['brandName', 'color', 'originPlace', 'launchedFrom', 'launchedTo'])
    expect(cleared.has(key)).toBe(false)
})

test('SKU choice, login return and add-to-cart preserve intent without automatic purchase', async ({
  page,
}) => {
  const changes = await fixtures(page)
  await page.goto('/products/100')
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page.getByRole('alert').filter({ hasText: '请先选择商品规格' })).toBeVisible()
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
  await expect(page.getByText('购物车还是空的')).toBeVisible()
})

test('network error can retry and an empty response stays actionable', async ({ page }) => {
  await fixtures(page)
  let failed = true
  await page.route('**/api/**/simple_page*', async (route) => {
    if (failed) await route.fulfill({ status: 503, body: '' })
    else await route.fulfill({ json: success({ list: [], total: 0, pages: 0 }) })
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
    route.fulfill({ json: { code: 'A00004', msg: 'unauthorized' } }),
  )
  await page.goto('/cart')
  await expect(page).toHaveURL(/login\?redirect=/)
  await expect(page.getByRole('alert')).toContainText('登录已过期')
})

test('nested category tree uses all three upstream fields and keeps products visible', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/search')
  const primary = page.waitForRequest((request) => request.url().includes('primaryCategoryId=1'))
  await page.getByRole('button', { name: '家居生活', exact: true }).click()
  await primary
  const secondary = page.waitForRequest((request) =>
    request.url().includes('secondaryCategoryId=3'),
  )
  await page.getByRole('button', { name: '杯具', exact: true }).click()
  await secondary
  await expect(page.locator('.consumer-product-card').first()).toBeVisible()
  const leaf = page.waitForRequest((request) => request.url().includes('categoryId=4'))
  await page.getByRole('button', { name: '保温杯', exact: true }).click()
  await leaf
  await expect(page.getByRole('heading', { name: '保温杯', exact: true })).toBeVisible()
})

test('capture desktop and narrow-screen contract states', async ({ page }) => {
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
      await expect(page.locator('.consumer-product-card').first()).toBeVisible()
    if (capture.route === '/') {
      await expect(page.getByText('首页推荐暂时无法加载')).toHaveCount(0)
      const floor = page
        .locator('.cx-floor')
        .filter({ has: page.getByRole('heading', { name: '家居生活' }) })
      await expect(floor.locator('.consumer-product-card')).toHaveCount(5)
    }
    if (capture.route.startsWith('/products')) {
      const sku = { name: '米白色 · 500ml', exact: true }
      if (capture.width < 760) {
        await page.getByRole('button', { name: /请选择规格/ }).click()
        const picker = page.getByRole('dialog', { name: '选择规格' })
        await picker.getByRole('button', sku).click()
        await picker.getByRole('button', { name: '确定', exact: true }).click()
      } else {
        await page.getByRole('button', sku).click()
      }
    }
    await page.screenshot({
      path: resolve('test-results/visual/e2e', `${capture.name}.png`),
      fullPage: true,
    })
    if (capture.route === '/') {
      const cdp = await page.context().newCDPSession(page)
      await cdp.send('DOM.enable')
      await cdp.send('CSS.enable')
      const document = await cdp.send('DOM.getDocument')
      const evidence: Record<string, unknown> = {}
      for (const selector of ['.brand span', '.consumer-product-card .price', 'main :is(h1, h2)']) {
        await expect(page.locator(selector).first()).toBeVisible()
        const node = await cdp.send('DOM.querySelector', { nodeId: document.root.nodeId, selector })
        evidence[selector] = await cdp.send('CSS.getPlatformFontsForNode', { nodeId: node.nodeId })
      }
      await writeFile(
        resolve('test-results/visual/rendered-fonts.json'),
        JSON.stringify(evidence, null, 2),
      )
      await cdp.detach()
    }
  }
  await page.goto('/search')
  await page.getByRole('button', { name: '商品筛选', exact: true }).click()
  await page.screenshot({
    path: resolve('test-results/visual/e2e/filters-mobile.png'),
    fullPage: true,
  })
  await page.setViewportSize({ width: 1366, height: 900 })
  await page.goto('/search')
  await page.getByRole('button', { name: '销量', exact: true }).focus()
  await page.screenshot({
    path: resolve('test-results/visual/e2e/focus-desktop.png'),
    fullPage: false,
  })
  await page.route('**/api/**/simple_page*', (route) => route.fulfill({ status: 503, body: '' }))
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('商品暂时无法加载')
  await page.screenshot({
    path: resolve('test-results/visual/e2e/error-desktop.png'),
    fullPage: true,
  })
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
