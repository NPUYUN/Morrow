import { test, expect, type Page } from '@playwright/test'
import { fixtures, products, success } from './fixtures'

const categories = Array.from({ length: 16 }, (_, i) => ({
  categoryId: String(10 + i),
  name: '分类' + (10 + i),
  parentId: '0',
  level: 0,
  categories: [],
}))

async function home(page: Page, failSecond = false) {
  await fixtures(page)
  await page.route('**/api/mall4cloud_multishop/ua/storefront/home?**', (route) =>
    route.fulfill({
      json: success({
        configured: true,
        banners: [],
        sections: [
          { sectionId: '50', title: '居家精选', state: 'AVAILABLE', products: [products[19]] },
        ],
        serverTime: '2026-11-29T02:00:00Z',
      }),
    }),
  )
  await page.route('**/api/mall4cloud_product/ua/category/shop_category_list*', (route) =>
    route.fulfill({ json: success(categories) }),
  )
  const calls: string[] = []
  await page.route('**/api/mall4cloud_search/ua/search/simple_page*', (route) => {
    const params = new URL(route.request().url()).searchParams
    const id = params.get('primaryCategoryId') || 'all'
    const pageNum = Number(params.get('pageNum'))
    calls.push([id, pageNum, params.get('pageSize')].join(':'))
    if (failSecond && pageNum === 2) {
      failSecond = false
      return route.fulfill({ status: 503, json: { code: 'A00001', msg: '第二页暂时无法读取' } })
    }
    // The first result of page 2 is a duplicate after a concurrent ranking change.
    const first = id === 'all' ? 3 : 0
    const spus =
      pageNum === 1 ? products.slice(first, first + 10) : products.slice(first + 9, first + 12)
    return route.fulfill({
      json: success(
        id === '24'
          ? { list: [], total: 0, pages: 0, pageNum }
          : { list: [{ spus }], total: 13, pages: 2, pageNum },
      ),
    })
  })
  await page.goto('/')
  await expect(page.locator('.xd-front > .product-grid a[href="/products/119"]')).toBeVisible()
  return calls
}

function bottom(page: Page) {
  return page.evaluate(() =>
    scrollTo({ top: document.documentElement.scrollHeight, behavior: 'instant' }),
  )
}

test.describe('home category feed', () => {
  test.use({ hasTouch: true, isMobile: true })
  for (const width of [320, 390, 768]) {
    test(`appends unique products on scroll, stops at the last page and preserves curation at ${width}px`, async ({
      page,
    }, info) => {
      await page.setViewportSize({
        width,
        height: width === 320 ? 568 : width === 390 ? 844 : 1024,
      })
      const calls = await home(page)
      const feed = page.getByRole('region', { name: '更多好物' })
      const links = feed.locator('.consumer-product-link')
      await expect(links).toHaveCount(10)
      await expect(links.first()).toHaveAttribute('href', '/products/103')
      const nav = feed.getByRole('navigation', { name: '首页商品分类' })
      expect(await nav.evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true)
      const last = nav.getByRole('button', { name: '分类25' })
      await last.evaluate((el) =>
        el.scrollIntoView({ block: 'center', inline: 'end', behavior: 'instant' }),
      )
      await last.tap()
      await expect(last).toHaveAttribute('aria-pressed', 'true')
      await expect(last).toBeInViewport({ ratio: 1 })
      expect(await nav.evaluate((el) => el.scrollLeft)).toBeGreaterThan(0)
      await expect(links.first()).toHaveAttribute('href', '/products/100')
      await expect(links).toHaveCount(10)
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
        true,
      )
      await page.screenshot({ path: info.outputPath('home.png') })
      await bottom(page)
      await expect(links).toHaveCount(12)
      await expect(links.last()).toHaveAttribute('href', '/products/111')
      await expect(feed.getByText('商品已全部加载')).toBeVisible()
      await expect(feed.getByRole('button', { name: '加载更多商品' })).toHaveCount(0)
      await bottom(page)
      await expect(page.locator('.xd-front > .product-grid a[href="/products/119"]')).toBeVisible()
      expect(calls).toEqual(['all:1:10', '25:1:10', '25:2:10'])
      await links.first().tap()
      await expect(page).toHaveURL(/\/products\/100$/)
    })
  }

  test('retries a failed page on demand, then resets to an empty category', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    const calls = await home(page, true)
    const feed = page.getByRole('region', { name: '更多好物' })
    const cards = feed.locator('.consumer-product-card')
    await expect(cards).toHaveCount(10)
    await bottom(page)
    const retry = feed.getByRole('button', { name: '重试加载更多商品' })
    await expect(retry).toBeVisible()
    await expect(cards).toHaveCount(10)
    await bottom(page)
    await page.waitForTimeout(300)
    expect(calls).toEqual(['all:1:10', 'all:2:10'])
    await retry.tap()
    await expect(cards).toHaveCount(12)
    await feed.getByRole('button', { name: '分类24' }).tap()
    await expect(feed.getByText('该分类暂无商品')).toBeVisible()
    await expect(cards).toHaveCount(0)
    expect(calls).toEqual(['all:1:10', 'all:2:10', 'all:2:10', '24:1:10'])
  })
})

test.describe('desktop home', () => {
  test.use({ hasTouch: false, isMobile: false, viewport: { width: 1366, height: 768 } })
  test('keeps the original curated products without a mobile feed request', async ({ page }) => {
    const calls = await home(page)
    await expect(page.getByRole('region', { name: '更多好物' })).toHaveCount(0)
    expect(calls).toEqual([])
  })
})
