import { expect, test, type Page } from '@playwright/test'
import { fixtures, failure, success } from './fixtures'

const row = {
  addrId: '991',
  consignee: '合成收件人',
  mobile: '19900000001',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '合成地址一号楼',
  postCode: '710100',
  isDefault: 1,
  version: 3,
  unavailableReason: null,
}
async function setup(page: Page, initial = [row]) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  const state = {
    rows: structuredClone(initial),
    writes: [] as { method: string; data: Record<string, unknown> | null; url: URL }[],
  }
  await page.route('**/api/mall4cloud_user/area/list_by_pid*', async (route) => {
    const pid = new URL(route.request().url()).searchParams.get('pid')
    const data =
      pid === '0'
        ? [
            { areaId: '610000', parentId: '0', name: '陕西省', level: 0 },
            { areaId: '620000', parentId: '0', name: '甘肃省', level: 0 },
          ]
        : pid === '610000'
          ? [{ areaId: '610100', parentId: pid, name: '西安市', level: 1 }]
          : pid === '620000'
            ? [{ areaId: '620100', parentId: pid, name: '兰州市', level: 1 }]
            : pid === '610100'
              ? [{ areaId: '610116', parentId: pid, name: '长安区', level: 2 }]
              : [{ areaId: '620102', parentId: pid, name: '城关区', level: 2 }]
    await route.fulfill({ json: success(data) })
  })
  await page.route('**/api/mall4cloud_user/user_addr**', async (route) => {
    const method = route.request().method(),
      url = new URL(route.request().url())
    if (method === 'GET') return route.fulfill({ json: success(state.rows) })
    const data = method === 'DELETE' ? null : route.request().postDataJSON()
    state.writes.push({ method, data, url })
    if (method === 'DELETE')
      state.rows = state.rows.filter((item) => item.addrId !== url.searchParams.get('addrId'))
    else {
      const old =
        method === 'PUT' ? state.rows.find((item) => item.addrId === data.addrId) : undefined
      const saved = {
        ...row,
        ...data,
        addrId: old?.addrId || '992',
        version: old ? old.version + 1 : 1,
        isDefault: state.rows.length === 0 ? 1 : data.isDefault,
      }
      if (saved.isDefault === 1)
        state.rows = state.rows.map((item) =>
          item.addrId !== saved.addrId && item.isDefault
            ? { ...item, isDefault: 0, version: item.version + 1 }
            : item,
        )
      state.rows = [...state.rows.filter((item) => item.addrId !== saved.addrId), saved]
      return route.fulfill({ json: success(saved) })
    }
    return route.fulfill({ json: success(null) })
  })
  await page.goto('/account/addresses?from=checkout')
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
  return state
}
async function fillNew(page: Page) {
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  await page.getByLabel('收货人', { exact: true }).fill('新收件人')
  await page.getByLabel('手机号', { exact: true }).fill('19900000002')
  await page.getByLabel('省份', { exact: true }).selectOption('610000')
  await page.getByLabel('城市', { exact: true }).selectOption('610100')
  await page.getByLabel('区县', { exact: true }).selectOption('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('合成地址二号楼')
}

test('create, edit, switch default and delete always use the latest version', async ({ page }) => {
  const state = await setup(page)
  await fillNew(page)
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(page.getByText('地址已保存。', { exact: true })).toBeVisible()
  expect(state.writes[0]).toMatchObject({
    method: 'POST',
    data: {
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      isDefault: 0,
      postCode: '',
    },
  })
  expect(state.writes[0]!.data).not.toHaveProperty('version')
  const added = page
    .locator('article')
    .filter({ has: page.getByRole('heading', { name: '新收件人', exact: true }) })
  await added.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610116')
  await page.getByLabel('详细地址', { exact: true }).fill('合成地址三号楼')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(added).toContainText('合成地址三号楼')
  expect(state.writes.at(-1)!.data).toMatchObject({ addrId: '992', version: 1 })
  await added.getByRole('button', { name: '设为默认', exact: true }).click()
  await expect(added.getByText('默认地址', { exact: true })).toBeVisible()
  expect(state.writes.at(-1)!.data).toMatchObject({ addrId: '992', version: 2, isDefault: 1 })
  const old = page
    .locator('article')
    .filter({ has: page.getByRole('heading', { name: '合成收件人', exact: true }) })
  await old.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '保留', exact: true }).click()
  expect(state.writes.filter((write) => write.method === 'DELETE')).toHaveLength(0)
  await old.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()
  await expect(old).toHaveCount(0)
  expect(state.writes.at(-1)!.url.searchParams.get('version')).toBe('4')
  await expect(added.getByRole('button', { name: '删除', exact: true })).toHaveCount(0)
})

