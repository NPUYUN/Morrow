import { test, expect } from '@playwright/test'
import { success } from './fixtures'

test('normal mode keeps prototype routes and session disabled', async ({ page }) => {
  await page.route('**/api/mall4cloud_multishop/ua/app/hot_search/list?shopId=0', (route) =>
    route.fulfill({ json: success([]) }),
  )
  for (const path of ['/prototype', '/merchant/products', '/platform/applications']) {
    await page.goto(path)
    await expect(page.getByRole('heading', { name: '页面不存在' })).toBeVisible()
    await expect(page.locator('.prototype-toolbar')).toHaveCount(0)
    expect(await page.evaluate(() => sessionStorage.getItem('morrow.accessToken'))).toBeNull()
    expect(await page.evaluate(() => sessionStorage.getItem('morrow.prototype.state'))).toBeNull()
  }
})
