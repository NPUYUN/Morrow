import { expect, test, type Page } from '@playwright/test'
import { failure, fixtures, products, success } from './fixtures'

const goods = '/api/mall4cloud_search/ua/search/simple_page'
const stores = '/api/mall4cloud_multishop/ua/shops/page'
test.use({ isMobile: true, hasTouch: true, viewport: { width: 390, height: 844 } })

async function results(page: Page, options: { fail?: boolean; delay?: Promise<void> } = {}) {
  await fixtures(page)
  const calls: URL[] = []
  await page.route(
    (url) => url.pathname === goods || url.pathname === stores,
    async (route) => {
      const url = new URL(route.request().url())
      const pageNum = Number(url.searchParams.get('pageNum'))
      const shops = url.pathname === stores
      const pageSize = shops ? 12 : 10
      expect(url.searchParams.get('pageSize')).toBe(String(pageSize))
      calls.push(url)
      if (pageNum === 2 && calls.length === 2) {
        if (options.fail) return route.fulfill({ json: failure('A00001', '本页暂时不可读取') })
        if (options.delay) await options.delay
      }
      const changed = url.searchParams.get('sort') || url.searchParams.get('keyword') === 'new'
      // The second page repeats the previous page's last item, as with a live re-sort.
      const ids = Array.from({ length: pageSize }, (_, i) =>
        String((changed ? 8000 : 1000) + (pageNum - 1) * pageSize + i - (pageNum > 1 ? 1 : 0)),
      )
      const list = shops
        ? ids.map((shopId) => ({
            shopId,
            shopName: '店铺' + shopId,
            description: '本店商品',
            logoUrl: null,
            businessStatus: 'OPEN',
          }))
        : [{ spus: ids.map((spuId) => ({ ...products[0], spuId, spuName: '商品' + spuId })) }]
      await route.fulfill({
        json: success({ list, total: pageSize * 3, pages: 3, pageNum, pageSize }),
      })
    },
  )
  return calls
}

async function scrollDown(page: Page) {
  await page.evaluate(() =>
    window.scrollTo({ top: document.documentElement.scrollHeight, behavior: 'instant' }),
  )
}

for (const shops of [false, true]) {
  const kind = shops ? 'shops' : 'products'
  const path = shops ? '/search?kind=shops&keyword=old' : '/search?keyword=old&category=4&min=100'
  const selector = shops ? '.shop-result' : '.catalog-results .consumer-product-link'
  const size = shops ? 12 : 10

  for (const width of [390, 768])
    test(kind + ' append one page at a time on ' + width + 'px', async ({ page }) => {
      await page.setViewportSize({ width, height: width === 390 ? 844 : 1024 })
      const calls = await results(page)
      const rows = page.locator(selector)
      await page.goto(path)
      await expect(rows).toHaveCount(size)
      await scrollDown(page)
      await expect(rows).toHaveCount(2 * size - 1)
      await scrollDown(page)
      await expect(rows).toHaveCount(3 * size - 1)
      const urls = await rows.evaluateAll((items) => items.map((item) => item.getAttribute('href')))
      expect(new Set(urls).size).toBe(urls.length)
      await scrollDown(page)
      // Include the scroll-settling interval in this negative assertion.
      await page.waitForTimeout(350)
      expect(calls.map((url) => url.searchParams.get('pageNum'))).toEqual(['1', '2', '3'])
      for (const call of calls) {
        expect(call.searchParams.get('keyword')).toBe('old')
        if (!shops)
          expect(Object.fromEntries(call.searchParams)).toMatchObject({
            categoryId: '4',
            minPrice: '100',
          })
      }
      await expect(page).not.toHaveURL(/page=/)
      await expect(
        page.getByRole('navigation', { name: shops ? '店铺分页' : '商品分页' }),
      ).toContainText('3 / 3')
    })

  test(
    kind + ' keeps previous items after failure and retries only the failed page',
    async ({ page }) => {
      const calls = await results(page, { fail: true })
      const rows = page.locator(selector)
      await page.goto(path)
      await expect(rows).toHaveCount(size)
      await scrollDown(page)
      await expect(page.getByRole('alert')).toContainText('本页暂时不可读取')
      await expect(rows).toHaveCount(size)
      await page.getByRole('button', { name: '重试加载' }).tap()
      await expect(rows).toHaveCount(2 * size - 1)
      expect(calls.map((url) => url.searchParams.get('pageNum'))).toEqual(['1', '2', '2'])
      // An automatic append intentionally leaves the initial page in the address bar.
      // Manual back must still restore that page, even when the router sees the same URL.
      const pager = page.getByRole('navigation', { name: shops ? '店铺分页' : '商品分页' })
      await pager.getByText('上一页', { exact: true }).tap()
      await expect(rows).toHaveCount(size)
      await expect(pager).toContainText('1 / 3')
      await pager.getByText('下一页', { exact: true }).tap()
      await expect(page).toHaveURL(/page=2/)
      await expect(rows).toHaveCount(size)
      await expect(pager).toContainText('2 / 3')
    },
  )

  test(kind + ' ignores a late page when the query changes', async ({ page }) => {
    let release!: () => void
    const delay = new Promise<void>((resolve) => {
      release = resolve
    })
    const calls = await results(page, { delay })
    const rows = page.locator(selector)
    await page.goto(path)
    await expect(rows).toHaveCount(size)
    try {
      await scrollDown(page)
      await expect.poll(() => calls.length).toBe(2)
      await expect(rows).toHaveCount(size)
      if (shops) {
        const search = page.getByRole('combobox', { name: '搜索店铺' })
        await search.fill('new')
        await page.getByRole('button', { name: '搜索', exact: true }).tap()
      } else await page.getByRole('button', { name: '销量', exact: true }).tap()
      await expect(rows.first()).toHaveAttribute('href', /8000$/)
    } finally {
      release()
    }
    await scrollDown(page)
    await expect(rows).toHaveCount(2 * size - 1)
    expect(
      await rows.evaluateAll((items) =>
        items.every((item) => item.getAttribute('href')?.includes('/8')),
      ),
    ).toBe(true)
    expect(calls.map((url) => url.searchParams.get('pageNum'))).toEqual(['1', '2', '1', '2'])
  })
}

test.describe('desktop', () => {
  test.use({ hasTouch: false, isMobile: false, viewport: { width: 1440, height: 900 } })
  test('manual pagination replaces results and changes the URL', async ({ page }) => {
    const calls = await results(page)
    const rows = page.locator('.catalog-results .consumer-product-link')
    await page.goto('/search')
    await expect(rows).toHaveCount(10)
    await scrollDown(page)
    await page.waitForTimeout(350)
    expect(calls).toHaveLength(1)
    await page.getByRole('button', { name: '下一页' }).click()
    await expect(page).toHaveURL(/page=2/)
    await expect(rows.first()).toHaveAttribute('href', '/products/1009')
    await expect(rows).toHaveCount(10)
  })
})
