import { expect, test, type Locator, type Page } from '@playwright/test'
import { failure, fixtures, success } from './fixtures'

test.use({ isMobile: true, hasTouch: true })

const initial = [
  {
    addrId: '991',
    consignee: '默认收件人',
    mobile: '19900000001',
    provinceId: '610000',
    cityId: '610100',
    areaId: '610116',
    province: '陕西省',
    city: '西安市',
    area: '长安区',
    addr: '测试路一号楼',
    postCode: '',
    isDefault: 1 as const,
    version: 3,
    unavailableReason: null,
  },
  {
    addrId: '992',
    consignee: '备用收件人',
    mobile: '19900000002',
    provinceId: '620000',
    cityId: '620100',
    areaId: '620102',
    province: '甘肃省',
    city: '兰州市',
    area: '城关区',
    addr: '测试路二号楼',
    postCode: '730100',
    isDefault: 0 as const,
    version: 7,
    unavailableReason: null,
  },
]

type Row = (typeof initial)[number]
type Write = { method: string; body: Record<string, unknown> | null; query: URLSearchParams }

async function setup(page: Page, rows: Row[] = structuredClone(initial)) {
  await fixtures(page)
  const key = test.info().config.metadata.standaloneConsumer
    ? 'morrow.consumer.accessToken'
    : 'morrow.accessToken'
  await page.addInitScript(
    (tokenKey) => sessionStorage.setItem(tokenKey, 'mobile-address-fixture'),
    key,
  )
  const state = { rows, writes: [] as Write[], rejectNextSave: false }
  await page.route('**/api/mall4cloud_user/area/list_by_pid*', async (route) => {
    const parentId = new URL(route.request().url()).searchParams.get('pid') || '0'
    const children =
      parentId === '0'
        ? [
            { areaId: '610000', parentId, name: '陕西省', level: 0 },
            { areaId: '620000', parentId, name: '甘肃省', level: 0 },
          ]
        : parentId === '610000'
          ? [{ areaId: '610100', parentId, name: '西安市', level: 1 }]
          : parentId === '620000'
            ? [{ areaId: '620100', parentId, name: '兰州市', level: 1 }]
            : parentId === '610100'
              ? [{ areaId: '610116', parentId, name: '长安区', level: 2 }]
              : [{ areaId: '620102', parentId, name: '城关区', level: 2 }]
    await route.fulfill({ json: success(children) })
  })
  await page.route('**/api/mall4cloud_user/user_addr**', async (route) => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    if (method === 'GET') return route.fulfill({ json: success(state.rows) })
    const body = method === 'DELETE' ? null : (request.postDataJSON() as Record<string, unknown>)
    state.writes.push({ method, body, query: url.searchParams })
    if ((method === 'POST' || method === 'PUT') && state.rejectNextSave) {
      state.rejectNextSave = false
      return route.fulfill({
        status: 422,
        json: failure('ADDRESS_INVALID', '请重新确认区县信息。'),
      })
    }
    if (method === 'DELETE') {
      state.rows = state.rows.filter((row) => row.addrId !== url.searchParams.get('addrId'))
      return route.fulfill({ json: success(null) })
    }
    if (!body) throw new Error('Address write body is required')
    if (method === 'PUT') {
      const current = state.rows.find((row) => row.addrId === body.addrId)
      if (!current || body.version !== current.version)
        return route.fulfill({ status: 409, json: failure('VERSION_CONFLICT', '地址版本已更新。') })
      const saved = { ...current, ...body, version: current.version + 1 } as Row
      if (saved.isDefault === 1)
        state.rows = state.rows.map((row) =>
          row.addrId === saved.addrId
            ? row
            : row.isDefault === 1
              ? { ...row, isDefault: 0, version: row.version + 1 }
              : row,
        )
      state.rows = state.rows.map((row) => (row.addrId === saved.addrId ? saved : row))
      return route.fulfill({ json: success(saved) })
    }
    const saved = {
      ...initial[0],
      ...body,
      addrId: '993',
      isDefault: state.rows.length === 0 ? 1 : body.isDefault,
      version: 1,
    } as Row
    state.rows = [...state.rows.filter((row) => row.addrId !== saved.addrId), saved]
    return route.fulfill({ json: success(saved) })
  })
  await page.goto('/account/addresses?from=checkout')
  await expect(page.getByRole('heading', { name: '收货地址', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '新增地址', exact: true })).toBeEnabled()
  return state
}

