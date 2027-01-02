import { expect, test } from '@playwright/test'
import { detail, failure, fixtures, success } from './fixtures'

const addressRow = (overrides: Record<string, any> = {}) => ({
  addrId: '991',
  consignee: '合成收件人',
  mobile: '19900000004',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '合成地址一号',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  postCode: '',
  isDefault: 1,
  version: 2,
  unavailableReason: null,
  ...overrides,
})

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
    const negative = url.searchParams.get('ratingGroup') === 'NEGATIVE'
    return route.fulfill({
      json: success({
        list: [
          {
            reviewId: String(pageNum),
            spuId: '100',
            nickname: '买家',
            rating: negative ? 2 : 5,
            content: negative ? '带图差评' : pageNum === 1 ? '<b>真实评价</b>' : '第二页评价',
            images: [],
            createdAt: null,
            merchantReply: '感谢支持',
            appendContent: '使用后的补充',
            appendImages: [],
            appendCreatedAt: null,
            likeCount: 0,
            liked: false,
          },
        ],
        total: negative ? 1 : 11,
        pages: negative ? 1 : 2,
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
  await page.getByLabel('评价类型').selectOption('NEGATIVE')
  await expect(page.getByText('带图差评')).toBeVisible()
  expect(calls.at(-1)?.searchParams.get('ratingGroup')).toBe('NEGATIVE')
  expect(calls.at(-1)?.searchParams.get('pageNum')).toBe('1')
  expect(calls.at(-1)?.searchParams.get('hasImages')).toBe('true')
  await expect(page.getByRole('button', { name: '下一页', exact: true })).toHaveCount(0)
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
  const reviewAlert = page.getByRole('region', { name: '买家公开评价' }).getByRole('alert')
  await expect(reviewAlert).toContainText('评价暂时无法加载')
  release()
  await expect(reviewAlert).toContainText('评价暂时无法加载')
  failed = false
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await expect(page.getByText('暂无买家评价', { exact: true })).toBeVisible()
})

test('consumer address page supports region-cascaded CRUD and uses current server versions', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'address-user'))
  const writes: { method: string; path: string; body: any; query: URLSearchParams }[] = []
  let rows = [
    addressRow(),
    addressRow({
      addrId: '992',
      consignee: '备用收件人',
      mobile: '19900000005',
      area: '雁塔区',
      areaId: '610113',
      isDefault: 0,
      version: 5,
    }),
  ]
  const provinces = [{ areaId: '610000', parentId: '0', name: '陕西省', level: 0 }]
  const cities = [{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }]
  const districts = [
    { areaId: '610116', parentId: '610100', name: '长安区', level: 2 },
    { areaId: '610113', parentId: '610100', name: '雁塔区', level: 2 },
  ]
  await page.route(
    (url) => url.pathname.startsWith('/api/mall4cloud_user/'),
    async (route) => {
      const request = route.request()
      const url = new URL(request.url())
      const method = request.method()
      if (url.pathname.endsWith('/user_addr/list')) {
        await route.fulfill({ json: success(rows) })
      } else if (url.pathname.endsWith('/area/list_by_pid')) {
        const pid = url.searchParams.get('pid')
        await route.fulfill({
          json: success(pid === '0' ? provinces : pid === '610000' ? cities : districts),
        })
      } else if (url.pathname.endsWith('/user_addr') && method === 'POST') {
        const body = request.postDataJSON()
        writes.push({ method, path: url.pathname, body, query: url.searchParams })
        if (body.isDefault === 1)
          rows = rows.map((row) => ({ ...row, isDefault: 0, version: Number(row.version) + 1 }))
        const created = addressRow({
          addrId: '993',
          ...body,
          version: 1,
          unavailableReason: null,
          isDefault: rows.length === 0 ? 1 : body.isDefault,
        })
        rows = [...rows, created]
        await route.fulfill({ json: success(created) })
      } else if (url.pathname.endsWith('/user_addr') && method === 'PUT') {
        const body = request.postDataJSON()
        writes.push({ method, path: url.pathname, body, query: url.searchParams })
        const index = rows.findIndex((row) => row.addrId === body.addrId)
        if (index < 0 || Number(rows[index].version) !== body.version) {
          await route.fulfill({
            status: 409,
            json: failure('VERSION_CONFLICT', '地址已更新，请刷新后重试。'),
          })
          return
        }
        if (body.isDefault === 1)
          rows = rows.map((row, itemIndex) =>
            itemIndex !== index && row.isDefault === 1
              ? { ...row, isDefault: 0, version: Number(row.version) + 1 }
              : row,
          )
        const current = rows.find((row) => row.addrId === body.addrId)!
        const updated = addressRow({
          ...current,
          ...body,
          version: Number(current.version) + 1,
          unavailableReason: null,
        })
        rows = rows.map((row) => (row.addrId === body.addrId ? updated : row))
        await route.fulfill({ json: success(updated) })
      } else if (url.pathname.endsWith('/user_addr') && method === 'DELETE') {
        writes.push({ method, path: url.pathname, body: null, query: url.searchParams })
        const id = url.searchParams.get('addrId')
        const version = Number(url.searchParams.get('version'))
        const current = rows.find((row) => row.addrId === id)
        if (!current || current.isDefault === 1) {
          await route.fulfill({
            status: 409,
            json: failure('DEFAULT_ADDRESS_REQUIRED', '默认地址不能删除。'),
          })
        } else if (Number(current.version) !== version) {
          await route.fulfill({ status: 409, json: failure('VERSION_CONFLICT', '地址已更新。') })
        } else {
          rows = rows.filter((row) => row.addrId !== id)
          await route.fulfill({ json: success(null) })
        }
      } else {
        await route.continue()
      }
    },
  )
  await page.goto('/account/addresses?from=checkout')
  await expect(page.getByRole('heading', { name: '合成收件人' })).toBeVisible()
  await expect(page.getByText('默认地址', { exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '返回结算' })).toBeVisible()

  await page.getByRole('button', { name: '新增地址' }).click()
  await page.getByLabel('收货人').fill('新收件人')
  await page.getByLabel('手机号').fill('19900000006')
  await page.getByLabel('省份').selectOption('610000')
  await page.getByLabel('城市').selectOption('610100')
  await page.getByLabel('区县').selectOption('610116')
  await page.getByLabel('详细地址').fill('新建测试路 2 号')
  await page.getByRole('button', { name: '保存地址' }).click()
  await expect(page.getByRole('heading', { name: '新收件人' })).toBeVisible()
  expect(writes[0]).toMatchObject({
    method: 'POST',
    body: {
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
    },
  })
  expect(writes[0].body).not.toHaveProperty('version')
  expect(writes[0].body).not.toHaveProperty('addrId')

  const newCard = page.locator('article').filter({ hasText: '新收件人' })
  await newCard.getByRole('button', { name: '编辑' }).click()
  await page.getByLabel('收货人').fill('更新收件人')
  await page.getByRole('button', { name: '保存地址' }).click()
  await expect(page.getByRole('heading', { name: '更新收件人' })).toBeVisible()
  expect(writes.at(-1)?.body.version).toBe(1)

  const updatedCard = page.locator('article').filter({ hasText: '更新收件人' })
  await updatedCard.getByRole('button', { name: '设为默认' }).click()
  await expect(updatedCard.getByText('默认地址', { exact: true })).toBeVisible()
  expect(writes.at(-1)?.body.version).toBe(2)
  expect(writes.at(-1)?.body.isDefault).toBe(1)

  const priorDefault = page.locator('article').filter({ hasText: '合成收件人' })
  await priorDefault.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()
  await expect(priorDefault).toHaveCount(0)
  expect(writes.at(-1)?.method).toBe('DELETE')
  expect(writes.at(-1)?.query.get('version')).toBe('3')
  await expect(updatedCard.getByRole('button', { name: '删除' })).toHaveCount(0)
})

