import { test, expect, type Page } from '@playwright/test'
import { fixtures, success } from './fixtures'

test.use({ isMobile: true, hasTouch: true, viewport: { width: 390, height: 844 } })

const endpoint = '**/api/mall4cloud_product/ua/spu/100/reviews*'
const review = (id: number) => ({
  reviewId: String(id),
  spuId: '100',
  nickname: id === 1 ? '匿名用户' : '买家' + id,
  avatarUrl: id === 1 ? '/review-media/private.svg' : '/review-media/avatar.svg',
  rating: id > 9 ? 2 : 5,
  content:
    id === 1 ? '商品很好。\n' + '长文'.repeat(60) + 'x'.repeat(140) + '🙂' : '晒单第' + id + '件',
  images: id === 1 ? ['/review-media/main.svg', '/review-media/other.svg'] : [],
  appendContent: id === 1 ? '一周后追评' : null,
  appendImages: id === 1 ? ['/review-media/update.svg'] : [],
  merchantReply: id === 1 ? '商家答复' + 'R'.repeat(140) : null,
  createdAt: '2027-01-01T12:00:00Z',
  appendCreatedAt: id === 1 ? '2027-01-08T12:00:00Z' : null,
  likeCount: 0,
  liked: false,
})
const rows = Array.from({ length: 11 }, (_, index) => review(index + 1))
const reviews = (page: Page) => page.getByRole('region', { name: '买家公开评价' })
const more = (page: Page) => reviews(page).getByRole('button', { name: '加载更多', exact: true })

async function setup(page: Page, failSecondImage = false) {
  await fixtures(page)
  const calls: URLSearchParams[] = []
  const images: string[] = []
  const state = {
    failNextPage: false,
    failSecondImage,
    hold: undefined as Promise<void> | undefined,
  }
  await page.route('**/review-media/*.svg', (route) => {
    const path = new URL(route.request().url()).pathname
    images.push(path)
    if (path.endsWith('/other.svg') && state.failSecondImage)
      return route.fulfill({ status: 404, headers: { 'Cache-Control': 'no-store' }, body: '' })
    return route.fulfill({
      contentType: 'image/svg+xml',
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="640" height="360"><rect width="640" height="360" fill="peachpuff"/></svg>',
    })
  })
  await page.route(endpoint, async (route) => {
    const params = new URL(route.request().url()).searchParams
    calls.push(params)
    const pageNum = Number(params.get('pageNum'))
    const group = params.get('ratingGroup')
    if (pageNum === 2) {
      if (state.failNextPage) return route.fulfill({ status: 503, body: '' })
      if (state.hold) await state.hold
    }
    const selected = rows.filter((row) => {
      if (params.get('hasImages') === 'true' && !row.images.length) return false
      return group === 'POSITIVE'
        ? row.rating >= 4
        : group === 'NEGATIVE'
          ? row.rating < 3
          : group === 'NEUTRAL'
            ? row.rating === 3
            : true
    })
    // Simulate a moving page boundary: page 2 repeats the final row of page 1.
    await route
      .fulfill({
        json: success({
          list: pageNum === 1 ? selected.slice(0, 10) : selected.slice(9),
          total: selected.length,
          pages: Math.ceil(selected.length / 10),
          pageNum,
          pageSize: 10,
        }),
      })
      .catch(() => {})
  })
  await page.goto('/products/100')
  await page.getByRole('button', { name: '查看全部评价' }).tap()
  await expect(reviews(page).getByText('匿名用户', { exact: true })).toBeVisible()
  return { state, calls, images }
}

