import { expect, test } from '@playwright/test'
import { detail, fixtures, success } from './fixtures'

test('shop search and pagination remain scoped to the requested shop and survive back navigation', async ({
  page,
}) => {
  await fixtures(page)
  const calls: URL[] = []
  await page.route('**/api/mall4cloud_multishop/ua/shop_detail/head_info*', (route) =>
    route.fulfill({
      json: success({ shopId: '77', shopName: '真实店铺', shopStatus: 1, intro: '本店介绍' }),
    }),
  )
  await page.route('**/api/mall4cloud_search/ua/search/simple_page*', (route) => {
    const url = new URL(route.request().url())
    calls.push(url)
    return route.fulfill({
      json: success({
        list: [
          {
            spus: [
              {
                spuId: '100',
                shopId: '77',
                spuName: '本店水杯',
                priceFee: 2990,
                mainImgUrl: '',
                hasStock: true,
              },
            ],
          },
        ],
        total: 21,
        pages: 2,
      }),
    })
  })
  await page.goto('/shops/77')
  await expect(page.getByRole('heading', { name: '真实店铺' })).toBeVisible()
  await page.getByLabel('搜索本店商品').fill('水杯')
  await page.getByRole('button', { name: '搜索本店', exact: true }).click()
  await expect(page).toHaveURL(/keyword=/)
  await page.getByRole('link', { name: '下一页' }).click()
  await expect(page).toHaveURL(/page=2/)
  await page.goBack()
  await expect(page.getByLabel('搜索本店商品')).toHaveValue('水杯')
  await expect(page.getByRole('link', { name: '本店水杯' })).toBeVisible()
  expect(calls.every((url) => url.searchParams.get('shopId') === '77')).toBe(true)
})

test('closed shops do not fetch merchandise, and foreign shop products fail closed', async ({
  page,
}) => {
  await fixtures(page)
  let status = 0,
    searches = 0
  await page.route('**/api/mall4cloud_multishop/ua/shop_detail/head_info*', (route) =>
    route.fulfill({
      json: success(status ? { shopId: '77', shopStatus: 1, shopName: '本店' } : { shopStatus: 0 }),
    }),
  )
  await page.route('**/api/mall4cloud_search/ua/search/simple_page*', (route) => {
    searches++
    return route.fulfill({
      json: success({
        list: [
          {
            spus: [
              { spuId: '100', shopId: '88', spuName: '别店商品', hasStock: true, priceFee: 1 },
            ],
          },
        ],
        total: 1,
        pages: 1,
      }),
    })
  })
  await page.goto('/shops/77')
  await expect(page.getByText('店铺暂未营业', { exact: true })).toBeVisible()
  expect(searches).toBe(0)
  status = 1
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('店铺暂时无法查看')
  await expect(page.getByText('别店商品', { exact: true })).toHaveCount(0)
})

