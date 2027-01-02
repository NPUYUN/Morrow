import { test, expect } from '@playwright/test'
import { fixtures, success } from '../e2e/fixtures'

test('search suggestions fit the reduced viewport and work by tapping', async ({ page }) => {
  await fixtures(page)
  await page.route('**/ua/app/hot_search/list*', (route) =>
    route.fulfill({
      json: success(
        ['耳机', '音箱', '蓝牙', '手表', '办公用品', '家具', '手机', '电脑'].map((content) => ({
          content,
        })),
      ),
    }),
  )
  await page.goto('/search')
  const search = page.locator('#site-search')
  await expect(search).toHaveCSS('font-size', '16px')
  const nav = page.getByRole('navigation', { name: '手机导航' })
  await expect(nav.getByRole('link')).toHaveCount(4)
  await expect(nav.getByRole('link', { name: '购物车' })).toBeInViewport()
  await search.tap()
  const list = page.locator('.search-suggestions')
  await expect(list).toBeVisible()
  await page.setViewportSize({ width: 390, height: 340 })
  await expect
    .poll(() => list.evaluate((el) => el.getBoundingClientRect().bottom))
    .toBeLessThanOrEqual(340)
  await list.getByRole('button', { name: '耳机' }).tap()
  await expect(page).toHaveURL((u) => u.searchParams.get('keyword') === '耳机')
  await expect(list).toBeHidden()
  await expect(search).not.toBeFocused()
  await page.setViewportSize({ width: 390, height: 844 })
  await nav.getByRole('link', { name: '我的' }).tap()
  await expect(page).toHaveURL((u) => u.pathname === '/login')
})

test('login fields remain readable when switching between landscape and tablet', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/login')
  for (const [width, height] of [
    [844, 390],
    [768, 1024],
    [1024, 768],
  ]) {
    await page.setViewportSize({ width, height })
    for (const type of ['tel', 'password'])
      await expect(page.locator('input[type=' + type + ']')).toHaveCSS('font-size', '16px')
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
      width,
    )
  }
})

test('legacy bundle boots and loads a lazy route without modern browser globals', async ({
  page,
}) => {
  const errors: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  await fixtures(page)
  await page.addInitScript(() => {
    for (const key of ['ResizeObserver', 'AbortController', 'BigInt'])
      Reflect.deleteProperty(window, key)
  })
  // Exercise the production nomodule scripts in isolation. This is not an OS emulator.
  await page.route('**/search', async (route) => {
    const response = await route.fetch()
    const original = await response.text()
    expect(original).toContain('vite-legacy-entry')
    await route.fulfill({
      response,
      body: original
        .replace(/<script type="module"[^>]*>[\s\S]*?<\/script>/g, '')
        .replace(/<script nomodule/g, '<script'),
    })
  })
  await page.goto('/search')
  await expect(page.locator('main a[href^="/products/"]').first()).toBeVisible()
  expect(await page.evaluate(() => typeof AbortController)).toBe('function')
  expect(errors).toEqual([])
})
