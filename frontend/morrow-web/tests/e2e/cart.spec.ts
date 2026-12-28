import { expect, test, type Page } from '@playwright/test'
import { failure, fixtures, success } from './fixtures'

function item(cartItemId: string, count: number, price: number) {
  return {
    cartItemId,
    spuId: `spu-${cartItemId}`,
    skuId: `sku-${cartItemId}`,
    spuName: `合成商品 ${cartItemId}`,
    skuName: '标准规格',
    imgUrl: '',
    count,
    isChecked: 1,
    skuPriceFee: price,
    totalAmount: price * count,
    available: true,
    availableStock: 20,
    unavailableReason: null,
  }
}

async function installCart(
  page: Page,
  options: { lostDeleteResponse?: boolean; delayDelete?: boolean; stockConflict?: boolean } = {},
) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'cart-account-a'))
  let rows = [item('cart-1', 1, 2990), item('cart-2', 2, 1000)]
  let failPostDeleteRead = options.lostDeleteResponse === true
  const deleteBodies: unknown[] = []
  let cartReads = 0
  const changeBodies: Record<string, unknown>[] = []
  let releaseDelete!: () => void
  const deleteGate = new Promise<void>((resolve) => {
    releaseDelete = resolve
  })

  await page.route('**/api/mall4cloud_product/a/shop_cart/info', async (route) => {
    cartReads++
    if (failPostDeleteRead && rows.every((row) => row.cartItemId !== 'cart-1')) {
      failPostDeleteRead = false
      await route.abort('failed')
      return
    }
    await route.fulfill({
      json: success({
        shopCarts: rows.length
          ? [{ shopId: 'shop-a', shopName: '合成店铺', shopCartItem: rows }]
          : [],
        totalMoney: rows.reduce((sum, row) => sum + row.totalAmount, 0),
      }),
    })
  })
  await page.route('**/api/mall4cloud_product/a/shop_cart/delete_item', async (route) => {
    deleteBodies.push(route.request().postDataJSON())
    rows = rows.filter((row) => !route.request().postDataJSON().includes(row.cartItemId))
    if (options.delayDelete) await deleteGate
    if (options.lostDeleteResponse) {
      await route.abort('failed')
      return
    }
    await route.fulfill({ json: success(null) })
  })
  await page.route('**/api/mall4cloud_product/a/shop_cart/change_item', async (route) => {
    const body = route.request().postDataJSON() as Record<string, unknown>
    changeBodies.push(body)
    if (options.stockConflict) {
      await route.fulfill({
        status: 409,
        json: failure('OUT_OF_STOCK', '可售库存不足，请刷新后重新选择数量。'),
      })
      return
    }
    await route.fulfill({ json: success(null) })
  })
  return {
    changeBodies,
    deleteBodies,
    cartReads: () => cartReads,
    releaseDelete,
    remaining: () => rows,
  }
}

test('zero quantity can be cancelled without a write, then confirmed once with server totals refreshed', async ({
  page,
}) => {
  const api = await installCart(page)
  await page.goto('/cart')
  await expect(page.locator('.cart-row')).toHaveCount(2)
  const readsBeforeDelete = api.cartReads()
  const quantity = page.locator('.cart-row').first().locator('.el-input-number input')
  await quantity.fill('0')
  await quantity.press('Tab')
  const dialog = page.getByRole('dialog', { name: '移除商品' })
  await expect(dialog).toBeVisible()
  await page.getByRole('button', { name: '继续保留', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('.cart-row').first().locator('.el-input-number input')).toHaveValue('1')
  expect(api.deleteBodies).toEqual([])

  const restoredEditor = page.locator('.cart-row').first().locator('.el-input-number input')
  await restoredEditor.fill('0')
  await restoredEditor.press('Tab')
  const confirmDialog = page.getByRole('dialog', { name: '移除商品' })
  await expect(confirmDialog).toBeVisible()
  await page.getByRole('button', { name: '确认移除', exact: true }).click()
  await expect(page.locator('.cart-row')).toHaveCount(1)
  await expect(page.locator('.cart-row').first()).toContainText('cart-2')
  await expect(page.locator('.cart-total')).toContainText('¥20.00')
  expect(api.deleteBodies).toEqual([['cart-1']])
  expect(api.remaining().map((row) => row.cartItemId)).toEqual(['cart-2'])
  expect(api.cartReads()).toBe(readsBeforeDelete + 1)
})

test('an unknown zero-delete response blocks another write until a successful cart read', async ({
  page,
}) => {
  const api = await installCart(page, { lostDeleteResponse: true })
  await page.goto('/cart')
  const quantity = page.locator('.cart-row').first().locator('.el-input-number input')
  await quantity.fill('0')
  await quantity.press('Tab')
  await page.getByRole('button', { name: '确认移除', exact: true }).click()
  await expect(page.locator('p.field-error[role="alert"]')).toContainText('删除结果尚未确认')
  await expect(page.getByRole('button', { name: '重新读取购物车' })).toBeEnabled()
  expect(api.deleteBodies).toEqual([['cart-1']])

  await page.getByRole('button', { name: '重新读取购物车' }).click()
  await expect(page.locator('.cart-row')).toHaveCount(1)
  await expect(page.locator('.cart-row').first()).toContainText('cart-2')
  await expect(page.locator('p.field-error[role="alert"]')).toHaveCount(0)
  expect(api.deleteBodies).toEqual([['cart-1']])
})

test('a stock conflict restores the authoritative quantity and never deletes the line', async ({
  page,
}) => {
  const api = await installCart(page, { stockConflict: true })
  await page.goto('/cart')
  await expect(page.locator('.cart-row')).toHaveCount(2)
  const quantity = page.locator('.cart-row').first().locator('.el-input-number input')
  await quantity.fill('5')
  await quantity.press('Tab')
  await expect(page.locator('p.field-error[role="alert"]')).toContainText('可售库存不足')
  await expect(page.locator('.cart-row').first().locator('.el-input-number input')).toHaveValue('1')
  expect(api.changeBodies).toHaveLength(1)
  expect(api.changeBodies[0]).toMatchObject({ shopCartItemId: 'cart-1', count: 4 })
  expect(api.deleteBodies).toEqual([])
})

test('a late delete response cannot read or restore another account cart', async ({ page }) => {
  const api = await installCart(page, { delayDelete: true })
  await page.goto('/cart')
  const quantity = page.locator('.cart-row').first().locator('.el-input-number input')
  await expect(page.locator('.cart-row')).toHaveCount(2)
  const readsBeforeDelete = api.cartReads()
  await quantity.fill('0')
  await quantity.press('Tab')
  await page.getByRole('button', { name: '确认移除', exact: true }).click()
  await expect.poll(() => api.deleteBodies.length).toBe(1)
  await page.evaluate(() => sessionStorage.setItem('morrow.accessToken', 'cart-account-b'))
  api.releaseDelete()
  await expect.poll(() => api.cartReads()).toBe(readsBeforeDelete)
  await expect(page.getByRole('button', { name: '撤销删除' })).toHaveCount(0)
  expect(api.deleteBodies).toEqual([['cart-1']])
})
