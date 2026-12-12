import { test, expect } from '@playwright/test'

test('normal mode keeps prototype routes and session disabled', async ({ page }) => {
  for (const path of ['/prototype', '/merchant/products', '/platform/applications']) {
    await page.goto(path)
    await expect(page.getByRole('heading', { name: '页面不存在' })).toBeVisible()
    await expect(page.locator('.prototype-toolbar')).toHaveCount(0)
    expect(await page.evaluate(() => sessionStorage.getItem('morrow.accessToken'))).toBeNull()
    expect(await page.evaluate(() => sessionStorage.getItem('morrow.prototype.state'))).toBeNull()
  }
})
