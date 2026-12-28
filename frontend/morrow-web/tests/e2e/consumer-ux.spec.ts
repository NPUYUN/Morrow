import { expect, test } from '@playwright/test'
import { detail, failure, fixtures, products, success } from './fixtures'

test('home shows waiting states and uses curated products instead of search seed data', async ({
  page,
}) => {
  await fixtures(page)
  let release = () => {}
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let searchRequests = 0
  await page.route('**/api/mall4cloud_search/ua/search/simple_page?**', async (route) => {
    searchRequests++
    await route.fulfill({
      json: success({ list: [{ spus: [{ ...products[0], spuName: 'Java数据库基础课程' }] }] }),
    })
  })
  await page.route('**/api/mall4cloud_multishop/ua/storefront/home?**', async (route) => {
    await pending
    await route.fulfill({
      json: success({
        configured: true,
        banners: [],
        sections: [
          { sectionId: '1', title: '本周精选', state: 'AVAILABLE', products: [products[0]] },
        ],
      }),
    })
  })
  try {
    await page.goto('/', { waitUntil: 'domcontentloaded' })
    await expect(page.getByRole('status', { name: '正在加载商品' })).toBeVisible()
    await expect(page.locator('.consumer-product-card')).toHaveCount(0)
    await expect(page.locator('.home-quick-photo')).toHaveCount(2)
  } finally {
    release()
  }
  await expect(page.locator('.consumer-product-card')).toHaveCount(1)
  await expect(page.getByText('Java数据库基础课程')).toHaveCount(0)
  expect(searchRequests).toBe(0)
})

test('direct purchase keeps a site-scoped string-ID intention through login without submitting', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/products/100')
  await page.getByRole('button', { name: '米白色 · 500ml', exact: true }).click()
  const increase = page.getByRole('button', { name: 'increase number' })
  await increase.click()
  await increase.click()
  await expect(page.getByRole('spinbutton', { name: '数量' })).toHaveValue('3')
  await page.getByRole('button', { name: '立即购买', exact: true }).click()
  await expect(page).toHaveURL(/login\?redirect=/)
  expect(
    await page.evaluate(() =>
      JSON.parse(sessionStorage.getItem('morrow.checkout.buyNow') || 'null'),
    ),
  ).toEqual({ spuId: '100', skuId: '201', count: 3 })
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
})

test('cart badge uses real quantity, refreshes after add, and does not show a stale count on failure', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.goto('/products/100')
  await page.getByRole('button', { name: '米白色 · 500ml', exact: true }).click()
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page.getByRole('link', { name: '购物车，3件商品' })).toBeVisible()
  await expect(page.locator('.added-confirmation')).toContainText('米白色 · 500ml · 1 件')

  await page.route('**/api/mall4cloud_product/a/shop_cart/info', (route) =>
    route.fulfill({
      status: 503,
      json: { code: 'SERVICE_UNAVAILABLE', msg: '购物车不可用', data: null },
    }),
  )
  await page.getByRole('link', { name: '购物车，3件商品' }).click()
  await expect(page.getByRole('heading', { name: '购物车暂时无法加载' })).toBeVisible()
  await expect(page.getByRole('link', { name: '购物车，3件商品' })).toHaveCount(0)
})

test('search history supports boundary keys and Escape preserves the typed query', async ({
  page,
}) => {
  await fixtures(page)
  await page.route('**/api/mall4cloud_multishop/ua/app/hot_search/list*', (route) =>
    route.fulfill({
      status: 200,
      json: success([{ content: '耳机' }, { content: '保温杯' }]),
    }),
  )
  await page.goto('/')
  const search = page.getByRole('combobox', { name: '搜索商品' })
  await search.click()
  await expect(page.locator('.search-suggestions li')).toHaveCount(2)
  await search.press('ArrowUp')
  await expect(search).toHaveAttribute('aria-activedescendant', 'search-option-1')
  await search.press('ArrowDown')
  await expect(search).toHaveAttribute('aria-activedescendant', 'search-option-0')
  await search.press('Enter')
  await page.goto('/')
  await search.fill('保温杯')
  await search.click()
  await search.press('ArrowUp')
  await expect(search).toHaveAttribute('aria-activedescendant', 'search-option-0')
  await search.press('Escape')
  await expect(page.locator('.search-suggestions')).toBeHidden()
  await expect(search).toHaveValue('保温杯')
  await search.press('ArrowDown')
  await expect(search).toHaveAttribute('aria-activedescendant', 'search-option-0')
})

test('undo reports an inventory conflict and refreshes the authoritative empty cart', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  await page.route('**/api/mall4cloud_product/a/shop_cart/change_item', (route) =>
    route.fulfill({
      status: 409,
      json: failure('STOCK_NOT_ENOUGH', '恢复失败：当前可售库存不足。'),
    }),
  )
  await page.goto('/cart')
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('button', { name: '撤销删除' }).click()
  await expect(page.getByRole('alert')).toContainText('当前可售库存不足')
  await expect(page.getByText('购物车还是空的，请核对服务端购物车状态。')).toBeVisible()
  await expect(page.locator('.cart-row')).toHaveCount(0)
})