test('invalid fields cannot write and changing province clears both lower levels', async ({
  page,
}) => {
  const state = await setup(page, [])
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(page.getByText('请输入11位有效手机号。', { exact: true })).toBeVisible()
  expect(state.writes).toHaveLength(0)
  await page.getByLabel('省份', { exact: true }).selectOption('610000')
  await page.getByLabel('城市', { exact: true }).selectOption('610100')
  await page.getByLabel('区县', { exact: true }).selectOption('610116')
  await page.getByLabel('省份', { exact: true }).selectOption('620000')
  await expect(page.getByLabel('城市', { exact: true })).toHaveValue('')
  await expect(page.getByLabel('区县', { exact: true })).toHaveValue('')
  await expect(page.getByLabel('区县', { exact: true })).toBeDisabled()
  await page.getByLabel('城市', { exact: true }).selectOption('620100')
  await expect(
    page.getByLabel('区县', { exact: true }).getByRole('option', { name: '城关区' }),
  ).toHaveCount(1)
  expect(state.writes).toHaveLength(0)
})

test('version conflict discards stale editor and reloads the server address', async ({ page }) => {
  const state = await setup(page)
  await page.route('**/api/mall4cloud_user/user_addr', async (route) => {
    state.rows = [{ ...row, version: 5, addr: '另一页面更新的地址' }]
    await route.fulfill({ status: 409, json: failure('VERSION_CONFLICT', '版本已改变') })
  })
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610116')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(
    page.getByText('地址已被更新，已刷新地址列表，请根据最新内容重新操作。', { exact: true }),
  ).toBeVisible()
  await expect(page.getByLabel('收货人', { exact: true })).toHaveCount(0)
  await expect(page.getByText(/另一页面更新的地址/)).toBeVisible()
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('详细地址', { exact: true })).toHaveValue('另一页面更新的地址')
})

