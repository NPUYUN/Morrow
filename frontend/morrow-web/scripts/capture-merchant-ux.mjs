import { chromium } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { resolve } from 'node:path'
const output = resolve(process.env.MORROW_CAPTURE_DIR || '../../.impeccable/review/v0.7')
await mkdir(output, { recursive: true })
const browser = await chromium.launch({
  executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
})
const captures = []
try {
  for (const width of [1440, 390]) {
    const page = await browser.newPage({ viewport: { width, height: width === 390 ? 844 : 900 } })
    const errors = []
    page.on('pageerror', (error) => errors.push(error.message))
    for (const [name, path] of [
      ['dashboard', '/'],
      ['products', '/products'],
      ['orders', '/orders'],
      ['aftersales', '/aftersales'],
    ]) {
      await page.goto('http://127.0.0.1:5191' + path)
      await page.locator('tbody tr').first().waitFor()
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
      const dimensions = await page.evaluate(() => ({
        width: innerWidth,
        scroll: document.documentElement.scrollWidth,
      }))
      if (dimensions.scroll > width) throw new Error('Horizontal overflow: ' + path)
      const file = `merchant-${name}-${width}.png`
      await page.screenshot({ path: resolve(output, file), fullPage: true, animations: 'disabled' })
      captures.push({ file, path, ...dimensions })
    }
    if (errors.length) throw new Error(errors.join('\n'))
    await page.close()
  }
  await writeFile(resolve(output, 'captures.json'), JSON.stringify(captures, null, 2) + '\n')
  console.log(`Captured ${captures.length} merchant views without horizontal overflow.`)
} finally {
  await browser.close()
}
