import { test, expect } from '@playwright/test'
const image = {
  name: 'product.png',
  mimeType: 'image/png',
  buffer: Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jw1sAAAAASUVORK5CYII=',
    'base64',
  ),
}

test('only paid orders can ship and shipping updates the state once', async ({ page }) => {
  await page.goto('/orders')
  await expect(page.getByRole('button', { name: '发货', exact: true })).toHaveCount(1)
  const completed = page.locator('tbody tr').filter({ hasText: '已完成' })
  await expect(completed.getByRole('button', { name: '发货', exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: '发货', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '确认发货', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('承运商')
  await dialog.getByLabel('承运商').selectOption('圆通速递')
  await dialog.getByLabel('物流单号', { exact: true }).fill('YD202611290001')
  await dialog.getByRole('button', { name: '确认发货', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('button', { name: '发货', exact: true })).toHaveCount(0)
  await expect(completed).toContainText('已完成')
  await page.reload()
  await expect(page.getByRole('button', { name: '发货', exact: true })).toHaveCount(0)
})

test('product rows use catalog prices and toggle sale status visibly', async ({ page }) => {
  await page.goto('/products')
  await expect(page.locator('.resource-product img').first()).toBeVisible()
  const state = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('morrow.prototype.state')!),
  )
  for (const row of state.resources['merchant.products']) {
    const product = state.products.find((p: any) => p.spuId === row.spuId)
    expect(row.price * 100).toBe(product.priceFee)
    expect(row.brand).not.toBe('待填写')
  }
  const row = page.locator('tbody tr').first()
  await row.getByRole('button', { name: '下架', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认下架', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
  await expect(row).toContainText('已下架')
  await row.getByRole('button', { name: '上架', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认上架', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
  await expect(row).toContainText('已上架')
})

test('category validates, saves once, closes and announces the result', async ({ page }) => {
  await page.goto('/categories')
  await page.getByRole('button', { name: '新增', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('请填写名称')
  await dialog.getByLabel(/^名称/).fill('通勤收纳')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('tbody tr').filter({ hasText: '通勤收纳' })).toHaveCount(1)
  await expect(page.locator('.inline-notice')).toContainText('新增成功')
  await page.getByRole('button', { name: '新增', exact: true }).click()
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  await expect(dialog).toBeHidden()
})

test('stock replenishment uses an existing SKU and never changes reservations', async ({
  page,
}) => {
  await page.goto('/inventory')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  const before = await page.evaluate(
    () =>
      JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).resources[
        'merchant.inventory'
      ][0],
  )
  await expect(
    page.locator('tbody tr').first().getByRole('button', { name: '删除', exact: true }),
  ).toHaveCount(0)
  await page.getByRole('button', { name: '补充库存', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('请选择SKU')
  await dialog.getByLabel('商品规格（必填）', { exact: true }).selectOption(String(before.skuId))
  await dialog.getByLabel('补充数量（必填）', { exact: true }).fill('7')
  await dialog.getByLabel('调整原因（必填）', { exact: true }).fill('新批次到货')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  const after = await page.evaluate(
    () =>
      JSON.parse(sessionStorage.getItem('morrow.prototype.state')!).resources[
        'merchant.inventory'
      ][0],
  )
  expect(after.stock).toBe(before.stock + 7)
  expect(after.physicalStock).toBe(before.physicalStock + 7)
  expect(after.reserved).toBe(before.reserved)
  expect(after.version).toBe(before.version + 1)
})

test('bulk sale changes are restricted to selected eligible products', async ({ page }) => {
  await page.goto('/products')
  await page.getByLabel('选择本页商品', { exact: true }).check()
  await expect(page.getByRole('button', { name: /批量下架/ })).toBeDisabled()
  await page.getByLabel('选择本页商品', { exact: true }).uncheck()
  await page.locator('tbody tr').first().getByRole('checkbox').check()
  await page.getByRole('button', { name: /批量下架/ }).click()
  await page.getByRole('dialog').getByRole('button', { name: '下架', exact: true }).click()
  await expect(page.locator('tbody tr').first()).toContainText('已下架')
  await expect(page.locator('.inline-notice')).toContainText('已下架 1 件')
})

test('merchant fixtures keep coupons, stock, ratings and campaigns credible', async ({ page }) => {
  await page.goto('/coupons')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  const { resources } = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('morrow.prototype.state')!),
  )
  for (const coupon of resources['merchant.coupons']) {
    expect(coupon.discount).toBeGreaterThan(0)
    expect(coupon.discount).toBeLessThan(coupon.threshold)
  }
  for (const row of resources['merchant.inventory'])
    expect(row.stock + row.reserved).toBe(row.physicalStock)
  for (const row of resources['merchant.reviews']) {
    expect(row.rating).toBeGreaterThanOrEqual(1)
    expect(row.rating).toBeLessThanOrEqual(5)
  }
  for (const row of resources['merchant.activities']) expect(row.start < row.expiry).toBe(true)
  await expect(page.getByRole('columnheader', { name: '状态', exact: true })).toBeVisible()
  await page.goto('/reviews')
  await expect(page.getByRole('columnheader', { name: '评价内容', exact: true })).toBeVisible()
  await page.goto('/roles')
  await expect(page.getByRole('columnheader', { name: '权限范围', exact: true })).toBeVisible()
})

test('filters, ordering, page size and export describe the current dataset', async ({ page }) => {
  await page.goto('/products')
  await page.getByLabel('状态', { exact: true }).selectOption('已上架')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect(page).toHaveURL(/status=/)
  await expect(page.locator('.applied-filters')).toContainText('已上架')
  await page.getByRole('button', { name: /销售价/ }).click()
  await expect(page).toHaveURL(/sort=price/)
  await expect(page.getByRole('columnheader', { name: /销售价/ })).toHaveAttribute(
    'aria-sort',
    'ascending',
  )
  await page.getByLabel('每页条数', { exact: true }).selectOption('20')
  await expect(page).toHaveURL(/size=20/)
  await expect(page.getByRole('button', { name: '下一页', exact: true })).toHaveCount(0)
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出当前页', exact: true }).click()
  expect((await downloaded).suggestedFilename()).toMatch(/第1页.csv$/)
})

test('aftersale actions follow audit and receipt stages', async ({ page }) => {
  await page.goto('/aftersales')
  await expect(page.getByRole('button', { name: '审核', exact: true })).toHaveCount(1)
  await expect(page.getByRole('button', { name: '验收', exact: true })).toHaveCount(1)
  await page.getByRole('button', { name: '审核', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('审核结果').selectOption('已通过')
  await dialog.getByRole('button', { name: '确认审核', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('tbody tr').first()).toContainText('待寄回')
  await page.getByRole('button', { name: '验收', exact: true }).click()
  await dialog.getByLabel('审核结果').selectOption('通过')
  await dialog.getByRole('button', { name: '确认验收', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('tbody tr').nth(2)).toContainText('退款中')
})

test('publishing validates the image and preserves a review-ready draft', async ({ page }) => {
  await page.goto('/products/new')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('请填写商品名称')
  await page.getByLabel('商品名称', { exact: true }).fill('通勤耳机测试商品')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('商品主图')
  await page
    .locator('input[type=file]')
    .setInputFiles({ name: 'invalid.txt', mimeType: 'text/plain', buffer: Buffer.from('invalid') })
  await expect(page.getByRole('alert')).toContainText('PNG')
  await page.locator('input[type=file]').setInputFiles(image)
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await expect(page).toHaveURL(/\/products$/)
  await expect(page.locator('tbody tr').first()).toContainText('通勤耳机测试商品')
  await expect(page.locator('tbody tr').first()).toContainText('待审核')
  await expect(page.locator('.inline-notice')).toContainText('商品已提交审核')
})

test('phone cards keep statuses, operations and permission navigation reachable', async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 })
  for (const path of ['/', '/products', '/orders', '/aftersales', '/roles']) {
    await page.goto(path)
    await expect(page.locator('tbody tr').first()).toBeVisible()
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      path,
    ).toBe(true)
    if (path !== '/')
      await expect(
        page.locator('.row-actions').first().getByRole('button', { name: '查看', exact: true }),
      ).toBeVisible()
  }
  await page.getByRole('button', { name: '展开管理菜单', exact: true }).click()
  await expect(page.getByRole('link', { name: '员工管理', exact: true })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: '展开管理菜单', exact: true })).toBeFocused()
})
