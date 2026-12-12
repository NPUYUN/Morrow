import { chromium, expect } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import { resolve } from 'node:path'
const output = process.env.MORROW_CAPTURE_DIR
  ? resolve(process.env.MORROW_CAPTURE_DIR)
  : fileURLToPath(new URL('../../../.impeccable/review/', import.meta.url))
await mkdir(output, { recursive: true })
const browser = await chromium.launch({
  executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
})
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
page.on('pageerror', (error) => {
  throw error
})
async function capture(name, path) {
  if (path) await page.goto('http://127.0.0.1:5174' + path)
  await page.locator('main').getByRole('heading').first().waitFor()
  await page
    .locator('.detail-loading,.skeleton-card,.admin-surface > p[role=status]')
    .first()
    .waitFor({ state: 'hidden' })
  await page.evaluate(async () => {
    await document.fonts.ready
    await Promise.allSettled(
      Array.from(document.images, (image) => {
        image.loading = 'eager'
        return image.decode()
      }),
    )
  })
  await page.screenshot({
    path: output + '/' + name + '.png',
    fullPage: true,
    animations: 'disabled',
  })
  console.log(
    name,
    await page.evaluate(() => ({
      viewport: innerWidth,
      document: document.documentElement.scrollWidth,
    })),
  )
  if (name === 'desktop') {
    const cdp = await page.context().newCDPSession(page)
    await cdp.send('DOM.enable')
    await cdp.send('CSS.enable')
    const { root } = await cdp.send('DOM.getDocument')
    const fonts = {}
    for (const selector of ['.brand', 'h1', '.price', '.product-card h2']) {
      const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector })
      fonts[selector] = {
        ...(await cdp.send('CSS.getPlatformFontsForNode', { nodeId })),
        style: await page
          .locator(selector)
          .first()
          .evaluate((element) => {
            const s = getComputedStyle(element)
            return { family: s.fontFamily, weight: s.fontWeight, size: s.fontSize }
          }),
      }
    }
    await writeFile(output + '/rendered-fonts-v0.4.json', JSON.stringify(fonts, null, 2) + '\n')
    await cdp.detach()
  }
}
for (const [name, path] of [
  ['desktop', '/'],
  ['account', '/account'],
  ['cart', '/cart'],
  ['login', '/login'],
  ['merchant-dashboard', '/merchant'],
  ['platform-dashboard', '/platform'],
  ['refund', '/aftersales/AS20261128001'],
  ['merchant', '/merchant/products'],
  ['editor', '/merchant/products/new'],
  ['platform', '/platform/applications'],
  ['product', '/products/100'],
  ['checkout', '/checkout'],
  ['directory', '/prototype'],
  ['empty', '/search?previewState=empty'],
  ['error', '/platform/applications?previewState=error'],
])
  await capture(name, path)
await page.goto('http://127.0.0.1:5174/platform/applications')
await page.getByRole('button', { name: '审核', exact: true }).first().click()
await page.getByRole('dialog').waitFor()
await capture('audit-dialog')
await page.goto('http://127.0.0.1:5174/products/100')
await page.getByRole('button', { name: '取消收藏', exact: true }).click()
await expect(page.getByText('已取消收藏此商品', { exact: true })).toBeVisible()
await capture('favorite-status')
await page.setViewportSize({ width: 390, height: 844 })
for (const [name, path] of [
  ['mobile', '/'],
  ['mobile-account', '/account/addresses'],
  ['mobile-admin', '/merchant/products'],
  ['mobile-refund', '/aftersales/apply/903'],
  ['mobile-product', '/products/100'],
  ['mobile-checkout', '/checkout'],
])
  await capture(name, path)
await page.goto('http://127.0.0.1:5174/account/addresses')
await page.getByRole('button', { name: '新增地址', exact: true }).click()
await page.getByRole('dialog').waitFor()
await capture('mobile-address-dialog')
await page.goto('http://127.0.0.1:5174/merchant/products')
await page.getByRole('button', { name: '展开管理菜单', exact: true }).click()
await capture('mobile-menu')
await browser.close()
