import { expect, test } from '@playwright/test'
import { fixtures, success } from './fixtures'

test.use({
  hasTouch: true,
  isMobile: true,
  viewport: { width: 390, height: 844 },
  contextOptions: { reducedMotion: 'reduce' },
})

const demoUrl = 'http://127.0.0.1:19000/mall4cloud/morrow-demo/1234567890abcdef12345678.jpg'
const readyUrl =
  'http://localhost:9000/mall4cloud/morrow/ready/2026/12/15/01234567-89ab-cdef-0123-456789abcdef'
const failedUrl = 'http://127.0.0.1:19000/mall4cloud/morrow-demo/abcdef0123456789abcdef01.png'
const signedUrl = `${demoUrl}?signature=synthetic-test-signature`
const externalUrl = 'https://cdn.example.test/catalog/external.png'
const svg =
  '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#ff650f"/></svg>'

const products = [
  ['101', '公开演示图片', demoUrl],
  ['102', '公开上传图片', readyUrl],
  ['103', '失效图片', failedUrl],
  ['104', '签名图片', signedUrl],
  ['105', '外域图片', externalUrl],
].map(([spuId, spuName, mainImgUrl]) => ({
  spuId,
  spuName,
  mainImgUrl,
  priceFee: 1990,
  hasStock: true,
  saleNum: 1,
}))

test('uses media paths for the compiled site mode and preserves external and signed sources', async ({
  page,
  baseURL,
}) => {
  const origin = new URL(baseURL ?? 'http://127.0.0.1:5232').origin
  const standaloneConsumer = test.info().config.metadata.standaloneConsumer === true
  const publicUrl = (source: string) =>
    standaloneConsumer ? origin + new URL(source).pathname : source
  await fixtures(page)
  await page.route('**/api/mall4cloud_multishop/ua/storefront/home**', (route) =>
    route.fulfill({
      json: success({
        configured: true,
        serverTime: '2026-12-15T02:00:00Z',
        banners: [],
        sections: [{ sectionId: 'h5-media', title: '图片检查', state: 'AVAILABLE', products }],
      }),
    }),
  )

  const imageRequests: string[] = []
  page.on('request', (request) => {
    if (request.resourceType() === 'image') imageRequests.push(request.url())
  })
  await page.route(
    (url) => url.pathname.startsWith('/mall4cloud/') || url.hostname === 'cdn.example.test',
    async (route) => {
      const url = new URL(route.request().url())
      const failureUrl = publicUrl(failedUrl)
      if (url.href === failureUrl)
        return route.fulfill({ status: 404, body: 'synthetic missing object' })
      if ([publicUrl(demoUrl), publicUrl(readyUrl)].includes(url.href))
        return route.fulfill({ status: 200, contentType: 'image/svg+xml', body: svg })
      if (url.href === signedUrl || url.href === externalUrl)
        return route.fulfill({ status: 200, contentType: 'image/svg+xml', body: svg })
      return route.abort()
    },
  )

  await page.goto('/')

  for (const title of ['公开演示图片', '公开上传图片', '签名图片', '外域图片']) {
    const image = page.locator(`.product-grid img[alt="${title}"]`)
    await expect(image).toHaveCount(1)
    await image.scrollIntoViewIfNeeded()
    await expect
      .poll(() =>
        image.evaluate((element: HTMLImageElement) => element.complete && element.naturalWidth > 0),
      )
      .toBe(true)
  }

  const failed = page.locator('.product-grid [role="img"][aria-label="失效图片，图片加载失败"]')
  await failed.scrollIntoViewIfNeeded()
  await expect(failed).toBeVisible()

  expect(imageRequests).toContain(publicUrl(demoUrl))
  expect(imageRequests).toContain(publicUrl(readyUrl))
  expect(imageRequests).toContain(publicUrl(failedUrl))
  expect(imageRequests).toContain(signedUrl)
  expect(imageRequests).toContain(externalUrl)
  if (standaloneConsumer) {
    expect(imageRequests).not.toContain(demoUrl)
    expect(imageRequests).not.toContain(readyUrl)
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
