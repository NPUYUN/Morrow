import { chromium, expect } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { resolve } from 'node:path'
const output = resolve(process.env.MORROW_CAPTURE_DIR || '../../.impeccable/review/v0.8')
await mkdir(output, { recursive: true })
const browser = await chromium.launch({
  executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
})
const captures = []
try {
  for (const [role, port, path] of [
    ['consumer', 5190, '/aftersales/apply/903'],
    ['merchant', 5191, '/inventory'],
    ['platform', 5192, '/products'],
  ]) {
    for (const width of [1440, 320, 390, 430]) {
      const page = await browser.newPage({
          viewport: { width, height: width === 320 ? 568 : 900 },
        }),
        errors = []
      page.on('pageerror', (e) => errors.push(e.message))
      await page.goto('http://127.0.0.1:' + port + path)
      await page.locator('h1').first().waitFor()
      await page
        .locator(role === 'consumer' ? '.service-form' : 'tbody tr')
        .first()
        .waitFor()
      await page.evaluate(async () => {
        await document.fonts.ready
        await Promise.allSettled(
          Array.from(document.images, (img) => {
            img.loading = 'eager'
            return img.decode()
          }),
        )
        window.scrollTo(0, 0)
      })
      const scroll = await page.evaluate(() => document.documentElement.scrollWidth)
      if (scroll > width || errors.length)
        throw new Error(role + ': ' + errors.join(',') + ' overflow=' + scroll)
      const file = `${role}-${width}.png`
      await page.screenshot({ path: resolve(output, file), fullPage: true, animations: 'disabled' })
      captures.push({ file, role, path, width, scroll })
      await page.close()
    }
  }
  for (const [role, port, path, button] of [
    ['consumer', 5190, '/account/addresses', '新增地址'],
    ['platform', 5192, '/activities', '创建活动'],
  ]) {
    const page = await browser.newPage({ viewport: { width: 320, height: 568 } })
    await page.goto('http://127.0.0.1:' + port + path)
    if (role === 'platform') await page.locator('tbody tr').first().waitFor()
    await page.getByRole('button', { name: button, exact: true }).click()
    await page.getByRole('dialog').waitFor()
    await page.evaluate(() => document.fonts.ready)
    await expect
      .poll(async () => {
        const bounds = await page.getByRole('dialog').boundingBox()
        return Boolean(bounds && bounds.y >= 0 && bounds.y + bounds.height <= 568)
      })
      .toBe(true)
    const file = `${role}-dialog-320.png`
    await page.screenshot({ path: resolve(output, file), fullPage: false, animations: 'disabled' })
    captures.push({
      file,
      role,
      path,
      width: 320,
      scroll: await page.evaluate(() => document.documentElement.scrollWidth),
    })
    await page.close()
  }
  for (const [role, port, path, file] of [
    ['consumer', 5190, '/orders/904/review?append=rv1&item=404', 'consumer-append-390.png'],
    ['merchant', 5191, '/inventory?size=50', 'merchant-inventory-all-1440.png'],
  ]) {
    const width = role === 'consumer' ? 390 : 1440
    const page = await browser.newPage({ viewport: { width, height: 900 } })
    await page.goto('http://127.0.0.1:' + port + path)
    if (role === 'consumer') await page.getByLabel('评价内容').waitFor()
    else await expect(page.locator('tbody tr')).toHaveCount(24)
    await page.evaluate(() => document.fonts.ready)
    const scroll = await page.evaluate(() => document.documentElement.scrollWidth)
    if (scroll > width) throw new Error(role + ': followup horizontal overflow')
    await page.screenshot({ path: resolve(output, file), fullPage: true, animations: 'disabled' })
    captures.push({ file, role, path, width, scroll })
    await page.close()
  }
  await writeFile(resolve(output, 'captures.json'), JSON.stringify(captures, null, 2) + '\n')
  console.log(`Captured ${captures.length} site views.`)
} finally {
  await browser.close()
}
