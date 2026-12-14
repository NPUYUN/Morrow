import { test, expect } from '@playwright/test'

test('direct checkout creates persistent orders without changing cart and payment stays scoped', async ({
  page,
}) => {
  await page.goto('/products/100')
  await page.getByRole('button', { name: '标准款', exact: true }).click()
  const original = await page.evaluate(
    () => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).cart,
  )
  await page.getByRole('button', { name: '立即购买', exact: true }).click()
  await expect(page).toHaveURL(/checkout\?source=buy-now/)
  await expect(page.locator('.trade-item')).toHaveCount(1)
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page).toHaveURL(/payment\//)
  const firstGroup = new URL(page.url()).pathname.split('/').at(-1)!
  const firstOrder = await page.locator('.payment-summary a').getAttribute('href')
  await expect(page.locator('.payment-summary')).toContainText('无线头戴式耳机')
  expect(
    await page.evaluate(() => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).cart),
  ).toEqual(original)
  await page.goto('/products/101')
  await page.getByRole('button', { name: '标准款', exact: true }).click()
  await page.getByRole('button', { name: '立即购买', exact: true }).click()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page).toHaveURL(/payment\//)
  await page.getByRole('button', { name: '模拟完成支付', exact: true }).click()
  await expect(page.getByRole('status')).toContainText('支付成功')
  const state = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('morrow.prototype.state')!),
  )
  expect(state.groups[firstGroup].status).toBe('PENDING')
  expect(state.orders.find((o: any) => o.paymentGroupId === firstGroup).status).toBe(1)
  expect(state.orders.filter((o: any) => o.status === 2)).toHaveLength(2)
  await page.goto(firstOrder!)
  await expect(page.getByRole('heading', { name: '待付款', exact: true })).toBeVisible()
  await expect(page.locator('.trade-item')).toContainText('无线头戴式耳机')
  await page.reload()
  await expect(page.getByRole('heading', { name: '待付款', exact: true })).toBeVisible()
  await page.goto('/orders?status=1')
  await expect(page.locator('main')).toContainText(firstOrder!.split('/').at(-1)!)
})

test('cart submission creates one order per shop and consumes only checked rows', async ({
  page,
}) => {
  await page.goto('/cart')
  await page.locator('.cart-row').last().locator('input[type=checkbox]').uncheck()
  await expect(page.locator('.cart-row').last().locator('input[type=checkbox]')).not.toBeChecked()
  await page.goto('/checkout')
  await expect(page.locator('.checkout-total .fee-total')).toBeVisible()
  const before = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('morrow.prototype.state')!),
  )
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page).toHaveURL(/payment\//)
  const after = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('morrow.prototype.state')!),
  )
  const group = after.groups[new URL(page.url()).pathname.split('/').at(-1)!]
  expect(group.orderIds).toHaveLength(2)
  expect(after.orders.length).toBe(before.orders.length + 2)
  expect(after.cart).toEqual(before.cart.filter((row: any) => !row.isChecked))
  await page.reload()
  await expect(page.locator('.payment-summary a')).toHaveCount(2)
})

test('single removal can be undone with quantity and selection preserved', async ({ page }) => {
  await page.goto('/cart')
  await expect(page.locator('.cart-row').first()).toBeVisible()
  const before = await page.evaluate(
    () => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).cart,
  )
  await page.locator('.cart-row').first().getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '撤销删除' })).toBeVisible()
  await page.getByRole('button', { name: '撤销删除' }).click()
  await expect(page.locator('.cart-row')).toHaveCount(before.length)
  const after = await page.evaluate(
    () => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).cart,
  )
  expect(after.map((r: any) => [r.skuId, r.count, r.isChecked]).sort()).toEqual(
    before.map((r: any) => [r.skuId, r.count, r.isChecked]).sort(),
  )
})

test('search supports keyboard history and clearing saved terms', async ({ page }) => {
  await page.goto('/')
  const input = page.getByRole('combobox', { name: '搜索商品' })
  await input.fill('耳机')
  await input.press('Enter')
  await expect(page).toHaveURL(/keyword=/)
  await page.goto('/')
  await input.click()
  await input.press('ArrowDown')
  await expect(input).toHaveAttribute('aria-activedescendant', 'search-option-0')
  await input.press('Enter')
  await expect(page).toHaveURL(/keyword=%E8%80%B3%E6%9C%BA/)
  await page.goto('/')
  await input.click()
  await page.getByRole('button', { name: '清空记录', exact: true }).click()
  expect(
    await page.evaluate(() => JSON.parse(localStorage.getItem('morrow.search.history')!)),
  ).toEqual([])
})

test('missing order is actionable and expired coupons are collapsed', async ({ page }) => {
  await page.goto('/orders/999999999999999999')
  await expect(page.getByRole('heading', { name: '没有找到这笔订单' })).toBeVisible()
  await page.goto('/coupons')
  await expect(page.getByRole('heading', { name: '周末礼遇券' })).toBeHidden()
  await page.getByText('已结束的优惠券', { exact: true }).click()
  await expect(page.getByRole('heading', { name: '周末礼遇券' })).toBeVisible()
})

for (const width of [320, 390, 1440]) {
  test(`consumer purchase surfaces fit ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 })
    for (const path of [
      '/products/100',
      '/cart',
      '/checkout',
      '/payment/G901',
      '/categories',
      '/coupons',
    ]) {
      await page.goto(path)
      await expect(page.locator('main h1')).toBeVisible()
      await expect(page.locator('.detail-loading')).toBeHidden()
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        path,
      ).toBe(true)
    }
    if (width < 760) {
      await page.locator('.mobile-account summary').click()
      await expect(page.locator('.mobile-account nav')).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(page.locator('.mobile-account nav')).toBeHidden()
      await expect(page.locator('.mobile-account summary')).toBeFocused()
    }
  })
}