test('public reviews paginate and filter with literal text, followups and merchant replies', async ({
  page,
}) => {
  await fixtures(page)
  const calls: URL[] = []
  await page.route('**/api/mall4cloud_product/ua/spu/100/reviews*', (route) => {
    const url = new URL(route.request().url())
    calls.push(url)
    const pageNum = Number(url.searchParams.get('pageNum'))
    return route.fulfill({
      json: success({
        list: [
          {
            reviewId: String(pageNum),
            spuId: '100',
            nickname: '买家',
            rating: 5,
            content: pageNum === 1 ? '<b>真实评价</b>' : '第二页评价',
            images: [],
            createdAt: null,
            merchantReply: '感谢支持',
            appendContent: '使用后的补充',
            appendImages: [],
            appendCreatedAt: null,
          },
        ],
        total: 11,
        pages: 2,
        pageNum,
        pageSize: 10,
      }),
    })
  })
  await page.goto('/products/100')
  await page.getByRole('button', { name: '买家评价', exact: true }).click()
  await expect(page.getByText('<b>真实评价</b>', { exact: true })).toBeVisible()
  await expect(page.getByText('感谢支持', { exact: true })).toBeVisible()
  await expect(page.getByText('使用后的补充', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一页', exact: true }).click()
  await expect(page.getByText('第二页评价', { exact: true })).toBeVisible()
  await page.getByLabel('只看有图').check()
  await expect(page.getByText('<b>真实评价</b>', { exact: true })).toBeVisible()
  await page.getByLabel('评价排序').selectOption('RATING_ASC')
  await expect.poll(() => calls.at(-1)?.searchParams.get('sort')).toBe('RATING_ASC')
  expect(calls.at(-1)?.searchParams.get('pageNum')).toBe('1')
  expect(calls.at(-1)?.searchParams.get('hasImages')).toBe('true')
})

test('late reviews cannot replace a different product and errors can retry', async ({ page }) => {
  await fixtures(page)
  await page.route('**/api/mall4cloud_product/ua/spu/prod_info*', (route) =>
    route.fulfill({
      json: success({ ...detail, spuId: new URL(route.request().url()).searchParams.get('spuId') }),
    }),
  )
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let seen = false
  await page.route('**/api/mall4cloud_product/ua/spu/100/reviews*', async (route) => {
    seen = true
    await pending
    await route
      .fulfill({ json: success({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 10 }) })
      .catch(() => {})
  })
  let failed = true
  await page.route('**/api/mall4cloud_product/ua/spu/101/reviews*', (route) =>
    failed
      ? route.fulfill({ status: 503, body: '' })
      : route.fulfill({
          json: success({ list: [], total: 0, pages: 0, pageNum: 1, pageSize: 10 }),
        }),
  )
  await page.goto('/products/100')
  await page.getByRole('button', { name: '买家评价', exact: true }).click()
  await expect.poll(() => seen).toBe(true)
  await page.goto('/products/101')
  await page.getByRole('button', { name: '买家评价', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('评价暂时无法加载')
  release()
  await expect(page.getByRole('alert')).toContainText('评价暂时无法加载')
  failed = false
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await expect(page.getByText('暂无买家评价', { exact: true })).toBeVisible()
})

test('addresses require authentication and expose management without unsolicited writes', async ({
  page,
}) => {
  await fixtures(page)
  await page.goto('/account/addresses?from=checkout')
  await expect(page).toHaveURL(/login/)
  await page.evaluate(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  const writes: string[] = []
  page.on('request', (r) => {
    if (r.url().includes('/user_addr') && r.method() !== 'GET') writes.push(r.method())
  })
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({
      json: success([
        {
          addrId: '991',
          consignee: '合成收件人',
          mobile: '19900000004',
          province: '陕西省',
          city: '西安市',
          area: '长安区',
          addr: '合成地址一号',
          isDefault: 1,
          provinceId: null,
          cityId: null,
          areaId: null,
          postCode: '',
          version: 1,
          unavailableReason: null,
        },
      ]),
    }),
  )
  await page.goto('/account/addresses?from=checkout')
  await expect(page.getByRole('heading', { name: '合成收件人' })).toBeVisible()
  await expect(page.getByText('默认地址', { exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '返回结算' })).toBeVisible()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
  await expect(page.getByRole('button', { name: '删除', exact: true })).toHaveCount(0)
  expect(writes).toEqual([])
})

test('a pending address response cannot cross logout and a new login', async ({ page }) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'account-a'))
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let firstSeen = false
  await page.route('**/api/mall4cloud_user/user_addr/list', async (route) => {
    if (route.request().headers().authorization === 'account-a') {
      firstSeen = true
      await pending
      await route
        .fulfill({
          json: success([
            {
              addrId: '1',
              consignee: '上一位收件人',
              mobile: '19900000001',
              province: '省',
              city: '市',
              area: '区',
              addr: '旧地址',
              isDefault: 1,
              provinceId: null,
              cityId: null,
              areaId: null,
              postCode: '',
              version: 1,
              unavailableReason: null,
            },
          ]),
        })
        .catch(() => {})
    } else
      await route.fulfill({
        json: success([
          {
            addrId: '2',
            consignee: '当前收件人',
            mobile: '19900000002',
            province: '省',
            city: '市',
            area: '区',
            addr: '新地址',
            isDefault: 1,
            provinceId: null,
            cityId: null,
            areaId: null,
            postCode: '',
            version: 1,
            unavailableReason: null,
          },
        ]),
      })
  })
  await page.goto('/account/addresses')
  await expect.poll(() => firstSeen).toBe(true)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page).toHaveURL(/\/$/)
  await page.getByRole('link', { name: '收货地址', exact: true }).click()
  await expect(page).toHaveURL(/login/)
  await page.getByLabel('手机号').fill('19900000002')
  await page.getByLabel('密码', { exact: true }).fill('Morrow7abcdef')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '当前收件人' })).toBeVisible()
  release()
  await expect(page.getByRole('heading', { name: '上一位收件人' })).toHaveCount(0)
})

for (const width of [320, 1440])
  test(`new public pages fit ${width}px`, async ({ page }) => {
    await fixtures(page)
    await page.setViewportSize({ width, height: 900 })
    await page.route('**/api/mall4cloud_multishop/ua/shop_detail/head_info*', (route) =>
      route.fulfill({
        json: success({
          shopId: '77',
          shopName: '名称很长的课程与学习用品专营店'.repeat(3),
          shopStatus: 1,
          intro: '介绍'.repeat(100),
        }),
      }),
    )
    await page.route('**/api/mall4cloud_search/ua/search/simple_page*', (route) =>
      route.fulfill({ json: success({ list: [], total: 0, pages: 0 }) }),
    )
    await page.goto('/shops/77')
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
      .toBe(true)
    await page.screenshot({ path: `test-results/visual/round15/shop-${width}.png`, fullPage: true })
  })
