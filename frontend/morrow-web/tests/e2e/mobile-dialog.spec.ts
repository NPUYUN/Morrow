import { expect, test, type Locator, type Page } from '@playwright/test'
import { detail, fixtures, products, success } from './fixtures'

test.use({ isMobile: true, hasTouch: true, viewport: { width: 390, height: 844 } })

const photo = '/dialog-fallback/product.svg'
const reviewPhoto = '/dialog-fallback/review.svg'

async function setupWithoutNativeDialog(page: Page) {
  await page.addInitScript(() => {
    for (const name of ['showModal', 'close']) {
      Object.defineProperty(HTMLDialogElement.prototype, name, {
        configurable: true,
        writable: true,
        value: undefined,
      })
    }
  })
  await fixtures(page)
  await page.route('**/dialog-fallback/*.svg', (route) =>
    route.fulfill({
      contentType: 'image/svg+xml',
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="320"><rect width="320" height="320" fill="#f2dfd0"/></svg>',
    }),
  )
  await page.route('**/api/mall4cloud_multishop/ua/coupons/available*', (route) =>
    route.fulfill({ json: success({ list: [], total: 0, pageNum: 1, pageSize: 12, pages: 0 }) }),
  )
  await page.route('**/api/mall4cloud_product/ua/spu/prod_info*', (route) =>
    route.fulfill({
      json: success({
        ...detail,
        spuId: products[0].spuId,
        name: products[0].spuName,
        shopId: '77',
        shopName: '合成商品店',
        mainImgUrl: photo,
        imgUrls: photo,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_product/ua/spu/100/reviews*', (route) =>
    route.fulfill({
      json: success({
        list: [
          {
            reviewId: '501',
            spuId: '100',
            nickname: '匿名用户',
            avatarUrl: null,
            rating: 5,
            content: '商品符合预期。',
            images: [reviewPhoto],
            appendContent: null,
            appendImages: [],
            appendCreatedAt: null,
            merchantReply: null,
            createdAt: '2026-12-20T04:00:00Z',
            likeCount: 0,
            liked: false,
          },
        ],
        total: 1,
        pageNum: 1,
        pageSize: 10,
        pages: 1,
      }),
    }),
  )
}

async function touch(control: Locator) {
  await expect(control).toBeVisible()
  await control.evaluate((node) =>
    node.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }),
  )
  await control.tap()
}

async function expectRestoredFocus(page: Page, trigger: Locator) {
  await expect.poll(() => trigger.evaluate((node) => document.activeElement === node)).toBe(true)
  await expect
    .poll(() =>
      page.evaluate(() => !document.documentElement.classList.contains('consumer-dialog-open')),
    )
    .toBe(true)
}

test('older Safari fallback opens the product specification dialog and restores focus on close', async ({
  page,
}) => {
  await setupWithoutNativeDialog(page)
  await page.goto('/products/100')
  expect(await page.evaluate(() => typeof HTMLDialogElement.prototype.showModal)).toBe('undefined')
  expect(await page.evaluate(() => typeof HTMLDialogElement.prototype.close)).toBe('undefined')

  const trigger = page.locator('.xd-spec-trigger')
  const dialog = page.getByRole('dialog', { name: '选择规格' })
  await touch(trigger)
  await expect(dialog).toBeVisible()
  await expect(dialog.getByRole('button', { name: '关闭规格' })).toBeFocused()
  await expect(page.locator('.consumer-dialog-shade')).toBeVisible()

  await touch(dialog.getByRole('button', { name: '关闭规格' }))
  await expect(dialog).toBeHidden()
  await expectRestoredFocus(page, trigger)
})

test('older Safari fallback supports product photo and public review previews', async ({
  page,
}) => {
  await setupWithoutNativeDialog(page)
  await page.goto('/products/100')
  const photoTrigger = page.getByRole('button', { name: '查看商品大图' })
  const photoDialog = page.getByRole('dialog', { name: '商品大图' })
  await touch(photoTrigger)
  await expect(photoDialog).toBeVisible()
  await expect(photoDialog.getByRole('img')).toHaveAttribute('src', photo)
  await touch(photoDialog.getByRole('button', { name: '关闭大图' }))
  await expect(photoDialog).toBeHidden()
  await expectRestoredFocus(page, photoTrigger)

  await touch(page.getByRole('button', { name: '查看全部评价' }))
  const reviewTrigger = page.getByRole('button', { name: '预览评价图片 1' })
  const reviewDialog = page.getByRole('dialog', { name: '晒单大图' })
  await touch(reviewTrigger)
  await expect(reviewDialog).toBeVisible()
  await expect(reviewDialog.getByRole('img')).toHaveAttribute('src', reviewPhoto)
  await touch(reviewDialog.getByRole('button', { name: '关闭' }))
  await expect(reviewDialog).toBeHidden()
  await expectRestoredFocus(page, reviewTrigger)
})