test('address version conflict reloads current state and requires reopening before another write', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'address-user'))
  let row = addressRow({ version: 7 })
  let updates = 0
  await page.route(
    (url) => url.pathname.startsWith('/api/mall4cloud_user/'),
    async (route) => {
      const request = route.request()
      const url = new URL(request.url())
      if (url.pathname.endsWith('/user_addr/list')) {
        await route.fulfill({ json: success([row]) })
      } else if (url.pathname.endsWith('/area/list_by_pid')) {
        const pid = url.searchParams.get('pid')
        const areaRows =
          pid === '0'
            ? [{ areaId: '610000', parentId: '0', name: '陕西省', level: 0 }]
            : pid === '610000'
              ? [{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }]
              : [{ areaId: '610116', parentId: '610100', name: '长安区', level: 2 }]
        await route.fulfill({ json: success(areaRows) })
      } else if (url.pathname.endsWith('/user_addr') && request.method() === 'PUT') {
        updates++
        expect(request.postDataJSON().version).toBe(7)
        row = addressRow({ ...row, consignee: '并发修改后的姓名', version: 8 })
        await route.fulfill({ status: 409, json: failure('VERSION_CONFLICT', '地址版本已变化。') })
      } else {
        await route.continue()
      }
    },
  )
  await page.goto('/account/addresses')
  const card = page.locator('article').filter({ hasText: '合成收件人' })
  await card.getByRole('button', { name: '编辑' }).click()
  await page.getByLabel('收货人').fill('用户待保存修改')
  await page.getByRole('button', { name: '保存地址' }).click()
  await expect(page.getByRole('status')).toContainText('已刷新')
  await expect(page.getByRole('heading', { name: '并发修改后的姓名' })).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(updates).toBe(1)
})

