import { expect, test } from '@playwright/test'
import { setup, success, failure } from './fixtures'

test('platform queue defaults to pending and approval requires confirmation', async ({ page }) => {
  const state = await setup(page, 'platform')
  await page.goto('/reviews')
  await expect(page.getByRole('combobox', { name: '审核状态', exact: true })).toHaveValue('PENDING')
  await page.getByRole('link', { name: '查看详情', exact: true }).click()
  await expect(page.getByText('<b>合成买家评价</b>', { exact: true })).toBeVisible()
  await expect(page.getByText('使用后的追评', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '提交评价审核', exact: true }).click()
  expect(state.calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('heading', { name: '已通过', exact: true })).toBeVisible()
  const write = state.calls.find((call) => call.method === 'POST')!
  expect(write.body).toEqual({ version: 1, decision: 'APPROVE', reason: '' })
  expect(write.key).toMatch(/^[A-Za-z0-9_-]{16,128}$/)
  await expect(page.getByText(/已发放.*积分/)).toHaveCount(0)
})

test('platform rejection needs a reason and revocation before write blocks submission', async ({
  page,
}) => {
  const state = await setup(page, 'platform')
  await page.goto('/reviews/91')
  await page.getByRole('combobox', { name: '审核结果', exact: true }).selectOption('REJECT')
  await page.getByRole('button', { name: '提交评价审核', exact: true }).click()
  await expect(page.getByText('驳回时请填写理由，最多500字。', { exact: true })).toBeVisible()
  expect(state.calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  await page.getByLabel('驳回理由', { exact: true }).fill('不符合评价规范')
  state.session.permissions = []
  await page.getByRole('button', { name: '提交评价审核', exact: true }).click()
  await expect(page.getByRole('heading', { name: '评价暂时无法查看', exact: true })).toBeVisible()
  expect(state.calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('unknown audit restores same request even when current record is pending after a later append', async ({
  page,
}) => {
  const state = await setup(page, 'platform'),
    writes: { body: unknown; key?: string }[] = []
  await page.route('**/api/mall4cloud_product/p/reviews/91/review', (route) => {
    writes.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    state.review.version = 3
    if (writes.length === 1)
      return route.fulfill({
        status: 503,
        json: failure('SERVICE_UNAVAILABLE', '结果未知', 'UNKNOWN'),
      })
    return route.fulfill({ json: success(state.review) })
  })
  await page.goto('/reviews/91')
  await page.getByRole('button', { name: '提交评价审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('button', { name: '恢复原审核请求', exact: true })).toBeEnabled()
  await page.reload()
  await page.getByRole('button', { name: '恢复原审核请求', exact: true }).click()
  await expect(page.getByText('处理结果已更新。', { exact: true })).toBeVisible()
  expect(writes[1]).toEqual(writes[0])
  await expect(page.getByRole('heading', { name: '待审核', exact: true })).toBeVisible()
})

test('wrong record on success keeps audit uncertain instead of showing approved', async ({
  page,
}) => {
  await setup(page, 'platform')
  await page.route('**/api/mall4cloud_product/p/reviews/91/review', (route) =>
    route.fulfill({ json: success({ reviewId: '92' }) }),
  )
  await page.goto('/reviews/91')
  await page.getByRole('button', { name: '提交评价审核', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
  await expect(page.getByRole('button', { name: '恢复原审核请求', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '已通过', exact: true })).toHaveCount(0)
})

test('platform audit permission does not permit merchant pages or a foreign role response', async ({
  page,
}) => {
  const state = await setup(page, 'platform')
  state.session.sysType = 1
  state.session.tenantId = '77'
  await page.goto('/reviews/91')
  await expect(page.getByRole('heading', { name: '评价暂时无法查看', exact: true })).toBeVisible()
  expect(state.calls.filter((call) => call.path.includes('/p/reviews'))).toHaveLength(0)
})

test('platform review fits a small screen and keeps buyer text literal', async ({ page }, info) => {
  await setup(page, 'platform')
  await page.setViewportSize({ width: 360, height: 1000 })
  await page.goto('/reviews/91')
  await expect(page.getByText('<b>合成买家评价</b>', { exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: info.outputPath('platform-review-360.png'), fullPage: true })
})
