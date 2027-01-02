import { test, expect, type Page, type Locator } from '@playwright/test'
import { detail, fixtures, products, success } from './fixtures'

const sizes = [
  { width: 320, height: 568 },
  { width: 390, height: 844 },
  { width: 768, height: 1024 },
  { width: 844, height: 390 },
]
const photo = (n: number) => '/test-images/' + n + '.svg'
const shop = {
  shopId: '77',
  shopStatus: 1,
  shopName: '西安居家生活用品旗舰店',
  shopLogo: photo(20),
  intro: '居家生活用品和厨房好物',
}
const goods = products.map((p, i) => ({ ...p, shopId: shop.shopId, mainImgUrl: photo(i + 1) }))
const section = {
  sectionId: '10',
  title: '居家精选',
  state: 'AVAILABLE',
  products: goods.slice(0, 6),
}

async function catalog(page: Page) {
  await fixtures(page)
  await page.route('**/api/mall4cloud_multishop/ua/coupons/available*', (route) =>
    route.fulfill({ json: success({ list: [], pages: 0, total: 0, pageNum: 1, pageSize: 12 }) }),
  )
  await page.route('**/test-images/*.svg', (route) =>
    route.fulfill({
      contentType: 'image/svg+xml',
      body:
        '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="400"><rect width="400" height="400" fill="#f4e4d5"/><text x="100" y="200" font-size="45">' +
        new URL(route.request().url()).pathname.split('/').pop() +
        '</text></svg>',
    }),
  )
  await page.route('**/api/mall4cloud_multishop/ua/shops/page?**', (route) =>
    route.fulfill({
      json: success({
        list: [{ ...shop, logoUrl: shop.shopLogo }],
        total: 1,
        pageNum: 1,
        pageSize: 12,
        pages: 1,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_multishop/ua/storefront/home?**', (route) =>
    route.fulfill({
      json: success({
        configured: true,
        serverTime: '2026-11-29T02:00:00Z',
        banners: [0, 1, 2].map((i) => ({
          position: 'HERO',
          imgUrl: photo(i + 1),
          title: goods[i].spuName,
          linkType: i === 0 ? 'CATEGORY' : 'SPU',
          linkValue: i === 0 ? '1' : goods[i].spuId,
        })),
        sections: [section],
      }),
    }),
  )
  await page.route('**/api/mall4cloud_product/ua/category/shop_category_list*', (route) =>
    route.fulfill({
      json: success(
        ['家居生活', '数码配件'].map((name, i) => ({
          name,
          categoryId: String(i + 1),
          level: 0,
          parentId: '0',
          categories: [
            {
              name: i ? '手机周边' : '厨房用具',
              level: 1,
              categoryId: String(i + 3),
              parentId: String(i + 1),
              categories: (i
                ? ['手机壳', '蓝牙耳机', '充电器']
                : ['保温杯', '随行水杯', '烧水壶']
              ).map((label, j) => ({
                name: label,
                categoryId: String(10 + i * 3 + j),
                parentId: String(i + 3),
                level: 2,
                imgUrl: photo(j + 1),
              })),
            },
          ],
        })),
      ),
    }),
  )
  await page.route('**/api/mall4cloud_search/ua/search/simple_page*', (route) => {
    const params = new URL(route.request().url()).searchParams
    const size = Number(params.get('pageSize')),
      start = (Number(params.get('pageNum')) - 1) * size
    return route.fulfill({
      json: success({
        list: [{ spus: goods.slice(start, start + size) }],
        total: goods.length,
        pages: Math.ceil(goods.length / size),
      }),
    })
  })
  await page.route('**/api/mall4cloud_multishop/ua/shop_detail/head_info*', (route) =>
    route.fulfill({ json: success(shop) }),
  )
  await page.route('**/api/mall4cloud_product/ua/spu/prod_info*', (route) => {
    const spuId = new URL(route.request().url()).searchParams.get('spuId')
    const p = goods.find((p) => p.spuId === spuId)!
    return route.fulfill({
      json: success({
        ...detail,
        spuId,
        name: p.spuName,
        primaryCategoryId: '1',
        categoryId: '10',
        shopId: shop.shopId,
        shopName: shop.shopName,
        mainImgUrl: p.mainImgUrl,
        imgUrls: goods
          .slice(0, 8)
          .map((row) => row.mainImgUrl)
          .join(','),
      }),
    })
  })
}

async function layout(page: Page, label: string) {
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
    label,
  ).toBeLessThanOrEqual(page.viewportSize()!.width)
}

async function decoded(image: Locator) {
  await image.scrollIntoViewIfNeeded()
  await expect
    .poll(() => image.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0))
    .toBe(true)
}

async function swipe(page: Page, locator: Locator, left = true) {
  await locator.evaluate((element) =>
    element.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }),
  )
  const bounds = await locator.boundingBox()
  if (!bounds) throw new Error('Missing swipe target')
  const x = bounds.x + bounds.width / 2,
    y = bounds.y + bounds.height / 2
  const dx = Math.min(65, bounds.width * 0.38) * (left ? 1 : -1)
  const session = await page.context().newCDPSession(page)
  try {
    await session.send('Input.dispatchTouchEvent', {
      type: 'touchStart',
      touchPoints: [{ x: x + dx, y }],
    })
    // Decelerate before lifting the finger. A fling can consume the next tap in Chromium.
    for (let step = 1; step <= 18; step++) {
      const t = 1 - Math.pow(1 - step / 18, 3)
      await session.send('Input.dispatchTouchEvent', {
        type: 'touchMove',
        touchPoints: [{ x: x + dx * (1 - 2 * t), y }],
      })
      await page.evaluate(
        () => new Promise<void>((resolve) => requestAnimationFrame(() => resolve())),
      )
    }
    await session.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
  } finally {
    await session.detach()
  }
}