async function touch(control: Locator) {
  await expect(control).toBeEnabled()
  await control.evaluate((node) =>
    node.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }),
  )
  const targetable = await control.evaluate((node) => {
    const box = node.getBoundingClientRect()
    const hit = document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2)
    return {
      ok:
        Math.round(box.width) >= 44 &&
        Math.round(box.height) >= 44 &&
        !!hit &&
        (hit === node || node.contains(hit)),
      width: box.width,
      height: box.height,
      x: box.x,
      y: box.y,
      viewportHeight: window.innerHeight,
      hit: hit ? `${hit.tagName}.${String(hit.className)}` : null,
    }
  })
  expect(targetable.ok, `${control} touch target: ${JSON.stringify(targetable)}`).toBe(true)
  await control.tap()
}

async function fits(page: Page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
    .toBe(true)
}

async function scrollUntilTouchable(page: Page, target: Locator) {
  const mobileWebKit = test.info().project.use.browserName === 'webkit'
  await page.evaluate(() => {
    if (document.activeElement instanceof HTMLElement) document.activeElement.blur()
  })
  let lastPosition: { top: number; bottom: number; safeBottom: number } | undefined
  for (let attempt = 0; attempt < 64; attempt += 1) {
    lastPosition = await target.evaluate((node) => {
      const box = node.getBoundingClientRect()
      const nav = document.querySelector<HTMLElement>('nav.xd-mobile')
      const safeBottom =
        nav && getComputedStyle(nav).display !== 'none'
          ? nav.getBoundingClientRect().top
          : window.innerHeight
      return { top: box.top, bottom: box.bottom, safeBottom }
    })
    if (lastPosition.top >= 0 && lastPosition.bottom <= lastPosition.safeBottom) return

    const delta =
      lastPosition.bottom > lastPosition.safeBottom
        ? Math.min(240, Math.ceil(lastPosition.bottom - lastPosition.safeBottom + 20))
        : -Math.min(240, Math.ceil(-lastPosition.top + 20))
    if (mobileWebKit) await page.keyboard.press(delta > 0 ? 'ArrowDown' : 'ArrowUp')
    else await page.mouse.wheel(0, delta)
    await page.waitForTimeout(30)
  }
  throw new Error(
    `Could not naturally scroll the save button into view: ${JSON.stringify(lastPosition)}`,
  )
}

async function fillAddress(page: Page, receiver: string, phone: string, street: string) {
  await page.getByLabel('收货人', { exact: true }).fill(receiver)
  await page.getByLabel('手机号', { exact: true }).fill(phone)
  await page.getByLabel('省份', { exact: true }).selectOption('610000')
  await page.getByLabel('城市', { exact: true }).selectOption('610100')
  await page.getByLabel('区县', { exact: true }).selectOption('610116')
  await page.getByLabel('详细地址', { exact: true }).fill(street)
}

const viewports = [
  { name: '320px portrait', width: 320, height: 568 },
  { name: '390px portrait', width: 390, height: 844 },
  { name: '844px landscape', width: 844, height: 390 },
  { name: '768px tablet', width: 768, height: 1024 },
]

