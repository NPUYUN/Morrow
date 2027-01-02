import { test, expect } from '@playwright/test'
import { merchantResources, platformResources } from '../../src/portal/schema'

const consumers = [
  '/',
  '/categories',
  '/search',
  '/products/100',
  '/shops/1',
  '/cart',
  '/checkout',
  '/payment/701',
  '/orders',
  '/orders/903',
  '/orders/903/logistics',
  '/aftersales/apply/903',
  '/aftersales',
  '/aftersales/AS20261128001',
  '/orders/904/review',
  '/account',
  ...[
    'profile',
    'addresses',
    'points',
    'coupons',
    'favorites',
    'reviews',
    'messages',
    'security',
  ].map((key) => '/account/' + key),
  '/promotions',
  '/promotions/1',
  '/coupons',
  '/login',
  '/register',
  '/forgot-password',
  '/open-shop',
  '/errors/403',
  '/errors/404',
  '/errors/503',
]
const admins = [
  '/merchant',
  '/platform',
  '/merchant/login',
  '/platform/login',
  '/merchant/products/new',
  '/merchant/products/1001/edit',
  ...merchantResources.map((item) => '/merchant/' + item.key),
  ...platformResources.map((item) => '/platform/' + item.key),
]
for (const path of [...consumers, ...admins, '/prototype']) {
  test(`render ${path}`, async ({ page }) => {
    const errors: string[] = [],
      api: string[] = []
    page.on('pageerror', (e) => errors.push(e.message))
    page.on('request', (r) => {
      if (new URL(r.url()).pathname.startsWith('/api/')) api.push(r.url())
    })
    await page.goto(path)
    const authTitle =
      path === '/register' ? '注册账号' : path === '/forgot-password' ? '找回密码' : ''
    if (authTitle) {
      await expect(page.getByRole('heading', { name: authTitle, exact: true })).toBeVisible()
      await expect(page.getByRole('textbox', { name: '手机号', exact: true })).toBeVisible()
    } else {
      await expect(page.locator('h1,h2').first()).toBeVisible()
    }
    await expect(page.locator('.detail-loading,.skeleton-card').first()).toBeHidden()
    await expect(page.locator('.page-state[role=alert]')).toHaveCount(0)
    await expect(page.getByText('这个页面的接口尚未登记。')).toHaveCount(0)
    expect(errors).toEqual([])
    expect(api).toEqual([])
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}
test('claim, sign-in and audit persist', async ({ page }) => {
  await page.goto('/account/points')
  await page.getByRole('button', { name: '每日签到', exact: true }).click()
  await expect(page.getByRole('button', { name: '今日已签到' })).toBeDisabled()
  await page.goto('/coupons')
  await page.getByRole('button', { name: '立即领取' }).first().click()
  await expect(page.getByRole('button', { name: '已领取' }).first()).toBeDisabled()
  await page.goto('/platform/applications')
  await page.getByRole('button', { name: '审核', exact: true }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('审核结果').selectOption('已驳回')
  await dialog.getByLabel('处理意见').fill('需补充资质')
  await dialog.getByRole('button', { name: '确认审核' }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('tbody tr').first()).toContainText('已驳回')
  await page.reload()
  await expect(page.locator('tbody tr').first()).toContainText('已驳回')
})
test('checkout and simulated payment', async ({ page }) => {
  await page.goto('/checkout')
  await expect(page.getByText('这个页面的接口尚未登记。')).toHaveCount(0)
  await page.goto('/payment/701')
  await page.getByRole('button', { name: '确认支付', exact: true }).click()
  await expect(page.getByText('演示环境，不会真实扣款。', { exact: false })).toBeVisible()
  await page.getByRole('button', { name: '模拟完成支付' }).click()
  await expect(page.getByText('支付成功', { exact: true })).toBeVisible()
})
test('mobile consumer and admin drawer', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  for (const path of [
    '/',
    '/products/100',
    '/account/addresses',
    '/aftersales/apply/903',
    '/merchant/products',
  ]) {
    await page.goto(path)
    await expect(page.getByRole('main').getByRole('heading').first()).toBeVisible()
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      path,
    ).toBe(true)
  }
})
test('empty and failed requests recover', async ({ page }) => {
  await page.goto('/search?previewState=empty')
  await expect(page.getByText('没有找到相关商品')).toBeVisible()
  await page.goto('/platform/applications?previewState=error')
  await expect(page.getByText('列表暂时无法加载')).toBeVisible()
  await page.goto('/platform/applications')
  await expect(page.locator('tbody tr')).toHaveCount(2)
})

test('address form persists a new default address', async ({ page }) => {
  await page.goto('/account/addresses')
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('收货人', { exact: true }).fill('周同学')
  await dialog.getByLabel('手机号', { exact: true }).fill('13800000001')
  await dialog.getByLabel('区县', { exact: true }).fill('长安区')
  await dialog.getByLabel('详细地址', { exact: true }).fill('原型检查收件处')
  await dialog.getByLabel('设为默认收货地址').check()
  await dialog.getByRole('button', { name: '保存地址' }).click()
  await expect(dialog).toBeHidden()
  await page.reload()
  await expect(page.locator('.address-card').filter({ hasText: '原型检查收件处' })).toContainText(
    '默认地址',
  )
})

test('refund and review submission return to their lists', async ({ page }) => {
  await page.goto('/aftersales/apply/903')
  await page.getByLabel('申请原因').selectOption('商品质量问题')
  await page.getByRole('button', { name: '提交售后申请' }).click()
  await expect(page).toHaveURL(/\/aftersales$/)
  await expect(page.locator('.order-card').first()).toContainText('商品质量问题')
  await page.goto('/orders/904/review')
  await page.getByLabel('评价内容').fill('商品已收到，原型评价流程检查。')
  await page.getByRole('button', { name: '提交评价' }).click()
  await expect(page).toHaveURL(/\/account\/reviews$/)
  await expect(page.getByText('商品已收到，原型评价流程检查。')).toBeVisible()
})

test('product wizard validates and publishes a draft for review', async ({ page }) => {
  await page.goto('/merchant/products/new')
  await page.getByRole('button', { name: '下一步' }).click()
  await expect(page.getByText('请填写商品名称。')).toBeVisible()
  await page.getByLabel('商品名称', { exact: true }).fill('原型发布流程检查商品')
  await page.getByRole('button', { name: '下一步' }).click()
  await page.getByLabel('商品详情', { exact: true }).fill('规格与图片已填写。')
  await page.locator('input[type=file]').setInputFiles({
    name: 'product.png',
    mimeType: 'image/png',
    buffer: Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jw1sAAAAASUVORK5CYII=',
      'base64',
    ),
  })
  await page.getByRole('button', { name: '下一步' }).click()
  await page.getByRole('button', { name: '下一步' }).click()
  await page.getByRole('button', { name: '提交审核' }).click()
  await expect(page).toHaveURL(/\/merchant\/products$/)
  await expect(page.locator('tbody tr').first()).toContainText('原型发布流程检查商品')
})

