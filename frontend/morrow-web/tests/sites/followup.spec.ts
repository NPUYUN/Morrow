import { test, expect } from '@playwright/test'
const readState = (page: any) =>
  page.evaluate(() => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!))
test('paid new order opens a refundable aftersale without any document reload', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  await page.goto('/products/100')
  await page.evaluate(() => {
    ;(window as any).__sameDocument = crypto.randomUUID()
  })
  const documentId = await page.evaluate(() => (window as any).__sameDocument)
  await page.getByRole('button', { name: '标准款', exact: true }).click()
  await page.getByRole('button', { name: '立即购买', exact: true }).click()
  await page.getByRole('button', { name: '提交订单', exact: true }).click()
  await expect(page).toHaveURL(/payment\//)
  await page.getByRole('button', { name: '模拟完成支付', exact: true }).click()
  await expect(page.getByRole('status')).toContainText('支付成功')
  const href = await page.locator('.payment-summary a').first().getAttribute('href')
  await page.locator('.payment-summary a').first().click()
  await page.getByRole('link', { name: '申请售后', exact: true }).first().click()
  expect(await page.evaluate(() => (window as any).__sameDocument)).toBe(documentId)
  const state = await readState(page),
    id = href!.split('/').at(-1),
    order = state.orders.find((o: any) => o.orderId === id)
  expect(order.version).toBeGreaterThan(0)
  expect(order.orderItems[0].refundableQuantity).toBe(1)
  await expect(page.getByLabel('退款金额（元）')).toHaveValue(
    String(order.orderItems[0].paidGoodsFee / 100),
  )
  await page.getByLabel('申请原因').selectOption('商品质量问题')
  await page.getByRole('button', { name: '提交售后申请', exact: true }).click()
  await expect(page).toHaveURL(/\/aftersales$/)
  expect((await readState(page)).aftersales[0].orderId).toBe(id)
})
test('append only edits meaningful fields and completed append has no entry or form', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  await page.goto('/account/reviews')
  const href = await page.getByRole('link', { name: '追加评价', exact: true }).getAttribute('href')
  await page.getByRole('link', { name: '追加评价', exact: true }).click()
  await expect(page.getByRole('heading', { name: '追加评价', exact: true })).toBeVisible()
  await expect(page.locator('.rating-picker')).toHaveCount(0)
  await expect(page.getByRole('checkbox', { name: '匿名评价' })).toHaveCount(0)
  await page.getByLabel('评价内容').fill('追加使用感受，体验稳定')
  await page.getByRole('button', { name: '提交评价', exact: true }).click()
  await expect(page).toHaveURL(/account\/reviews$/)
  await expect(page.getByText('追加评价：追加使用感受，体验稳定')).toBeVisible()
  await expect(page.getByRole('link', { name: '追加评价', exact: true })).toHaveCount(0)
  await page.goto(href!)
  await expect(page.getByText('该评价不能再次追加', { exact: true })).toBeVisible()
  await expect(page.locator('form.service-form')).toHaveCount(0)
})
test('pending reviews enumerate eligible lines and deep link to the remaining item', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  await page.goto('/account/reviews')
  await expect(page.locator('.review-pending')).toBeVisible()
  await page.evaluate(() => {
    const s = JSON.parse(sessionStorage.getItem('morrow.prototype.state')!)
    const order = s.orders.find((o: any) => o.orderId === '904')
    order.orderItems[0].reviewable = false
    order.orderItems.push({
      ...order.orderItems[0],
      orderItemId: '499',
      spuName: '尚未评价的第二件商品',
      reviewable: true,
    })
    sessionStorage.setItem('morrow.prototype.state', JSON.stringify(s))
  })
  await page.reload()
  await expect(page.locator('.review-pending')).toHaveCount(1)
  await expect(page.locator('.review-pending')).toContainText('尚未评价的第二件商品')
  await expect(page.getByRole('link', { name: '去评价', exact: true })).toHaveAttribute(
    'href',
    '/orders/904/review?item=499',
  )
  await page.getByRole('link', { name: '去评价', exact: true }).click()
  await expect(page.getByLabel('选择商品')).toHaveValue('499')
  await page.getByLabel('评价内容').fill('第二件商品评价')
  await page.getByRole('button', { name: '提交评价', exact: true }).click()
  await expect(page).toHaveURL(/account\/reviews$/)
  await expect(page.locator('.review-pending')).toHaveCount(0)
  expect((await readState(page)).reviews[0].orderItemId).toBe('499')
})
test('inventory covers every SKU and follows product create, edit and delete', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('merchant'))
  await page.goto('/inventory')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  let s = await readState(page)
  expect(s.resources['merchant.inventory']).toHaveLength(24)
  expect(new Set(s.resources['merchant.inventory'].map((r: any) => r.skuId))).toEqual(
    new Set(s.resources['merchant.products'].flatMap((p: any) => p.skus.map((r: any) => r.skuId))),
  )
  await page.getByLabel('每页条数').selectOption('50')
  await expect(page.locator('tbody tr')).toHaveCount(24)
  await page.getByRole('button', { name: '补充库存', exact: true }).click()
  await page.getByLabel('商品规格（必填）', { exact: true }).selectOption('201')
  await page.getByLabel('补充数量（必填）', { exact: true }).fill('5')
  await page.getByLabel('调整原因（必填）', { exact: true }).fill('礼盒到货')
  await page.getByRole('button', { name: '保存', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
  s = await readState(page)
  expect(s.resources['merchant.products'][0].skus.find((r: any) => r.skuId === '201').stock).toBe(
    29,
  )
  await page.goto('/products/1001/edit')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByLabel('SKU 库存', { exact: true }).first().fill('88')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await expect(page).toHaveURL(/\/products$/)
  s = await readState(page)
  expect(s.resources['merchant.inventory'].find((r: any) => r.skuId === '200').stock).toBe(88)
  await page.goto('/products/new')
  await page.getByLabel('商品名称').fill('完整库存覆盖商品')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.locator('input[type=file]').setInputFiles({
    name: 'product.png',
    mimeType: 'image/png',
    buffer: Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a7x8AAAAASUVORK5CYII=',
      'base64',
    ),
  })
  await expect(page.getByAltText('商品主图预览')).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '添加规格', exact: true }).click()
  await page.getByLabel('规格 2', { exact: true }).fill('礼盒装')
  await page.getByLabel('SKU 售价', { exact: true }).nth(1).fill('329')
  await page.getByLabel('SKU 库存', { exact: true }).nth(1).fill('7')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '提交审核', exact: true }).click()
  await expect(page).toHaveURL(/\/products$/)
  s = await readState(page)
  const product = s.resources['merchant.products'].find((p: any) => p.name === '完整库存覆盖商品')
  expect(product.skus[0].skuId).toBeTruthy()
  expect(
    s.resources['merchant.inventory'].filter((r: any) => r.spuId === product.spuId),
  ).toHaveLength(product.skus.length)
  expect(product.skus).toHaveLength(2)
  const removable = s.resources['merchant.products'].find((p: any) => p.status === '已下架')
  await page
    .locator('tbody tr')
    .filter({ hasText: removable.name })
    .getByRole('button', { name: '删除', exact: true })
    .click()
  await page.locator('.el-message-box').getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.locator('.el-message-box')).toBeHidden()
  await expect(page.getByRole('status')).toContainText('已删除')
  s = await readState(page)
  expect(s.resources['merchant.inventory'].some((r: any) => r.spuId === removable.spuId)).toBe(
    false,
  )
  expect(s.resources['merchant.inventory'].length).toBe(
    s.resources['merchant.products'].reduce((n: number, p: any) => n + p.skus.length, 0),
  )
})
test('mobile primary navigation targets have at least 44px touch height', async ({
  page,
}, info) => {
  const role = info.project.name.split('-')[0]
  // Layout coordinates can report a 44px CSS target as 43.999984px.
  const minimumTouchSize = 44 - 0.001
  await page.setViewportSize({ width: 320, height: 568 })
  if (role === 'consumer') {
    await page.goto('/account')
    await expect(page.locator('.account-sidebar nav a').first()).toBeVisible()
    for (const a of await page.locator('.account-sidebar nav a').all())
      expect((await a.boundingBox())!.height).toBeGreaterThanOrEqual(minimumTouchSize)
  } else {
    await page.goto('/')
    const trigger = page.getByRole('button', { name: '展开管理菜单', exact: true })
    await expect(trigger).toBeVisible()
    expect((await trigger.boundingBox())!.height).toBeGreaterThanOrEqual(minimumTouchSize)
    expect((await trigger.boundingBox())!.width).toBeGreaterThanOrEqual(minimumTouchSize)
    await trigger.click()
    for (const a of await page
      .locator('.admin-sidebar a,.menu-dismiss,.admin-sidebar summary')
      .all()) {
      const bounds = await a.boundingBox()
      if (bounds && bounds.height) expect(bounds.height).toBeGreaterThanOrEqual(minimumTouchSize)
    }
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
