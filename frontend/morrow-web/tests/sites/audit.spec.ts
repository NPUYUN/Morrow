import { test, expect } from '@playwright/test'
const image = {
  name: 'proof.png',
  mimeType: 'image/png',
  buffer: Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a7x8AAAAASUVORK5CYII=',
    'base64',
  ),
}
const state = (page: any) =>
  page.evaluate(() => JSON.parse(sessionStorage.getItem('morrow.prototype.state')!))

test('invalid service orders never fall back, logistics belongs to requested order', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  for (const path of [
    '/aftersales/apply/missing',
    '/orders/missing/review',
    '/orders/missing/logistics',
  ]) {
    await page.goto(path)
    await expect(page.getByText('订单不存在或无权访问，请返回订单列表。')).toBeVisible()
    await expect(page.locator('form.service-form')).toHaveCount(0)
  }
  await page.goto('/orders/903/logistics')
  await expect(page.getByText('物流单号 YD20261128903')).toBeVisible()
  await page.goto('/orders/901/logistics')
  await expect(page.getByText('暂无物流信息')).toBeVisible()
  await expect(page.getByText('YD20261128903', { exact: false })).toHaveCount(0)
})

test('refund targets selected order item and uploads actual attachment contents', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  await page.goto('/orders')
  await expect(page.locator('.order-card').first()).toBeVisible()
  await page.evaluate(() => {
    const s = JSON.parse(sessionStorage.getItem('morrow.prototype.state')!)
    const order = s.orders.find((o: any) => o.orderId === '903')
    order.orderItems.push({
      ...order.orderItems[0],
      orderItemId: '499',
      spuName: '第二件测试商品',
      refundableFee: 1500,
      refundableQuantity: 2,
      count: 2,
    })
    sessionStorage.setItem('morrow.prototype.state', JSON.stringify(s))
  })
  await page.goto('/aftersales/apply/903')
  await page.getByLabel('选择商品').selectOption('499')
  await page.getByLabel('申请原因').selectOption('商品质量问题')
  await page.getByLabel('上传凭证').setInputFiles(image)
  await expect(page.getByRole('alert')).toContainText('已上传 1 个文件')
  const uploaded = Object.values((await state(page)).files) as any[]
  expect(uploaded[0].contentReceived).toBe(true)
  expect(uploaded[0].url).toContain('data:image/png;base64,')
  await page.getByRole('button', { name: '提交售后申请', exact: true }).click()
  await expect(page).toHaveURL(/\/aftersales$/)
  const saved = (await state(page)).aftersales[0]
  expect(saved.orderId).toBe('903')
  expect(saved.items).toEqual([{ orderItemId: '499', quantity: 2, refundGoodsFee: 1500 }])
  expect(saved.evidenceFileIds).toEqual([uploaded[0].fileId])
})

test('review selects order item; message and append links use associated order', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  await page.goto('/account/messages')
  await expect(page.getByRole('link', { name: '查看物流' })).toHaveAttribute(
    'href',
    '/orders/903/logistics',
  )
  await page.goto('/account/reviews')
  await expect(page.getByRole('link', { name: '追加评价' })).toHaveAttribute(
    'href',
    '/orders/904/review?append=rv1&item=404',
  )
  await page.goto('/orders/904/review')
  await page.getByLabel('评价内容').fill('此评价属于选中的订单商品')
  await page.getByRole('button', { name: '提交评价', exact: true }).click()
  await expect(page).toHaveURL(/\/account\/reviews$/)
  expect((await state(page)).reviews[0].orderItemId).toBe('404')
})

test('merchant settings edits singleton and inventory projects one stock value', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('merchant'))
  await page.goto('/settings')
  await page.getByRole('button', { name: '编辑店铺', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('名称', { exact: true })).not.toHaveValue('')
  await dialog.getByLabel('名称', { exact: true }).fill('更新后的店铺名称')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect((await state(page)).resources['merchant.settings']).toHaveLength(1)
  await page.goto('/inventory')
  await page.getByRole('button', { name: '补充库存', exact: true }).click()
  await page.getByLabel('商品规格（必填）', { exact: true }).selectOption('200')
  await page.getByLabel('补充数量（必填）', { exact: true }).fill('7')
  await page.getByLabel('调整原因（必填）', { exact: true }).fill('新货入库')
  await page.getByRole('button', { name: '保存', exact: true }).click()
  await expect(page.getByRole('status')).toContainText('补充 7 件库存')
  const s = await state(page),
    inventory = s.resources['merchant.inventory'][0]
  expect(inventory.stock).toBe(s.products[0].skus[0].stock)
  expect(inventory.stock).toBe(s.resources['merchant.products'][0].skus[0].stock)
})