test('320px review pages append once, retain previous rows on failure and reset filters', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 568 })
  const { state, calls } = await setup(page)
  const list = reviews(page)
  const entries = list.locator('.review-entry')
  await expect(entries).toHaveCount(10)
  await expect(list.getByText('81.8%')).toBeVisible()
  expect(calls[0].get('pageNum')).toBe('1')
  expect(calls[0].get('sort')).toBe('LATEST')
  expect(calls[0].has('ratingGroup')).toBe(false)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  expect((await more(page).boundingBox())!.height).toBeGreaterThanOrEqual(44)
  state.failNextPage = true
  await more(page).tap()
  await expect(list.getByRole('alert')).toContainText('更多评价加载失败')
  await expect(entries).toHaveCount(10)
  state.failNextPage = false
  await list.getByRole('button', { name: '重试加载' }).tap()
  await expect(entries).toHaveCount(11)
  await expect(list.getByText('晒单第10件', { exact: true })).toHaveCount(1)
  await expect(list.getByText('晒单第11件', { exact: true })).toBeVisible()
  expect(calls.filter((c) => c.get('pageNum') === '2')).toHaveLength(2)
  await expect(more(page)).toHaveCount(0)
  await page.getByLabel('评价类型').selectOption('NEGATIVE')
  await expect(entries).toHaveCount(2)
  await expect(list.getByText('匿名用户', { exact: true })).toHaveCount(0)
  await page.getByLabel('只看有图').tap()
  await expect(list.getByText('暂无符合条件的评价')).toBeVisible()
  await page.getByLabel('评价类型').selectOption('')
  await expect(entries).toHaveCount(1)
  await page.getByLabel('评价排序').selectOption('RATING_ASC')
  await expect.poll(() => calls.at(-1)?.get('sort')).toBe('RATING_ASC')
  expect(calls.at(-1)?.get('hasImages')).toBe('true')
  expect(calls.at(-1)?.get('pageNum')).toBe('1')
  await expect(list.getByText('81.8%')).toBeVisible()
})

test('review image preview keeps anonymous media private and supports retry, close and follow-up photos', async ({
  page,
}) => {
  const { state, images } = await setup(page, true)
  const list = reviews(page)
  await expect(list.getByText('一周后追评')).toBeVisible()
  await expect(list.getByText(/^商家答复/)).toBeVisible()
  await expect(
    list.locator('.review-entry').first().getByRole('img', { name: '买家头像' }),
  ).toHaveCount(0)
  await expect(
    list.locator('.review-entry').nth(1).getByRole('img', { name: '买家头像' }),
  ).toHaveAttribute('src', '/review-media/avatar.svg')
  expect(images).not.toContain('/review-media/private.svg')
  await list.getByRole('button', { name: '预览评价图片 1' }).tap()
  const dialog = page.getByRole('dialog', { name: '晒单大图' })
  await expect(dialog.getByRole('img')).toHaveAttribute('src', '/review-media/main.svg')
  await dialog.getByRole('button', { name: '下一张' }).tap()
  await expect(dialog.getByRole('alert')).toContainText('图片加载失败')
  state.failSecondImage = false
  await dialog.getByRole('button', { name: '重新加载图片' }).tap()
  await expect(dialog.getByRole('img')).toHaveAttribute('src', '/review-media/other.svg')
  // WebKit reports SVG width at the rendered viewport, Chromium uses its intrinsic size.
  expect(
    await dialog.locator('img').evaluate(async (img: HTMLImageElement) => {
      await img.decode()
      return img.naturalWidth > 0 && img.naturalHeight > 0
    }),
  ).toBe(true)
  await dialog.getByRole('button', { name: '上一张' }).tap()
  await expect(dialog.getByText('1 / 2')).toBeVisible()
  await dialog.getByRole('button', { name: '关闭' }).tap()
  await expect(dialog).toHaveCount(0)
  await list.getByRole('button', { name: '预览追评图片 1' }).tap()
  await expect(dialog.getByRole('img')).toHaveAttribute('src', '/review-media/update.svg')
  await expect(dialog.getByRole('button', { name: '下一张' })).toHaveCount(0)
  await dialog.getByRole('button', { name: '关闭' }).tap()
  await expect(dialog).toHaveCount(0)
})