test('an undo response cannot continue into another account cart', async ({ page }) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'consumer-a'))
  let restoreStarted = false
  let releaseRestore!: () => void
  let otherAccountCartReads = 0
  let checkWrites = 0
  await page.route('**/api/mall4cloud_product/a/shop_cart/change_item', async (route) => {
    restoreStarted = true
    await new Promise<void>((resolve) => {
      releaseRestore = resolve
    })
    await route.fulfill({ status: 200, json: success(null) })
  })
  await page.route('**/api/mall4cloud_product/a/shop_cart/info', async (route) => {
    if (route.request().headers().authorization !== 'consumer-b') return route.fallback()
    otherAccountCartReads++
    await route.fulfill({
      status: 200,
      json: success({
        shopCarts: [
          {
            shopId: '1',
            shopName: '账号乙购物车',
            shopCartItem: [{ cartItemId: '902', skuId: '201', count: 1, isChecked: 0 }],
          },
        ],
        totalMoney: 0,
      }),
    })
  })
  await page.route('**/api/mall4cloud_product/a/shop_cart/check_items', async (route) => {
    checkWrites++
    await route.fulfill({ status: 200, json: success(null) })
  })
  await page.goto('/cart')
  await page.getByRole('button', { name: '删除', exact: true }).click()
  const undo = page.getByRole('button', { name: '撤销删除', exact: true })
  await undo.click()
  await expect.poll(() => restoreStarted).toBe(true)
  await page.evaluate(() => sessionStorage.setItem('morrow.accessToken', 'consumer-b'))
  releaseRestore()
  await expect(undo).toBeEnabled()
  expect(otherAccountCartReads).toBe(0)
  expect(checkWrites).toBe(0)
})

test('401 clears only consumer recovery and token state, then safely redirects', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => {
    sessionStorage.setItem('morrow.accessToken', 'expired-consumer')
    sessionStorage.setItem('morrow.merchant.accessToken', 'merchant-session')
    sessionStorage.setItem('morrow.checkout.pendingSubmission', 'consumer-recovery')
  })
  await page.route('**/api/mall4cloud_product/a/shop_cart/info', (route) =>
    route.fulfill({
      status: 401,
      json: failure('A00004', '登录已过期，请重新登录。'),
    }),
  )
  await page.goto('/cart')
  await expect(page).toHaveURL(/login\?redirect=/)
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.accessToken'))).toBeNull()
  expect(
    await page.evaluate(() => sessionStorage.getItem('morrow.checkout.pendingSubmission')),
  ).toBeNull()
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.merchant.accessToken'))).toBe(
    'merchant-session',
  )
  await expect(page.getByRole('link', { name: '购物车，2件商品' })).toHaveCount(0)
})

test('logout clears consumer badge and recovery without changing other site sessions', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => {
    sessionStorage.setItem('morrow.accessToken', 'consumer-session')
    sessionStorage.setItem('morrow.merchant.accessToken', 'merchant-session')
    sessionStorage.setItem('morrow.platform.accessToken', 'platform-session')
    sessionStorage.setItem('morrow.checkout.pendingSubmission', 'consumer-recovery')
  })
  await page.goto('/')
  await expect(page.getByRole('link', { name: '购物车，2件商品' })).toBeVisible()
  await page.getByRole('button', { name: '退出登录', exact: true }).first().click()
  await expect(page.locator('.cart-link')).toHaveAttribute('aria-label', '购物车')
  const tokens = await page.evaluate(() => ({
    consumer: sessionStorage.getItem('morrow.accessToken'),
    merchant: sessionStorage.getItem('morrow.merchant.accessToken'),
    platform: sessionStorage.getItem('morrow.platform.accessToken'),
    recovery: sessionStorage.getItem('morrow.checkout.pendingSubmission'),
  }))
  expect(tokens).toEqual({
    consumer: null,
    merchant: 'merchant-session',
    platform: 'platform-session',
    recovery: null,
  })
})

for (const width of [320, 390, 1440]) {
  test(`consumer purchase screens have no horizontal overflow at ${width}px`, async ({ page }) => {
    await fixtures(page)
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/products/100')
    await expect(page.getByRole('heading', { level: 1, name: detail.name })).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    if (width < 760) {
      await page.goto('/search')
      const account = page.getByRole('navigation', { name: '手机导航' }).getByRole('link', {
        name: '我的',
      })
      await expect(account).toBeVisible()
      await account.focus()
      await page.keyboard.press('Enter')
      await expect(page).toHaveURL(/\/login\?redirect=.*account/)
    }
  })
}

test('a lost add-to-cart response requires reading the cart before another increment', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  let writes = 0
  await page.route('**/api/mall4cloud_product/a/shop_cart/change_item', async (route) => {
    writes++
    await route.abort('failed')
  })
  await page.goto('/products/100')
  await page.getByRole('button', { name: '米白色 · 500ml', exact: true }).click()
  await page.getByRole('button', { name: '加入购物车', exact: true }).click()
  await expect(page.getByRole('alert').filter({ hasText: '加购结果暂未确认' })).toBeVisible()
  await expect(page.getByRole('button', { name: '加入购物车', exact: true })).toBeDisabled()
  await page.reload()
  await expect(page.getByRole('button', { name: '加入购物车', exact: true })).toBeDisabled()
  await page.getByRole('link', { name: '查看购物车确认数量', exact: true }).click()
  await expect(page.getByRole('heading', { name: '购物车', exact: true })).toBeVisible()
  await expect
    .poll(() => page.evaluate(() => sessionStorage.getItem('morrow.pendingCartUnknown')))
    .toBeNull()
  expect(writes).toBe(1)
})