test('platform activity saves visible fields, filter and monitoring columns match data', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('platform'))
  await page.goto('/activities')
  await page.getByRole('button', { name: '创建活动', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('名称', { exact: true }).fill('冬日数码活动')
  await dialog.getByLabel('参与商品', { exact: true }).fill('通勤耳机')
  await dialog.getByLabel('开始日期', { exact: true }).fill('2026-11-30')
  await dialog.getByLabel('截止日期', { exact: true }).fill('2026-12-15')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('tbody tr').first()).toContainText('冬日数码活动')
  await page.goto('/resources')
  await expect(page.getByLabel('状态', { exact: true })).toHaveCount(0)
  await page.goto('/monitoring')
  await expect(page.getByRole('columnheader', { name: '检查时间', exact: true })).toHaveCount(1)
  await expect(
    page.locator('tbody tr').first().getByRole('button', { name: '查看', exact: true }),
  ).toHaveCount(1)
  await page.goto('/products')
  await expect(page.getByLabel('状态', { exact: true })).toContainText('已上架')
  await expect(
    page
      .locator('tbody tr')
      .filter({ hasText: '已下架' })
      .getByRole('button', { name: '下架', exact: true }),
  ).toHaveCount(0)
})

test('short mobile layouts expose controls and keyboard navigation reaches new content', async ({
  page,
}, info) => {
  const role = info.project.name.split('-')[0]
  await page.setViewportSize({ width: 320, height: 568 })
  if (role === 'consumer') {
    await page.goto('/cart')
    const cartAction = page.locator('.cart-summary').getByRole('link', { name: '去结算' })
    await cartAction.scrollIntoViewIfNeeded()
    await expect(cartAction).toBeInViewport()
    const mobileNav = page.getByRole('navigation', { name: '手机导航' })
    const actionBox = (await cartAction.boundingBox())!
    const navBox = (await mobileNav.boundingBox())!
    expect(actionBox.y + actionBox.height).toBeLessThanOrEqual(navBox.y + 1)
    await mobileNav.getByRole('link', { name: '我的' }).press('Enter')
    await expect(page).toHaveURL(/\/account$/)
    await page.getByRole('link', { name: '跳到主要内容' }).press('Enter')
    await expect.poll(() => page.evaluate(() => document.activeElement?.tagName)).toBe('MAIN')
    await page.goto('/account/addresses')
    await page.getByRole('button', { name: '新增地址', exact: true }).click()
    expect(
      await page
        .locator('.region-fields')
        .evaluate((e) => getComputedStyle(e).gridTemplateColumns.split(' ').length),
    ).toBe(1)
    await expect
      .poll(async () => {
        const bounds = await page.getByRole('dialog').boundingBox()
        return Boolean(bounds && bounds.y >= 0 && bounds.y + bounds.height <= 568)
      })
      .toBe(true)
    await page.getByRole('button', { name: '保存地址', exact: true }).scrollIntoViewIfNeeded()
    await expect(page.getByRole('button', { name: '保存地址', exact: true })).toBeInViewport()
  } else {
    await page.goto(role === 'platform' ? '/products' : '/orders')
    await page
      .locator('tbody tr')
      .first()
      .getByRole('button', { name: '查看', exact: true })
      .scrollIntoViewIfNeeded()
    await expect(
      page.locator('tbody tr').first().getByRole('button', { name: '查看', exact: true }),
    ).toBeInViewport()
    const box = await page
      .locator('tbody tr')
      .first()
      .getByRole('button', { name: '查看', exact: true })
      .boundingBox()
    expect(box!.height).toBeGreaterThanOrEqual(44)
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