test('coupon and points automatically refresh the quote before submit', async ({ page }) => {
  await page.goto('/checkout')
  const fees = page.locator('.checkout-total .fee-breakdown')
  const amount = (label: string) =>
    fees
      .locator('div')
      .filter({ has: page.getByText(label, { exact: true }) })
      .locator('dd')
  const submit = page.getByRole('button', { name: '提交订单', exact: true })
  await expect(submit).toBeEnabled()
  const original = await amount('商品金额').innerText()
  const total = Number(original.replace(/[¥,.]/g, ''))
  expect(Number.isSafeInteger(total) && total >= 19900).toBe(true)
  await expect(amount('应付金额')).toHaveText(original)
  await page.getByLabel('优惠券', { exact: true }).selectOption('c1')
  await page.getByLabel('使用积分', { exact: false }).fill('100')
  await expect(submit).toBeDisabled()
  await expect(submit).toBeEnabled()
  await expect(amount('商品金额')).toHaveText(original)
  await expect(amount('优惠')).toHaveText('−¥20.00')
  await expect(amount('积分抵扣')).toHaveText('−¥1.00')
  await expect(amount('运费')).toHaveText('¥0.00')
  const payable = ((total - 2000 - 100) / 100).toLocaleString('zh-CN', { minimumFractionDigits: 2 })
  await expect(amount('应付金额')).toHaveText('¥' + payable)
})

test('mobile navigation closes and restores toggle focus', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/merchant/products')
  const toggle = page.getByRole('button', { name: '展开管理菜单', exact: true })
  await toggle.click()
  await expect(toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(page.getByRole('button', { name: '关闭菜单', exact: true })).toBeFocused()
  await expect(page.locator('#management-navigation')).toHaveAttribute('aria-modal', 'true')
  await expect(page.locator('.admin-body')).toHaveAttribute('inert', '')
  await page.keyboard.press('Shift+Tab')
  expect(
    await page.evaluate(() => Boolean(document.activeElement?.closest('#management-navigation'))),
  ).toBe(true)
  await page.keyboard.press('Tab')
  await expect(page.getByRole('button', { name: '关闭菜单', exact: true })).toBeFocused()
  for (let i = 0; i < 25; i++) {
    await page.keyboard.press('Tab')
    expect(
      await page.evaluate(() => Boolean(document.activeElement?.closest('#management-navigation'))),
    ).toBe(true)
  }
  await page.keyboard.press('Escape')
  await expect(toggle).toHaveAttribute('aria-expanded', 'false')
  await expect(toggle).toBeFocused()
  await toggle.click()
  await page.getByRole('button', { name: '关闭菜单', exact: true }).click()
  await expect(toggle).toBeFocused()
})

test('favorite exposes state and announces both outcomes after refresh', async ({ page }) => {
  await page.goto('/products/100')
  await page.getByRole('button', { name: '取消收藏', exact: true }).click()
  await expect(page.getByRole('button', { name: '收藏商品', exact: true })).toHaveAttribute(
    'aria-pressed',
    'false',
  )
  await expect(page.getByText('已取消收藏此商品', { exact: true })).toHaveAttribute(
    'role',
    'status',
  )
  await page.reload()
  await page.getByRole('button', { name: '收藏商品', exact: true }).click()
  await expect(page.getByRole('button', { name: '取消收藏', exact: true })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  await expect(page.getByText('已收藏此商品', { exact: true })).toHaveAttribute('role', 'status')
})