test('filter change discards a delayed append and blocks duplicate loading', async ({ page }) => {
  const { state, calls } = await setup(page)
  let release!: () => void
  state.hold = new Promise<void>((resolve) => {
    release = resolve
  })
  await more(page).tap()
  try {
    const pending = reviews(page).getByRole('navigation', { name: '评价翻页' }).getByRole('button')
    await expect(pending).toBeDisabled()
    await expect(pending).toHaveText('加载中…')
    await page.getByLabel('评价类型').selectOption('NEUTRAL')
    await expect(reviews(page).getByText('暂无符合条件的评价')).toBeVisible()
  } finally {
    release()
  }
  await page.getByLabel('评价类型').selectOption('POSITIVE')
  await expect(reviews(page).locator('.review-entry')).toHaveCount(9)
  expect(calls.filter((c) => c.get('pageNum') === '2')).toHaveLength(1)
  await expect(reviews(page).getByText('晒单第11件')).toHaveCount(0)
})

test('login returns to published reviews and a like does not clear earlier pages', async ({
  page,
}) => {
  const { calls } = await setup(page)
  const list = reviews(page)
  await list.getByRole('button', { name: '点赞 0', exact: true }).first().tap()
  await expect(page.locator('#account')).toBeVisible()
  expect(new URL(page.url()).searchParams.get('redirect')).toBe('/products/100?reviews=detail')
  await page.locator('#account').fill('19900000005')
  await page.locator('#password').fill('Example#123')
  await page.getByRole('button', { name: '登录', exact: true }).tap()
  await expect(page).toHaveURL('/products/100?reviews=detail')
  await more(page).tap()
  await expect(list.locator('.review-entry')).toHaveCount(11)
  const count = calls.length
  let likes = 0
  await page.route('**/api/mall4cloud_product/a/reviews/11/like', (route) => {
    likes++
    if (likes > 1) return route.fulfill({ status: 503, body: '' })
    return route.fulfill({ json: success({ reviewId: '11', liked: true, likeCount: 1 }) })
  })
  const last = list.locator('.review-entry').last()
  await last.getByRole('button', { name: '点赞 0', exact: true }).tap()
  await expect(last.getByRole('button', { name: '取消点赞 1' })).toBeVisible()
  await last.getByRole('button', { name: '取消点赞 1' }).tap()
  await expect(list.getByRole('status')).toBeVisible()
  await expect(list.locator('.review-entry')).toHaveCount(11)
  await expect(last.getByRole('button', { name: '取消点赞 1' })).toBeVisible()
  expect(calls).toHaveLength(count)
  expect(likes).toBe(2)
})

test('overall rating uses all published rows and an unavailable count does not block reviews', async ({
  page,
}) => {
  await fixtures(page)
  let partial = false,
    extraReads = 0
  await page.route(endpoint, async (route) => {
    if (new URL(route.request().url()).searchParams.get('ratingGroup') === 'POSITIVE') {
      extraReads++
      return route.fulfill({ status: 503, body: '' })
    }
    return route.fulfill({
      json: success({
        list: partial ? rows.slice(0, 10) : [rows[0], rows[10]],
        total: partial ? 11 : 2,
        pages: partial ? 2 : 1,
        pageNum: 1,
        pageSize: 10,
      }),
    })
  })
  await page.goto('/products/100?reviews=detail')
  await expect(reviews(page).getByText('50%')).toBeVisible()
  expect(extraReads).toBe(0)
  partial = true
  await page.reload()
  await expect(reviews(page).locator('.review-entry')).toHaveCount(10)
  await expect.poll(() => extraReads).toBe(1)
  await expect(reviews(page).getByText(/商品好评率/)).toHaveCount(0)
  await expect(more(page)).toBeEnabled()
})

test('swiping a review photo horizontally changes images @cdp', async ({ page }) => {
  await setup(page)
  await reviews(page).getByRole('button', { name: '预览评价图片 1' }).tap()
  const dialog = page.getByRole('dialog', { name: '晒单大图' })
  await expect(dialog.getByRole('img')).toBeVisible()
  const session = await page.context().newCDPSession(page)
  try {
    await session.send('Input.dispatchTouchEvent', {
      type: 'touchStart',
      touchPoints: [{ x: 290, y: 380 }],
    })
    for (const x of [260, 200, 150, 100])
      await session.send('Input.dispatchTouchEvent', {
        type: 'touchMove',
        touchPoints: [{ x, y: 380 }],
      })
    await session.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    await expect(dialog.getByRole('img')).toHaveAttribute('src', '/review-media/other.svg')
  } finally {
    await session.detach()
  }
})
