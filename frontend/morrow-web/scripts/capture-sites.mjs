import { chromium } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { resolve } from 'node:path'

const output = resolve(process.env.MORROW_CAPTURE_DIR || '../../.impeccable/review/v0.5')
await mkdir(output, { recursive: true })
const browser = await chromium.launch({
  executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
})
const evidence = []
try {
  for (const [index, role] of ['consumer', 'merchant', 'platform'].entries()) {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
    const errors = []
    page.on('pageerror', (e) => errors.push(e.message))
    const paths =
      role === 'consumer'
        ? [
            ['home', '/'],
            ['checkout', '/checkout'],
          ]
        : role === 'merchant'
          ? [
              ['dashboard', '/'],
              ['products', '/products'],
            ]
          : [
              ['dashboard', '/'],
              ['applications', '/applications'],
            ]
    for (const [name, path] of [...paths, ['login', '/login']]) {
      for (const width of [1440, 390]) {
        await page.setViewportSize({ width, height: width === 390 ? 844 : 900 })
        const url = 'http://127.0.0.1:' + (5190 + index) + path
        await page.goto(url)
        await page.locator('main').getByRole('heading').first().waitFor()
        await page
          .locator('.detail-loading,.skeleton-card,.admin-surface > p[role=status]')
          .first()
          .waitFor({ state: 'hidden' })
        await page.evaluate(async () => {
          await document.fonts.ready
          await Promise.allSettled(Array.from(document.images, (image) => image.decode()))
        })
        const dimensions = await page.evaluate(() => ({
          width: innerWidth,
          scroll: document.documentElement.scrollWidth,
        }))
        if (dimensions.scroll > width) throw new Error('Horizontal overflow: ' + url)
        const file = role + '-' + name + '-' + width + '.png'
        await page.screenshot({
          path: resolve(output, file),
          fullPage: true,
          animations: 'disabled',
        })
        evidence.push({ role, url, file, ...dimensions })
      }
    }
    if (errors.length) throw new Error(errors.join('\n'))
    await page.close()
  }
  await writeFile(resolve(output, 'captures.json'), JSON.stringify(evidence, null, 2) + '\n')
  console.log(
    'Captured ' + evidence.length + ' independent site views without horizontal overflow.',
  )
} finally {
  await browser.close()
}