test.use({ hasTouch: true, isMobile: true, contextOptions: { reducedMotion: 'reduce' } })
for (const viewport of sizes)
  test.describe(viewport.width + 'px', () => {
    test.use({ viewport })
    test.beforeEach(async ({ page }) => {
      await catalog(page)
    })
    test('home and products', { tag: '@cdp' }, async ({ page }) => {
      await page.goto('/')
      await decoded(page.locator('.xd-ad img'))
      await layout(page, 'home')
      await expect(page.locator('.xd-arrow.next')).toHaveCSS('opacity', '1')
      await expect(page.locator('.xd-arrow.next')).toHaveCSS('height', '44px')
      await page.locator('.xd-tabs button').last().tap()
      await expect(page.locator('.xd-tabs button').last()).toHaveAttribute('aria-pressed', 'true')
      await page.locator('.xd-tabs button').first().tap()
      await swipe(page, page.locator('.xd-ad'))
      await expect(page.locator('.xd-ad a')).toHaveCount(1)
      await expect(page.locator('.xd-ad a')).toHaveAttribute('href', '/products/101')
      await page.getByRole('button', { name: '第1张' }).tap()
      await expect(page.getByRole('button', { name: '第1张' })).toHaveAttribute(
        'aria-pressed',
        'true',
      )
      await expect(page.locator('.xd-ad a')).toHaveCount(1)
      await expect(page.locator('.xd-ad a')).toHaveAttribute('href', '/?category=1')
      await page.locator('.xd-arrow.next').tap()
      await expect(page.locator('.xd-ad a')).toHaveCount(1)
      await expect(page.locator('.xd-ad a')).toHaveAttribute('href', '/products/101')
      await page.locator('.xd-ad a').tap()
      await expect(page.locator('.purchase-panel h1')).toHaveText(goods[1].spuName)
      await layout(page, 'product')
      const strip = page.locator('.thumbnails')
      await swipe(page, strip)
      await expect.poll(() => strip.evaluate((node) => node.scrollLeft)).toBeGreaterThan(0)
      await expect(page.locator('.view-large img')).toHaveAttribute('src', photo(2))
      await page.locator('.thumbnails button').last().tap()
      await expect(page.locator('.view-large img')).toHaveAttribute('src', photo(8))
      await decoded(page.locator('.view-large img'))
      await page.locator('.view-large').tap()
      await expect(page.locator('.photo-dialog')).toBeVisible()
      await layout(page, 'viewer')
      await swipe(page, page.locator('.photo-dialog .product-image'))
      await expect(page.locator('.photo-dialog img')).toHaveAttribute('src', photo(2))
      await page.getByRole('button', { name: '关闭大图' }).tap()
      await expect.poll(() => strip.evaluate((node) => node.scrollLeft)).toBeLessThan(1)
      await swipe(page, page.locator('.view-large'), false)
      await expect(page.locator('.view-large img')).toHaveAttribute('src', photo(8))
      if (viewport.width <= 760) {
        await page.getByRole('button', { name: '立即购买' }).tap()
        const dialog = page.getByRole('dialog', { name: '选择规格' })
        await expect(dialog).toBeVisible()
        await expect(page.getByRole('button', { name: '确定', exact: true })).toBeDisabled()
        await page.getByRole('button', { name: '关闭规格' }).tap()
        await page.getByRole('button', { name: '加入购物车' }).tap()
        await expect(dialog).toBeVisible()
        await layout(page, 'spec')
      }
      await expect(page.getByRole('button', { name: /浅绿色/ })).toBeDisabled()
      await page.getByRole('button', { name: '深蓝色 · 500ml' }).tap()
      const panel =
        viewport.width <= 760 ? page.locator('.xd-dialog') : page.locator('.purchase-panel')
      const amount = panel.locator('.quantity-row:visible input')
      await expect(amount).toHaveCSS('font-size', '16px')
      const increment = panel.locator('.quantity-row:visible .el-input-number__increase')
      await expect(increment).toHaveCSS('width', '44px')
      await increment.tap()
      await expect(amount).toHaveValue('2')
      if (viewport.width <= 760) await page.getByRole('button', { name: '确定', exact: true }).tap()
      await expect(page.locator('.detail-price strong')).toContainText('39.90')
      await expect(page.locator('.cx-related a[href="/products/101"]')).toHaveCount(0)
      await page.locator('.cx-related .consumer-product-link').first().tap()
      await expect(page).toHaveURL(/products\/100$/)
      await expect(page.locator('.purchase-panel h1')).toHaveText(goods[0].spuName)
      await expect(page.locator('.cx-related .consumer-product-link')).toHaveCount(5)
    })
    test('category banner, department selection, price filter and list navigation', async ({
      page,
    }) => {
      await page.goto('/')
      await page.locator('.xd-ad a').tap()
      await expect(page).toHaveURL(/\?category=1$/)
      await expect(page.locator('.catalog-results .consumer-product-card')).toHaveCount(10)
      await page.goto('/categories')
      await expect(page.locator('.category-directory-group')).toBeVisible()
      await layout(page, 'directory')
      const departments = page.getByRole('navigation', { name: '快速定位' })
      await departments.getByRole('button', { name: '数码配件' }).tap()
      await expect(page.locator('.category-directory-group')).toContainText('蓝牙耳机')
      await departments.getByRole('button', { name: '家居生活' }).tap()
      const leaf = page
        .locator('.category-directory-group nav')
        .getByRole('link', { name: '保温杯' })
      await decoded(leaf.locator('img'))
      await leaf.tap()
      await expect(page).toHaveURL(/category=10/)
      await expect(page.locator('.catalog-results .consumer-product-card')).toHaveCount(10)
      await layout(page, 'results')
      if (await page.locator('.filter-toggle').isVisible())
        await page.locator('.filter-toggle').tap()
      await page.getByLabel('最低价').fill('10.50')
      await layout(page, 'filters')
      await expect(page.getByLabel('最低价')).toHaveCSS('font-size', '16px')
      await expect(page.getByLabel('产地', { exact: true })).toHaveCSS('font-size', '16px')
      const filtered = page.waitForRequest(
        (request) => new URL(request.url()).searchParams.get('minPrice') === '1050',
      )
      await page.getByRole('button', { name: '确定', exact: true }).tap()
      expect(new URL((await filtered).url()).searchParams.get('categoryId')).toBe('10')
      await page.getByRole('button', { name: '销量', exact: true }).tap()
      await expect(page).toHaveURL(/sort=3/)
      await page.getByRole('button', { name: '列表视图' }).tap()
      await expect(page.locator('.catalog-list .consumer-product-card')).toHaveCount(10)
      await page.getByRole('button', { name: '下一页' }).tap()
      await expect(page).toHaveURL(/page=2/)
      await layout(page, 'list')
    })
    test('shop search leads to scoped store products', async ({ page }) => {
      await page.goto('/search')
      await expect(page.locator('.catalog-results .consumer-product-card')).toHaveCount(10)
      const search = page.getByRole('combobox', { name: '搜索商品' })
      await search.tap()
      await search.fill('西安')
      await expect(search).toHaveValue('西安')
      await page.getByRole('button', { name: '搜索', exact: true }).tap()
      await expect(page).toHaveURL(/keyword=/)
      await page
        .getByRole('navigation', { name: '搜索范围' })
        .getByRole('link', { name: '店铺' })
        .tap()
      await page.locator('.shop-result').tap()
      await expect(page).toHaveURL(/shops\/77$/)
      await expect(page.getByRole('heading', { name: shop.shopName })).toBeVisible()
      await layout(page, 'shop')
      await page.getByLabel('搜索本店商品').fill('水杯')
      await expect(page.getByLabel('搜索本店商品')).toHaveCSS('font-size', '16px')
      const scoped = page.waitForRequest(
        (request) => new URL(request.url()).searchParams.get('keyword') === '水杯',
      )
      await page.getByRole('button', { name: '搜索本店', exact: true }).tap()
      expect(new URL((await scoped).url()).searchParams.get('shopId')).toBe('77')
      await expect(page).toHaveURL(/keyword=/)
      await expect(page.getByRole('heading', { name: '店内搜索结果' })).toBeVisible()
      await layout(page, 'shopresults')
      await page.locator('.consumer-product-link').first().tap()
      await expect(page).toHaveURL(/products\/100$/)
      await expect(page.locator('.purchase-panel h1')).toHaveText(goods[0].spuName)
      await expect(page.locator('.cx-related .consumer-product-link')).toHaveCount(5)
    })
  })