test('switching address editors during region loading preserves the second address selection', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'address-user'))
  const rows = [
    addressRow(),
    addressRow({
      addrId: '992',
      consignee: '第二位收件人',
      area: '雁塔区',
      areaId: '610113',
      isDefault: 0,
      version: 9,
    }),
  ]
  let firstStarted = () => {}
  let secondStarted = () => {}
  let releaseFirst = () => {}
  let releaseSecond = () => {}
  const firstRequest = new Promise<void>((resolve) => {
    firstStarted = resolve
  })
  const secondRequest = new Promise<void>((resolve) => {
    secondStarted = resolve
  })
  const firstGate = new Promise<void>((resolve) => {
    releaseFirst = resolve
  })
  const secondGate = new Promise<void>((resolve) => {
    releaseSecond = resolve
  })
  let provinces = 0
  const writes: Record<string, unknown>[] = []
  await page.route(
    (url) => url.pathname.startsWith('/api/mall4cloud_user/'),
    async (route) => {
      const request = route.request(),
        url = new URL(request.url())
      if (url.pathname.endsWith('/user_addr/list')) {
        await route.fulfill({ json: success(rows) })
      } else if (url.pathname.endsWith('/area/list_by_pid')) {
        const pid = url.searchParams.get('pid')
        if (pid === '0') {
          provinces++
          if (provinces === 1) {
            firstStarted()
            await firstGate
          }
          if (provinces === 2) {
            secondStarted()
            await secondGate
          }
        }
        const areas =
          pid === '0'
            ? [{ areaId: '610000', parentId: '0', name: '陕西省', level: 0 }]
            : pid === '610000'
              ? [{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }]
              : [
                  { areaId: '610116', parentId: '610100', name: '长安区', level: 2 },
                  { areaId: '610113', parentId: '610100', name: '雁塔区', level: 2 },
                ]
        try {
          await route.fulfill({ json: success(areas) })
        } catch {
          /* The first editor's region request has been cancelled. */
        }
      } else if (url.pathname.endsWith('/user_addr') && request.method() === 'PUT') {
        const body = request.postDataJSON()
        writes.push(body)
        await route.fulfill({ json: success(addressRow({ ...body, version: body.version + 1 })) })
      } else await route.continue()
    },
  )
  await page.goto('/account/addresses')
  await page
    .locator('article')
    .filter({ hasText: '合成收件人' })
    .getByRole('button', { name: '编辑', exact: true })
    .click()
  await firstRequest
  try {
    await page
      .locator('article')
      .filter({ hasText: '第二位收件人' })
      .getByRole('button', { name: '编辑', exact: true })
      .click()
    await secondRequest
    releaseFirst()
    await page.evaluate(
      () =>
        new Promise<void>((resolve) =>
          requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
        ),
    )
    releaseSecond()
    await expect(page.getByLabel('收货人', { exact: true })).toHaveValue('第二位收件人')
    await expect(page.getByLabel('省份', { exact: true })).toHaveValue('610000')
    await expect(page.getByLabel('城市', { exact: true })).toHaveValue('610100')
    await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610113')
    await page.getByRole('button', { name: '保存地址', exact: true }).click()
    await expect.poll(() => writes.length).toBe(1)
    expect(writes[0]).toMatchObject({
      addrId: '992',
      version: 9,
      provinceId: '610000',
      cityId: '610100',
      areaId: '610113',
    })
  } finally {
    releaseFirst()
    releaseSecond()
  }
})

