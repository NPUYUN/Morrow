import { test, expect } from '@playwright/test'

for (const width of [320, 390, 768, 1024, 1440]) {
  test(`updated page families fit ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 })
    const errors: string[] = []
    page.on('pageerror', (error) => errors.push(error.message))
    for (const path of [
      '/',
      '/products/100',
      '/cart',
      '/checkout',
      '/account',
      '/merchant',
      '/platform/applications',
      '/login',
    ]) {
      await page.goto(path)
      await expect(page.locator('main').getByRole('heading').first()).toBeVisible()
      await expect(page.locator('.detail-loading,.skeleton-card').first()).toBeHidden()
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        path,
      ).toBe(true)
    }
    expect(errors).toEqual([])
  })
}

test('mobile navigation reveals its final destination and preview tools close with Escape', async ({
  page,
}) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.setViewportSize({ width: 320, height: 844 })
  await page.goto('/')
  const nav = page.getByRole('navigation', { name: '商城导航' })
  const forward = nav.getByRole('button', { name: '向后查看更多导航' })
  await expect(forward).toBeVisible()
  await forward.click()
  await expect(forward).toBeDisabled()
  await expect
    .poll(() =>
      nav.getByRole('link', { name: '我的收藏' }).evaluate((element) => {
        const box = element.getBoundingClientRect(),
          clip = element.parentElement!.getBoundingClientRect()
        return box.left >= clip.left - 1 && box.right <= clip.right + 1
      }),
    )
    .toBe(true)
  await nav.getByRole('link', { name: '我的收藏' }).click()
  await expect(page).toHaveURL(/account\/favorites$/)
  const tools = page.getByRole('button', { name: '预览工具', exact: true })
  await tools.click()
  await expect(page.getByLabel('预览数据状态')).toBeVisible()
  await page.getByLabel('预览数据状态').focus()
  await page.keyboard.press('Escape')
  await expect(tools).toHaveAttribute('aria-expanded', 'false')
  await expect(tools).toBeFocused()
})

test('dashboard totals respond to an actual review decision', async ({ page }) => {
  await page.goto('/platform')
  const queue = page.locator('.work-queues a').filter({ hasText: '待审核店铺' })
  await expect(queue.locator('strong')).not.toHaveText('—')
  const before = Number(await queue.locator('strong').innerText())
  expect(before).toBeGreaterThan(0)
  await queue.click()
  await page.getByRole('button', { name: '审核', exact: true }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('审核结果').selectOption('已通过')
  await dialog.getByRole('button', { name: '确认审核' }).click()
  await expect(dialog).toBeHidden()
  await page.goto('/platform')
  await expect(queue.locator('strong')).toHaveText(String(before - 1))
})

test('quantity controls remain legible, reduced motion is respected and selected addresses have a mark', async ({
  page,
}) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/products/100')
  await page.getByRole('button', { name: '标准款', exact: true }).click()
  const plus = page.getByRole('button', { name: 'increase number' })
  const contrast = await plus.evaluate((element) => {
    const style = getComputedStyle(element)
    const luminance = (color: string) => {
      const channels = (color.match(/\d+(\.\d+)?/g) || [])
        .slice(0, 3)
        .map(Number)
        .map((v) => {
          const c = v / 255
          return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
        })
      return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722
    }
    const a = luminance(style.color),
      b = luminance(style.backgroundColor)
    return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
  })
  expect(contrast).toBeGreaterThanOrEqual(4.5)
  await plus.click()
  await expect(page.getByRole('spinbutton', { name: '数量', exact: true })).toHaveValue('2')
  await expect(page.getByRole('button', { name: '加入购物车', exact: true })).toBeEnabled()
  expect(
    await page
      .locator('.button.primary')
      .evaluate((element) => getComputedStyle(element).transitionDuration),
  ).toBe('0s')
  await page.goto('/checkout')
  await expect(page.locator('.address-list label.selected .address-selected')).toBeVisible()
  await expect(page.locator('.shop-message').first()).not.toHaveAttribute('open', '')
  await page.locator('.shop-message summary').first().click()
  await expect(page.locator('.shop-message input').first()).toBeVisible()
})