for (const viewport of viewports) {
  test(`touch address create, edit, default and return to checkout at ${viewport.name}`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: viewport.width, height: viewport.height })
    const state = await setup(page)
    await fits(page)

    const memberNav = page.getByRole('navigation', { name: '会员中心', exact: true })
    await touch(memberNav.getByRole('link', { name: '会员中心', exact: true }))
    await expect(page).toHaveURL(/\/account$/)
    await expect(page.getByRole('heading', { name: '会员中心', exact: true })).toBeVisible()
    await fits(page)
    await touch(memberNav.getByRole('link', { name: '收货地址', exact: true }))
    await expect(page).toHaveURL(/\/account\/addresses$/)
    await page.goto('/account/addresses?from=checkout')

    const add = page.getByRole('button', { name: '新增地址', exact: true })
    await touch(add)
    const receiver = page.getByLabel('收货人', { exact: true })
    await expect(receiver).toHaveCSS('font-size', '16px')
    await fillAddress(page, '触屏新收件人', '19900000003', '体验路三号楼')
    await fits(page)
    const save = page.getByRole('button', { name: '保存地址', exact: true })
    await scrollUntilTouchable(page, save)
    await touch(save)
    await expect(page.getByText('地址已保存。', { exact: true })).toBeVisible()
    expect(state.writes[0]).toMatchObject({
      method: 'POST',
      body: {
        consignee: '触屏新收件人',
        mobile: '19900000003',
        provinceId: '610000',
        cityId: '610100',
        areaId: '610116',
        isDefault: 0,
      },
    })
    expect(state.writes[0]?.body).not.toHaveProperty('version')

    const added = page.locator('article[data-address-id="993"]')
    await touch(added.getByRole('button', { name: '编辑', exact: true }))
    await expect(page.getByLabel('区县', { exact: true })).toHaveValue('610116')
    await page.getByLabel('详细地址', { exact: true }).fill('体验路三号楼更新')
    await touch(page.getByRole('button', { name: '保存地址', exact: true }))
    await expect(added).toContainText('体验路三号楼更新')
    expect(state.writes.at(-1)?.body).toMatchObject({ addrId: '993', version: 1 })

    await touch(added.getByRole('button', { name: '设为默认', exact: true }))
    await expect(added.getByText('默认地址', { exact: true })).toBeVisible()
    expect(state.writes.at(-1)?.body).toMatchObject({ addrId: '993', version: 2, isDefault: 1 })
    await fits(page)

    await touch(page.getByRole('link', { name: '返回结算', exact: true }))
    await expect(page).toHaveURL(/\/checkout(?:\?|$)/)
    await expect(page.getByRole('heading', { name: '确认订单', exact: true })).toBeVisible()
    expect(state.writes.map((write) => write.method)).toEqual(['POST', 'PUT', 'PUT'])
    expect(state.writes.at(-1)?.body?.version).toBe(2)
    await fits(page)
  })

  test(`address validation keeps input visible above the mobile keyboard at ${viewport.name}`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: viewport.width, height: viewport.height })
    const state = await setup(page, [])
    await touch(page.getByRole('button', { name: '新增地址', exact: true }))
    const detail = page.getByLabel('详细地址', { exact: true })
    await expect(detail).toHaveCSS('font-size', '16px')
    await fillAddress(page, '保留输入收件人', '19900000004', '键盘测试地址五号楼')
    await detail.focus()
    await page.setViewportSize({
      width: viewport.width,
      height: Math.max(300, viewport.height - 280),
    })
    await detail.evaluate((node) => node.scrollIntoView({ block: 'center', behavior: 'instant' }))
    await expect(detail).toBeFocused()
    await expect(detail).toBeInViewport()
    await fits(page)
    const visible = await detail.evaluate((node) => {
      const rect = node.getBoundingClientRect()
      const hit = document.elementFromPoint(
        rect.left + rect.width / 2,
        rect.top + Math.min(18, rect.height / 2),
      )
      return (
        rect.top >= 0 && rect.bottom <= window.innerHeight && (hit === node || node.contains(hit))
      )
    })
    expect(visible).toBe(true)
    await detail.fill('键盘测试地址五号楼保留')

    state.rejectNextSave = true
    await touch(page.getByRole('button', { name: '保存地址', exact: true }))
    await expect(page.getByRole('alert')).toContainText('请重新确认区县信息。')
    await expect(page.getByLabel('收货人', { exact: true })).toHaveValue('保留输入收件人')
    await expect(page.getByLabel('手机号', { exact: true })).toHaveValue('19900000004')
    await expect(detail).toHaveValue('键盘测试地址五号楼保留')
    expect(state.writes).toHaveLength(1)
    expect(state.writes[0]?.method).toBe('POST')
    await fits(page)
  })
}
