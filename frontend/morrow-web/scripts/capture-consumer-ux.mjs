import { chromium } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { resolve } from 'node:path'

const output = resolve(process.env.MORROW_CAPTURE_DIR || '../../.impeccable/review/v0.6')
await mkdir(output, { recursive: true })
const browser = await chromium.launch({
  executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
})
const evidence = []
try {
  for (const width of [1440, 390]) {
    const page = await browser.newPage({ viewport: { width, height: width === 390 ? 844 : 900 } })
    const errors = []
    page.on('pageerror', (error) => errors.push(error.message))
    async function capture(name) {
      await page.locator('main h1').click()
      await page.evaluate(() => window.scrollTo(0, 0))
      await page.evaluate(async () => {
        await document.fonts.ready
        await Promise.allSettled(Array.from(document.images, (image) => image.decode()))
      })
      const dimensions = await page.evaluate(() => ({
        width: innerWidth,
        scroll: document.documentElement.scrollWidth,
      }))
      if (dimensions.scroll > width) throw new Error('Horizontal overflow: ' + page.url())
      const file = `consumer-${name}-${width}.png`
      const fullPage = true
      await page.screenshot({ path: resolve(output, file), fullPage, animations: 'disabled' })
      evidence.push({ file, url: page.url(), fullPage, ...dimensions })
    }
    await page.goto('http://127.0.0.1:5190/products/100')
    await page.getByRole('button', { name: '标准款', exact: true }).click()
    await page.getByRole('button', { name: '加入购物车', exact: true }).click()
    await page.locator('.added-confirmation').waitFor()
    await capture('product')
    await page.getByRole('button', { name: '立即购买', exact: true }).click()
    await page.getByRole('button', { name: '提交订单', exact: true }).waitFor()
    await page.getByLabel('优惠券', { exact: true }).selectOption('c1')
    await page.getByLabel('使用积分', { exact: false }).fill('100')
    await page.waitForFunction(() => !document.querySelector('.checkout-total .primary')?.disabled)
    await capture('checkout')
    await page.getByRole('button', { name: '提交订单', exact: true }).click()
    await page.locator('.payment-summary a').waitFor()
    await capture('payment')
    await page.getByRole('button', { name: '模拟完成支付', exact: true }).click()
    await page.getByText('支付结果已确认，可到订单查看履约进度。', { exact: true }).waitFor()
    await page.locator('.payment-summary a').click()
    await page.getByRole('heading', { name: '待发货', exact: true }).waitFor()
    await capture('order')
    if (errors.length) throw new Error(errors.join('\n'))
    await page.close()
  }
  await writeFile(resolve(output, 'captures.json'), JSON.stringify(evidence, null, 2) + '\n')
  console.log(`Captured ${evidence.length} consumer purchase views without horizontal overflow.`)
} finally {
  await browser.close()
}