test('an unknown address write stays blocked through failed reads and reload until the list is checked', async ({
  page,
}) => {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'address-user'))
  let rows = [addressRow()]
  let listFails = false
  let writes = 0
  await page.route(
    (url) => url.pathname.startsWith('/api/mall4cloud_user/'),
    async (route) => {
      const request = route.request(),
        url = new URL(request.url())
      if (url.pathname.endsWith('/user_addr/list')) {
        await route.fulfill(
          listFails
            ? { status: 503, json: failure('SERVICE_UNAVAILABLE', '暂时无法读取地址') }
            : { json: success(rows) },
        )
      } else if (url.pathname.endsWith('/area/list_by_pid')) {
        const pid = url.searchParams.get('pid')
        await route.fulfill({
          json: success(
            pid === '0'
              ? [{ areaId: '610000', parentId: '0', name: '陕西省', level: 0 }]
              : pid === '610000'
                ? [{ areaId: '610100', parentId: '610000', name: '西安市', level: 1 }]
                : [{ areaId: '610116', parentId: '610100', name: '长安区', level: 2 }],
          ),
        })
      } else if (url.pathname.endsWith('/user_addr') && request.method() === 'POST') {
        writes++
        rows = [...rows, addressRow({ ...request.postDataJSON(), addrId: '993', version: 1 })]
        listFails = true
        await route.abort('failed')
      } else await route.continue()
    },
  )
  await page.goto('/account/addresses')
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  await page.getByLabel('收货人', { exact: true }).fill('待核对收件人')
  await page.getByLabel('手机号', { exact: true }).fill('19900000006')
  await page.getByLabel('省份', { exact: true }).selectOption('610000')
  await page.getByLabel('城市', { exact: true }).selectOption('610100')
  await page.getByLabel('区县', { exact: true }).selectOption('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('新建测试路 2 号')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(
    page.getByText('写入结果仍未核对，地址刷新失败；请继续查询，暂不能再次写入。', { exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: '已核对，继续操作', exact: true })).toBeDisabled()
  expect(writes).toBe(1)
  await page.reload()
  await expect(page.getByRole('button', { name: '已核对，继续操作', exact: true })).toBeDisabled()
  const markers = await page.evaluate(() =>
    Object.entries(sessionStorage).filter(([key]) => key.includes('address.writeUnconfirmed.')),
  )
  expect(markers).toHaveLength(1)
  expect(markers[0][1]).toBe('1')
  expect(markers[0][0]).not.toContain('address-user')

  listFails = false
  await page.getByRole('button', { name: '查询地址列表', exact: true }).click()
  await expect(page.getByRole('heading', { name: '待核对收件人', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '已核对，继续操作', exact: true }).click()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
  expect(writes).toBe(1)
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
              provinceId: null,
              cityId: null,
              areaId: null,
              postCode: '',
              isDefault: 1,
              version: 1,
              unavailableReason: '历史地址未保存完整地区ID，请核对并更新地址',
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
            provinceId: '610000',
            cityId: '610100',
            areaId: '610116',
            postCode: '',
            isDefault: 1,
            version: 2,
            unavailableReason: null,
          },
        ]),
      })
  })
  await page.goto('/account/addresses')
  await expect.poll(() => firstSeen).toBe(true)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page).toHaveURL(/\/$/)
  await page.getByRole('banner').getByRole('link', { name: '收货地址', exact: true }).click()
  await expect(page).toHaveURL(/login/)
  await page.getByLabel('手机号').fill('19900000002')
  await page.getByLabel('密码', { exact: true }).fill('Morrow7abcdef')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '当前收件人' })).toBeVisible()
  release()
  await expect(page.getByRole('heading', { name: '上一位收件人' })).toHaveCount(0)
})

for (const width of [320, 1440])
  test(`new public pages fit ${width}px`, async ({ page }, testInfo) => {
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
    await page.screenshot({ path: testInfo.outputPath(`shop-${width}.png`), fullPage: true })
  })