test('lost create response survives reload and never automatically repeats the write', async ({
  page,
}) => {
  const state = await setup(page)
  let writes = 0
  await page.route('**/api/mall4cloud_user/user_addr', async (route) => {
    writes++
    state.rows.push({ ...row, ...route.request().postDataJSON(), addrId: '992', version: 1 })
    await route.abort('failed')
  })
  await fillNew(page)
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(page.getByRole('heading', { name: '操作结果尚未确认', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '新收件人', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeDisabled()
  await page.reload()
  await expect(page.getByRole('heading', { name: '操作结果尚未确认', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '查询地址列表', exact: true }).click()
  await expect(page.getByRole('button', { name: '已核对，继续操作', exact: true })).toBeEnabled()
  expect(writes).toBe(1)
  await page.getByRole('button', { name: '已核对，继续操作', exact: true }).click()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
})

test('region errors can retry, and wrong parent data cannot enter a write', async ({ page }) => {
  const state = await setup(page)
  let attempts = 0
  await page.route('**/api/mall4cloud_user/area/list_by_pid?pid=0', (route) => {
    attempts++
    return route.fulfill(
      attempts === 1
        ? { status: 503, json: failure('SERVICE_UNAVAILABLE', '地区暂不可用', 'UNKNOWN') }
        : { json: success([{ areaId: '610000', parentId: '0', level: 0, name: '陕西省' }]) },
    )
  })
  await page.getByRole('button', { name: '新增地址', exact: true }).click()
  await page.getByRole('button', { name: '重试加载省份', exact: true }).click()
  await page.getByLabel('省份', { exact: true }).selectOption('610000')
  await page.route('**/api/mall4cloud_user/area/list_by_pid?pid=610100', (route) =>
    route.fulfill({
      json: success([{ areaId: '610116', parentId: '620100', level: 2, name: '错误区县' }]),
    }),
  )
  await page.getByLabel('城市', { exact: true }).selectOption('610100')
  await expect(page.getByRole('button', { name: '重试加载区县', exact: true })).toBeVisible()
  await expect(
    page.getByLabel('区县', { exact: true }).getByRole('option', { name: '错误区县' }),
  ).toHaveCount(0)
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  expect(state.writes).toHaveLength(0)
})

test('historical missing regions require reselection before setting default', async ({ page }) => {
  const state = await setup(page, [
    {
      ...row,
      isDefault: 0,
      areaId: null as unknown as string,
      unavailableReason: '历史地区待补齐' as unknown as null,
    },
  ])
  await page.getByRole('button', { name: '设为默认', exact: true }).click()
  await expect(
    page.getByText('请先编辑此地址，补齐省、市、区县后再设为默认。', { exact: true }),
  ).toBeVisible()
  expect(state.writes).toHaveLength(0)
})

for (const width of [320, 390, 1440])
  test(`address editor remains operable at ${width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 950 })
    await setup(page)
    await fillNew(page)
    await page.getByLabel('邮编（选填）', { exact: true }).fill('710100')
    await expect(page.getByRole('button', { name: '保存地址', exact: true })).toBeEnabled()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    for (const field of ['收货人', '手机号', '省份', '城市', '区县', '详细地址', '邮编（选填）']) {
      const element = page.getByLabel(field, { exact: true })
      await expect(element).toBeVisible()
      expect(
        await element.evaluate((node) => parseFloat(getComputedStyle(node).fontSize)),
        `${field} at ${width}px`,
      ).toBeGreaterThanOrEqual(16)
    }
    if (width !== 390)
      await page.screenshot({
        path: testInfo.outputPath(`address-editor-${width}.png`),
        fullPage: true,
      })
  })

// Unknown writes remain gated even when the page was left before the response arrived.
test('leaving during a create keeps a read-before-retry gate on return', async ({ page }) => {
  const state = await setup(page)
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let writes = 0
  await page.route('**/api/mall4cloud_user/user_addr', async (route) => {
    writes++
    state.rows.push({ ...row, ...route.request().postDataJSON(), addrId: '992', version: 1 })
    await pending
    await route.fulfill({ json: success(state.rows.at(-1)) }).catch(() => {})
  })
  await fillNew(page)
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect.poll(() => writes).toBe(1)
  await page
    .getByRole('navigation', { name: '当前位置' })
    .getByRole('link', { name: '首页', exact: true })
    .click()
  await expect(page).toHaveURL(/\/$/)
  release()
  await page.getByRole('banner').getByRole('link', { name: '收货地址', exact: true }).click()
  await expect(page.getByRole('heading', { name: '操作结果尚未确认', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '新收件人', exact: true })).toBeVisible()
  expect(writes).toBe(1)
})

test('a late old-account update cannot modify the new account page or its recovery state', async ({
  page,
}) => {
  const state = await setup(page)
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let seen = false
  await page.route('**/api/mall4cloud_user/user_addr', async (route) => {
    seen = true
    await pending
    await route
      .fulfill({ json: success({ ...row, ...route.request().postDataJSON(), version: 4 }) })
      .catch(() => {})
  })
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610116')
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect.poll(() => seen).toBe(true)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  state.rows = [{ ...row, addrId: '995', consignee: '当前账号收件人' }]
  await expect(page).toHaveURL(/\/$/)
  await page.getByRole('banner').getByRole('link', { name: '收货地址', exact: true }).click()
  await page.getByLabel('手机号', { exact: true }).fill('19900000002')
  await page.getByLabel('密码', { exact: true }).fill('Morrow7abcdef')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '当前账号收件人', exact: true })).toBeVisible()
  release()
  await expect(page.getByRole('heading', { name: '合成收件人', exact: true })).toHaveCount(0)
  await expect(page.getByText('地址已保存。', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
})

test('malformed write success cannot be presented as saved', async ({ page }) => {
  await setup(page)
  await page.route('**/api/mall4cloud_user/user_addr', (route) =>
    route.fulfill({
      json: success({ ...row, ...route.request().postDataJSON(), addrId: '992', version: 0 }),
    }),
  )
  await fillNew(page)
  await page.getByRole('button', { name: '保存地址', exact: true }).click()
  await expect(page.getByRole('heading', { name: '操作结果尚未确认', exact: true })).toBeVisible()
  await expect(page.getByText('地址已保存。', { exact: true })).toHaveCount(0)
})
