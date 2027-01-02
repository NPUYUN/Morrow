import { test, expect, type Page } from '@playwright/test'
import { fixtures, success } from '../e2e/fixtures'
function envelope(value: Record<string, unknown>) {
  return {
    data: null,
    msg: value.code === 'FORBIDDEN' ? '没有权限执行此操作。' : 'ok',
    requestId: 'REQ_sites_fixture',
    serverTime: new Date().toISOString(),
    ...value,
  }
}
const roles = ['consumer', 'merchant', 'platform'] as const
type Role = (typeof roles)[number]
const hotSearch = '/api/mall4cloud_multishop/ua/app/hot_search/list'
const rbacSession = '/api/mall4cloud_rbac/session'
const merchantUnread = '/api/mall4cloud_order/m/messages/unread-count'

// Anonymous pages also mount the consumer header. Match only its public request.
test.beforeEach(async ({ page }, info) => {
  if (identity(info.project.name).role !== 'consumer') return
  await page.route(
    (url) => url.pathname === hotSearch,
    (route) => {
      const request = route.request()
      expect(request.method()).toBe('GET')
      expect(new URL(request.url()).search).toBe('?shopId=0')
      expect(request.headers().authorization).toBeUndefined()
      return route.fulfill({ json: success([{ hotSearchId: '901', content: '耳机' }]) })
    },
  )
})

function identity(project: string) {
  const role = project.split('-')[0] as Role
  return {
    role,
    sysType: roles.indexOf(role),
    key: 'morrow.' + role + '.accessToken',
    protectedPath: role === 'consumer' ? '/cart' : '/',
  }
}
async function fillLogin(page: Page, role: Role) {
  await page
    .getByLabel(role === 'consumer' ? '手机号' : '登录账号', { exact: true })
    .fill(role === 'consumer' ? '13800000000' : 'test-staff')
  await page.getByLabel('密码', { exact: true }).fill('Example_123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
}
async function mockDashboardSession(page: Page, role: Role, token: string) {
  if (role === 'consumer') return
  const permissions =
    role === 'merchant'
      ? ['order:read', 'aftersale:read', 'product:read', 'review:read']
      : ['application:read', 'product:review', 'aftersale:arbitrate', 'review:audit']
  if (role === 'merchant') {
    await page.route(merchantUnread, (route) => {
      expect(route.request().method()).toBe('GET')
      expect(route.request().headers().authorization).toBe(token)
      return route.fulfill({ json: success({ orders: 0, aftersales: 0, total: 0 }) })
    })
  }
  await page.route(rbacSession, (route) => {
    expect(route.request().method()).toBe('GET')
    expect(route.request().headers().authorization).toBe(token)
    return route.fulfill({
      json: envelope({
        code: '00000',
        data: {
          sysType: roles.indexOf(role),
          tenantId: role === 'merchant' ? '2001' : '0',
          employeeId: '1001',
          roleIds: [],
          menus: [],
          permissionVersion: 1,
          permissions: ['dashboard:read', ...permissions],
        },
      }),
    })
  })
}
async function mockApi(page: Page, role: Role) {
  if (role === 'consumer') await fixtures(page)
  else
    await page.route('**/api/**', (route) => {
      const path = new URL(route.request().url()).pathname
      const dashboard = path.endsWith('/dashboard')
      route.fulfill({
        json: envelope({
          code: '00000',
          data: dashboard
            ? {
                pendingOrders: 0,
                pendingAftersales: 0,
                pendingApplications: 0,
                pendingProducts: 0,
                unrepliedReviews: 0,
                recentOrders: [],
                recentApplications: [],
                generatedAt: '2026-11-29T02:00:00Z',
              }
            : { list: [], total: 0 },
          msg: 'ok',
          requestId: 'REQ_login_fixture',
          serverTime: '2026-11-29T02:00:00Z',
        }),
      })
    })
}
test('built site rejects legacy and other-role sessions before protected requests', async ({
  page,
}, info) => {
  const { role, key, protectedPath } = identity(info.project.name)
  const calls: string[] = []
  page.on('request', (r) => {
    const path = new URL(r.url()).pathname
    const publicHotSearch =
      role === 'consumer' &&
      r.method() === 'GET' &&
      path === hotSearch &&
      new URL(r.url()).search === '?shopId=0' &&
      r.headers().authorization === undefined
    if (path.startsWith('/api/') && !publicHotSearch) calls.push(path)
  })
  await page.addInitScript(
    ({ role }) => {
      sessionStorage.setItem('morrow.accessToken', 'legacy-token')
      sessionStorage.setItem(
        'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.accessToken',
        'other-role-token',
      )
      sessionStorage.setItem('morrow.' + role + '.checkout.pendingSubmission', 'own-recovery')
      sessionStorage.setItem(
        'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.payment.intent',
        'other-recovery',
      )
    },
    { role },
  )
  await page.goto(protectedPath)
  await expect(page).toHaveURL(new RegExp('/login\\?redirect='))
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(calls).toEqual([])
})
test('role login sends sysType, preserves redirect and raw token, logout clears only this role', async ({
  page,
}, info) => {
  const { role, sysType, key, protectedPath } = identity(info.project.name)
  await mockApi(page, role)
  await page.addInitScript((role) => {
    const otherRole = role === 'merchant' ? 'platform' : 'merchant'
    sessionStorage.setItem('morrow.' + role + '.checkout.pendingSubmission', 'own-recovery')
    sessionStorage.setItem('morrow.' + otherRole + '.accessToken', 'other-role-token')
    sessionStorage.setItem('morrow.' + otherRole + '.payment.intent', 'other-recovery')
    sessionStorage.setItem('morrow.unrelated', 'keep')
  }, role)
  const logins: unknown[] = [],
    authorizations: string[] = []
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.startsWith('/api/') && !r.url().endsWith('/ua/login'))
      authorizations.push(r.headers().authorization || '')
  })
  await page.route('**/api/mall4cloud_auth/ua/login', async (route) => {
    logins.push(route.request().postDataJSON())
    await route.fulfill({
      json: envelope({
        code: '00000',
        data: { accessToken: 'role-test-token', expiresIn: 1800, sysType },
        msg: 'ok',
        requestId: 'REQ_login_fixture',
        serverTime: '2026-11-29T02:00:00Z',
      }),
    })
  })
  await page.route('**/api/mall4cloud_auth/login_out', (route) =>
    route.fulfill({
      json: envelope({
        code: '00000',
        data: null,
        msg: 'ok',
        requestId: 'REQ_logout_fixture',
        serverTime: '2026-11-29T02:00:00Z',
      }),
    }),
  )
  await page.goto(protectedPath)
  await fillLogin(page, role)
  await expect(page).toHaveURL(new RegExp(protectedPath + '$'))
  await expect.poll(() => authorizations.includes('role-test-token')).toBe(true)
  expect(logins).toEqual([
    {
      principal: role === 'consumer' ? '13800000000' : 'test-staff',
      credentials: 'Example_123',
      sysType,
    },
  ])
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('role-test-token')
  if (role === 'consumer' && (page.viewportSize()?.width ?? 1440) < 760)
    await page.locator('summary').filter({ hasText: '我的账户' }).click()
  // The store clears local state before revoking the remote session.
  const logout = page.waitForResponse(
    (response) => new URL(response.url()).pathname === '/api/mall4cloud_auth/login_out',
  )
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  const response = await logout
  expect(response.request().method()).toBe('POST')
  expect(response.request().headers().authorization).toBe('role-test-token')
  expect(response.status()).toBe(200)
  expect((await response.json()).code).toBe('00000')
  await expect.poll(() => page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(
    await page.evaluate(
      (role) => sessionStorage.getItem('morrow.' + role + '.checkout.pendingSubmission'),
      role,
    ),
  ).toBeNull()
  expect(
    await page.evaluate(
      (role) =>
        sessionStorage.getItem(
          'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.accessToken',
        ),
      role,
    ),
  ).toBe('other-role-token')
  expect(
    await page.evaluate(
      (role) =>
        sessionStorage.getItem(
          'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.payment.intent',
        ),
      role,
    ),
  ).toBe('other-recovery')
  expect(await page.evaluate(() => sessionStorage.getItem('morrow.unrelated'))).toBe('keep')
  await expect(page).toHaveURL(role === 'consumer' ? /\/$/ : /\/login$/)
})
test('login refuses a token issued for another role', async ({ page }, info) => {
  const { role, sysType, key } = identity(info.project.name)
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({
      json: envelope({
        code: '00000',
        data: { accessToken: 'wrong-role-token', expiresIn: 1800, sysType: (sysType + 1) % 3 },
        msg: 'ok',
        requestId: 'REQ_wrong_role_fixture',
        serverTime: '2026-11-29T02:00:00Z',
      }),
    }),
  )
  await page.goto('/login')
  await fillLogin(page, role)
  await expect(page.getByText('登录身份与当前网站不匹配，请使用对应账号。')).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  await expect(page).toHaveURL(/\/login$/)
})

test('password challenge keeps the redirect and discards proof after an account change', async ({
  page,
}, info) => {
  const { role, sysType, protectedPath } = identity(info.project.name)
  await page.setViewportSize({ width: 390, height: 844 })
  await mockApi(page, role)
  const image = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7'
  const proofs: (string | undefined)[] = []
  let issued = 0
  await page.route('**/api/mall4cloud_auth/ua/captcha/get', async (route) => {
    await route.fulfill({
      json: envelope({
        code: '00000',
        data: {
          captchaToken: 'puzzle-' + ++issued,
          backgroundUrl: image,
          pieceUrl: image,
          expiresAt: new Date(Date.now() + 60_000).toISOString(),
        },
      }),
    })
  })
  await page.route('**/api/mall4cloud_auth/ua/captcha/check', async (route) => {
    expect(route.request().postDataJSON()).toMatchObject({ captchaToken: 'puzzle-' + issued })
    expect(route.request().postDataJSON().encryptedPoint).toMatch(/^[\w-]+$/)
    await route.fulfill({
      json: envelope({
        code: '00000',
        data: {
          captchaVerification: 'proof-' + issued,
          expiresAt: new Date(Date.now() + 60_000).toISOString(),
        },
      }),
    })
  })
  await page.route('**/api/mall4cloud_auth/ua/login', async (route) => {
    const body = route.request().postDataJSON()
    expect(body.sysType).toBe(sysType)
    proofs.push(body.captchaVerification)
    const code =
      proofs.length < 4
        ? 'INVALID_CREDENTIALS'
        : proofs.length === 4 || proofs.length === 6
          ? 'CAPTCHA_REQUIRED'
          : proofs.length === 5
            ? 'CAPTCHA_INVALID'
            : '00000'
    await route.fulfill({
      json: envelope({
        code,
        msg: code === 'INVALID_CREDENTIALS' ? '账号或密码错误。' : 'ok',
        data: code === '00000' ? { accessToken: 'puzzle-login-token', sysType } : null,
      }),
    })
  })

  await page.goto(protectedPath)
  const submit = page.getByRole('button', { name: '登录', exact: true })
  await fillLogin(page, role)
  for (let attempt = 1; attempt <= 3; attempt++) {
    await expect(page.getByText('账号或密码错误。')).toBeVisible()
    await submit.click()
  }
  await expect(submit).toBeDisabled()
  const slider = page.getByRole('slider', { name: '拼图位置' })
  await expect(slider).toBeEnabled()
  await slider.press('ArrowRight')
  await slider.press('Enter')
  await expect(page.getByText('图形验证通过。')).toBeVisible()
  await submit.click()
  await expect(page.getByText('图形验证失效，请重新验证。')).toBeVisible()
  await expect(slider).toBeEnabled()
  await slider.press('Enter')
  await expect(page.getByText('图形验证通过。')).toBeVisible()
  await page
    .getByLabel(role === 'consumer' ? '手机号' : '登录账号', { exact: true })
    .fill(role === 'consumer' ? '13800000001' : 'other-staff')
  await submit.click()
  await expect(slider).toBeEnabled()
  await slider.press('Enter')
  await expect(page.getByText('图形验证通过。')).toBeVisible()
  await submit.click()
  await expect(page).toHaveURL(
    (url) => url.pathname === protectedPath && !url.searchParams.has('redirect'),
  )
  if (role === 'consumer') {
    await expect(page.getByRole('heading', { name: '购物车', exact: true })).toBeVisible()
    await expect(page.locator('.cart-row')).toHaveCount(1)
  }
  expect(proofs).toEqual([
    undefined,
    undefined,
    undefined,
    undefined,
    'proof-1',
    undefined,
    'proof-3',
  ])
})

test('consumer category deep links and history use the exact hierarchy filter', async ({
  page,
}, info) => {
  test.skip(identity(info.project.name).role !== 'consumer', 'Consumer catalog test')
  await mockApi(page, 'consumer')
  const product = (spuId: string, spuName: string) => ({
    spuId,
    spuName,
    priceFee: 9900,
    hasStock: true,
  })
  const search: Record<string, string>[] = []
  await page.route('**/api/mall4cloud_product/ua/category/shop_category_list?**', (route) =>
    route.fulfill({
      json: envelope({
        code: '00000',
        data: [
          {
            categoryId: '1',
            name: '一级商品',
            level: 0,
            parentId: '0',
            categories: [
              {
                categoryId: '2',
                name: '二级商品',
                level: 1,
                parentId: '1',
                categories: [
                  { categoryId: '3', name: '三级商品', level: 2, parentId: '2' },
                  { categoryId: '4', name: '空分类', level: 2, parentId: '2' },
                ],
              },
            ],
          },
        ],
      }),
    }),
  )
  await page.route('**/api/mall4cloud_search/ua/search/simple_page?**', async (route) => {
    const params = Object.fromEntries(new URL(route.request().url()).searchParams)
    search.push(params)
    const spus =
      params.secondaryCategoryId === '2'
        ? [product('901', '直属商品'), product('902', '后代商品')]
        : params.categoryId === '3'
          ? [product('902', '后代商品')]
          : []
    await route.fulfill({
      json: envelope({ code: '00000', data: { list: [{ spus }], total: spus.length, pages: 1 } }),
    })
  })
  await page.goto('/search?category=2&sort=5&page=2')
  await expect(page.getByText('直属商品')).toBeVisible()
  await expect(page.getByText('后代商品')).toBeVisible()
  expect(search).toEqual([{ pageNum: '2', pageSize: '10', sort: '5', secondaryCategoryId: '2' }])
  const filter = page.getByRole('button', { name: '筛选', exact: true })
  if (await filter.isVisible()) await filter.click()
  await page.getByRole('button', { name: '空分类' }).click()
  await expect
    .poll(() => search.at(-1))
    .toEqual({ pageNum: '1', pageSize: '10', sort: '5', categoryId: '4' })
  await expect(page.getByText('直属商品')).toHaveCount(0)
  await page.goBack()
  await expect(page.getByText('直属商品')).toBeVisible()
  expect(search.at(-1)?.secondaryCategoryId).toBe('2')
  if ((await filter.isVisible()) && (await filter.getAttribute('aria-expanded')) !== 'true')
    await filter.click()
  await page.getByRole('button', { name: '三级商品' }).click()
  await expect(page.getByText('后代商品')).toBeVisible()
  await expect(page.getByText('直属商品')).toHaveCount(0)
  expect(search.at(-1)?.categoryId).toBe('3')
})
test('expired token returns to the same site login and keeps the requested page', async ({
  page,
}, info) => {
  const { key, protectedPath } = identity(info.project.name)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'expired-token'), key)
  await page.route('**/api/**', (route) =>
    route.fulfill({
      status: 401,
      json: envelope({
        code: 'A00004',
        data: null,
        msg: 'expired',
        requestId: 'REQ_expired_fixture',
        serverTime: '2026-11-29T02:00:00Z',
      }),
    }),
  )
  await page.goto(protectedPath)
  await expect(page).toHaveURL(new RegExp('/login\\?redirect='))
  await expect(page.getByText('登录已过期，请重新登录。').first()).toBeVisible()
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
})
test('401 clears only this site and 403 keeps the session', async ({ page }, info) => {
  const { key, protectedPath } = identity(info.project.name)
  const role = info.project.name.split('-')[0] as Role
  await page.addInitScript(
    ({ key, role }) => {
      sessionStorage.setItem(key, 'valid-token')
      sessionStorage.setItem('morrow.' + role + '.checkout.pendingSubmission', 'own-recovery')
      sessionStorage.setItem(
        'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.accessToken',
        'other-token',
      )
      sessionStorage.setItem(
        'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.payment.intent',
        'other-recovery',
      )
    },
    { key, role },
  )
  let status = 401
  await page.route('**/api/**', (route) =>
    route.fulfill({
      status,
      json:
        status === 401
          ? {
              code: 'A00004',
              msg: 'expired',
              data: null,
              requestId: 'REQ_auth_fixture',
              serverTime: '2026-11-29T02:00:00Z',
            }
          : {
              code: 'FORBIDDEN',
              msg: '没有权限执行此操作。',
              data: null,
              requestId: 'REQ_forbidden_fixture',
              serverTime: '2026-11-29T02:00:00Z',
            },
    }),
  )
  await page.goto(protectedPath)
  await expect(page).toHaveURL(new RegExp('/login\\?redirect='))
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  expect(
    await page.evaluate(
      (role) => sessionStorage.getItem('morrow.' + role + '.checkout.pendingSubmission'),
      role,
    ),
  ).toBeNull()
  expect(
    await page.evaluate(
      (role) =>
        sessionStorage.getItem(
          'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.accessToken',
        ),
      role,
    ),
  ).toBe('other-token')
  expect(
    await page.evaluate(
      (role) =>
        sessionStorage.getItem(
          'morrow.' + (role === 'merchant' ? 'platform' : 'merchant') + '.payment.intent',
        ),
      role,
    ),
  ).toBe('other-recovery')
  status = 403
  await mockDashboardSession(page, role, 'valid-token')
  await page.addInitScript((key) => sessionStorage.setItem(key, 'valid-token'), key)
  await page.goto(protectedPath)
  if (role === 'consumer') {
    await expect(page.getByText('没有权限执行此操作。').first()).toBeVisible()
  } else {
    await expect(page.getByRole('heading', { name: '权限不足' })).toBeVisible()
    await expect(page.getByRole('button', { name: '重新加载' })).toHaveCount(0)
  }
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('valid-token')
})
test('admin dashboard shows the backend data-source error and does not request a generic page', async ({
  page,
}, info) => {
  const role = info.project.name.split('-')[0] as Role
  test.skip(role === 'consumer', 'only administrative sites have a dashboard')
  await mockDashboardSession(page, role, 'dashboard-test-token')
  const dashboardPath =
    role === 'merchant'
      ? '/api/mall4cloud_multishop/m/dashboard'
      : '/api/mall4cloud_platform/p/dashboard'
  let requests = 0
  const pageRequests: string[] = []
  page.on('request', (request) => {
    if (new URL(request.url()).pathname.endsWith('/page')) pageRequests.push(request.url())
  })
  await page.addInitScript(
    (key) => sessionStorage.setItem(key, 'dashboard-test-token'),
    identity(role).key,
  )
  await page.route(dashboardPath, async (route) => {
    requests++
    await route.fulfill({
      status: 503,
      json: envelope({
        code: 'SERVICE_UNAVAILABLE',
        msg: '工作台依赖领域数据暂不可用。',
        data: null,
        requestId: 'REQ_dashboard_fixture',
        serverTime: '2026-11-29T02:00:00Z',
        details: {
          fieldErrors: [{ field: 'dataSources', message: '售后、评价及完整订单摘要尚未接入。' }],
          retryable: true,
          operationState: 'UNKNOWN',
        },
      }),
    })
  })
  await page.goto('/')
  await expect(page.getByRole('heading', { name: '工作台数据暂时无法加载' })).toBeVisible()
  await expect(page.getByText('售后、评价及完整订单摘要尚未接入。')).toBeVisible()
  await expect(page.getByText('暂无最近订单')).toHaveCount(0)
  await expect(page.getByText('暂无最近入驻申请')).toHaveCount(0)
  expect(await page.locator('.work-queues strong').allTextContents()).toEqual(['—', '—', '—', '—'])
  expect(pageRequests).toEqual([])
  await page.getByRole('button', { name: '重新加载' }).click()
  await expect.poll(() => requests).toBe(2)
})
test('dashboard renders typed summaries and does not substitute merchandise total for null actualTotal', async ({
  page,
}, info) => {
  const role = info.project.name.split('-')[0] as Role
  test.skip(role === 'consumer', 'only administrative sites have a dashboard')
  await mockDashboardSession(page, role, 'dashboard-success-token')
  const dashboardPath =
    role === 'merchant'
      ? '/api/mall4cloud_multishop/m/dashboard'
      : '/api/mall4cloud_platform/p/dashboard'
  const calls: string[] = []
  page.on('request', (request) => {
    if (new URL(request.url()).pathname.endsWith('/page')) calls.push(request.url())
  })
  await page.addInitScript(
    (key) => sessionStorage.setItem(key, 'dashboard-success-token'),
    identity(role).key,
  )
  await page.route(dashboardPath, (route) =>
    route.fulfill({
      json: envelope({
        code: '00000',
        msg: 'ok',
        requestId: 'REQ_dashboard_success_fixture',
        serverTime: '2026-11-29T02:00:00Z',
        data: {
          pendingOrders: 2,
          pendingAftersales: 0,
          pendingApplications: 1,
          pendingProducts: 3,
          unrepliedReviews: 0,
          recentOrders: [
            {
              orderId: 'order-1',
              paymentGroupId: 'group-1',
              shopId: 'shop-1',
              shopName: '示例店铺',
              status: 2,
              actualTotal: null,
              total: 129900,
              totalNum: 1,
              createTime: '2026-11-29T02:00:00Z',
              orderItems: [
                {
                  orderItemId: 'item-1',
                  spuId: 'spu-1',
                  skuId: 'sku-1',
                  spuName: '课程',
                  skuName: '标准版',
                  count: 1,
                  price: 129900,
                  refundableFee: null,
                  refundableQuantity: null,
                  aftersaleEligible: false,
                },
              ],
              version: 3,
              availableActions: ['CANCEL_UNPAID'],
              cancelRefundStatus: null,
            },
          ],
          recentApplications: [
            {
              shopName: '待审核店铺',
              contactName: '李女士',
              contactPhone: '13800000000',
              categoryIds: ['category-1'],
              description: '课程服务',
              businessAddress: '示例地址',
              qualificationFileIds: ['file-1'],
              version: 1,
              applicationId: 'application-1',
              status: 'SUBMITTED',
              submittedAt: '2026-11-29T02:00:00Z',
              decisionAt: null,
              rejectionReason: null,
              shopId: null,
              merchantUserName: null,
              merchantActivated: false,
            },
          ],
          generatedAt: '2026-11-29T02:00:00Z',
        },
      }),
    }),
  )
  await page.goto('/')
  await expect(page.getByText('更新于', { exact: false })).toBeVisible()
  if (role === 'merchant') {
    await expect(page.getByRole('link', { name: 'order-1' })).toBeVisible()
    const row = page.locator('tbody tr').first()
    await expect(row).toContainText('课程')
    await expect(row.getByRole('cell', { name: '—', exact: true })).toBeVisible()
    await expect(row).not.toContainText('1,299.00')
  } else {
    await expect(page.getByRole('link', { name: '待审核店铺', exact: true })).toBeVisible()
    await expect(page.locator('tbody tr').first()).toContainText('待审核')
  }
  expect(calls).toEqual([])
})
test('unknown admin routes do not issue speculative CRUD requests', async ({ page }, info) => {
  const role = info.project.name.split('-')[0] as Role
  test.skip(role === 'consumer', 'only administrative sites have these modules')
  const calls: string[] = []
  page.on('request', (request) => {
    const { pathname: path, search } = new URL(request.url())
    const shellRead =
      request.method() === 'GET' &&
      !search &&
      request.headers().authorization === 'admin-feature-token' &&
      (path === rbacSession || (role === 'merchant' && path === merchantUnread))
    if (path.startsWith('/api/') && !shellRead) calls.push(path)
  })
  await mockDashboardSession(page, role, 'admin-feature-token')
  await page.addInitScript(
    (key) => sessionStorage.setItem(key, 'admin-feature-token'),
    identity(role).key,
  )
  await page.goto('/unregistered-management-module')
  await expect(page.getByRole('heading', { name: '页面不存在' })).toBeVisible()
  expect(calls).toEqual([])
})
test('production has no preview directory or cross-role application routes', async ({
  page,
}, info) => {
  const { role } = identity(info.project.name)
  await page.goto('/prototype')
  await expect(page.getByText('页面不存在', { exact: true }).first()).toBeVisible()
  await expect(page.locator('.prototype-toolbar')).toHaveCount(0)
  await expect(page.getByRole('link', { name: '页面目录', exact: true })).toHaveCount(0)
  for (const path of role === 'consumer'
    ? ['/merchant', '/platform']
    : role === 'merchant'
      ? ['/applications', '/cart']
      : ['/inventory', '/products/1001/edit', '/cart']) {
    await page.goto(path)
    await expect(page.getByText('页面不存在', { exact: true }).first()).toBeVisible()
  }
})
test('login rejects external redirect destinations', async ({ page }, info) => {
  const { role, sysType } = identity(info.project.name)
  await mockApi(page, role)
  await page.route('**/api/mall4cloud_auth/ua/login', (route) =>
    route.fulfill({
      json: envelope({
        code: '00000',
        data: { accessToken: 'redirect-test', expiresIn: 1800, sysType },
        msg: 'ok',
        requestId: 'REQ_redirect_fixture',
        serverTime: '2026-11-29T02:00:00Z',
      }),
    }),
  )
  await page.goto('/login?redirect=' + encodeURIComponent('//untrusted.example/path'))
  await fillLogin(page, role)
  await expect(page).toHaveURL(/:\d+\/$/)
})

test('403 keeps the session and shows permission failure', async ({ page }, info) => {
  const { role, key, protectedPath } = identity(info.project.name)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'valid-token'), key)
  await page.route('**/api/**', (route) =>
    route.fulfill({ status: 403, json: envelope({ code: 'FORBIDDEN', data: null }) }),
  )
  await mockDashboardSession(page, role, 'valid-token')
  await page.goto(protectedPath)
  await expect(page.getByText('没有权限执行此操作。').first()).toBeVisible()
  await expect(page).toHaveURL(new RegExp(protectedPath + '$'))
  expect(await page.evaluate((key) => sessionStorage.getItem(key), key)).toBe('valid-token')
})

test('failed remote logout always clears this local session', async ({ page }, info) => {
  const { role, key, protectedPath } = identity(info.project.name)
  await mockApi(page, role)
  await page.addInitScript((key) => sessionStorage.setItem(key, 'temporary-test-session'), key)
  await page.route('**/api/mall4cloud_auth/login_out', (route) => route.abort())
  await page.goto(protectedPath)
  if (role === 'consumer' && (page.viewportSize()?.width ?? 1440) < 760)
    await page.locator('summary').filter({ hasText: '我的账户' }).click()
  await page.getByRole('button', { name: '退出登录', exact: true }).first().click()
  await expect.poll(() => page.evaluate((key) => sessionStorage.getItem(key), key)).toBeNull()
  if (role !== 'consumer') await expect(page).toHaveURL(/\/login\?logout=local$/)
})

test('consumer evidence upload sends file bytes without the mall session to storage', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  const image = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a7x8AAAAASUVORK5CYII=',
    'base64',
  )
  await page.addInitScript(() =>
    sessionStorage.setItem('morrow.consumer.accessToken', 'mall-only-secret'),
  )
  await page.route('**/api/**', (route) =>
    route.fulfill({ json: envelope({ code: '00000', data: {} }) }),
  )
  await page.route('**/api/**/order_detail?*', (route) =>
    route.fulfill({
      json: success({
        orderId: '904',
        availableActions: ['REVIEW'],
        version: 1,
        status: 5,
        orderItems: [
          {
            orderItemId: '404',
            spuId: '100',
            skuId: '201',
            spuName: '通勤耳机',
            skuName: '标准款',
            count: 1,
            reviewable: true,
          },
        ],
      }),
    }),
  )
  let hash = '',
    uploaded = false,
    failUpload = true,
    submitted: any
  await page.route('**/api/mall4cloud_biz/a/files/upload-ticket', (route) => {
    if (failUpload)
      return route.fulfill({
        status: 503,
        json: envelope({ code: 'UPLOAD_UNAVAILABLE', msg: '上传暂不可用，请重试。', data: null }),
      })
    const body = route.request().postDataJSON()
    hash = body.sha256
    expect(body.scene).toBe('REVIEW')
    expect(body.size).toBe(image.length)
    expect(hash).toHaveLength(64)
    return route.fulfill({
      json: envelope({
        code: '00000',
        data: {
          fileId: '7001',
          uploadUrl: 'https://storage.example.test/proof',
          method: 'PUT',
          headers: { 'Content-Type': 'image/png' },
          maxSize: 10485760,
          expiresAt: new Date(Date.now() + 600000).toISOString(),
        },
      }),
    })
  })
  await page.route('https://storage.example.test/proof', (route) => {
    expect(route.request().method()).toBe('PUT')
    expect(route.request().headers().authorization).toBeUndefined()
    expect(route.request().headers().cookie).toBeUndefined()
    expect(route.request().postDataBuffer()).toEqual(image)
    uploaded = true
    return route.fulfill({ status: 200, body: '' })
  })
  await page.route('**/api/mall4cloud_biz/a/files/7001/complete', (route) => {
    expect(uploaded).toBe(true)
    expect(route.request().postDataJSON()).toEqual({ sha256: hash })
    return route.fulfill({
      json: envelope({
        code: '00000',
        data: {
          fileId: '7001',
          url: 'https://storage.example.test/view',
          status: 'READY',
          contentType: 'image/png',
          size: image.length,
        },
      }),
    })
  })
  await page.route('**/api/mall4cloud_product/a/reviews', (route) => {
    submitted = route.request().postDataJSON()
    return route.fulfill({ json: envelope({ code: '00000', data: {} }) })
  })
  await page.goto('/orders/904/review')
  await page.getByLabel('评价内容').fill('附件包含实际文件内容')
  await page
    .getByLabel('评价图片')
    .setInputFiles({ name: 'proof.png', mimeType: 'image/png', buffer: image })
  await expect(page.getByRole('button', { name: '提交评价', exact: true })).toBeDisabled()
  await expect(page.getByRole('alert')).not.toBeEmpty()
  await expect(page.getByLabel('评价内容')).toHaveValue('附件包含实际文件内容')
  failUpload = false
  await page
    .getByLabel('评价图片')
    .setInputFiles({ name: 'proof.png', mimeType: 'image/png', buffer: image })
  await expect(page.getByRole('status')).toContainText('已上传 1 个文件')
  await page.getByRole('button', { name: '提交评价', exact: true }).click()
  await expect.poll(() => submitted?.imageFileIds).toEqual(['7001'])
  expect(submitted.orderItemId).toBe('404')
})

async function checkConsumerControls(page: Page, view: 'register' | 'address') {
  const form = page.locator(view === 'register' ? '.access-register form' : '.address-editor')
  const labels = view === 'register' ? ['手机号'] : ['收货人', '手机号']
  for (const width of [320, 390, 1440]) {
    await test.step(`${view} controls at ${width}px`, async () => {
      await page.setViewportSize({ width, height: 880 })
      const sizes: number[] = []
      for (const label of labels) {
        const field = form.getByLabel(label, { exact: true })
        await expect(field).toBeVisible()
        const size = await field.evaluate((input) => parseFloat(getComputedStyle(input).fontSize))
        sizes.push(size)
        expect(size, label).toBeGreaterThanOrEqual(16)
      }
      const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
      expect(scrollWidth).toBeLessThanOrEqual(width)
      console.info(`${view} ${width}px: ${sizes.join('/')}px, scrollWidth=${scrollWidth}`)
    })
  }
}

test('consumer account forms use public legal documents and do not send implicit writes', async ({
  page,
}, info) => {
  test.skip(!info.project.name.startsWith('consumer'))
  const writes: string[] = []
  const reads: string[] = []
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const path = new URL(route.request().url()).pathname
      expect(route.request().method()).toBe('GET')
      expect(route.request().headers().authorization).toBeUndefined()
      reads.push(path)
      if (path === hotSearch) return route.fallback()
      let data: unknown = null
      if (path.endsWith('/site-config'))
        data = { agreementVersion: 'browser-terms-v1', privacyVersion: 'browser-privacy-v1' }
      else if (path.endsWith('/documents/TERMS'))
        data = {
          type: 'TERMS',
          version: 'browser-terms-v1',
          title: '浏览器测试用户协议',
          content: '浏览器回归使用的注册协议正文。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }
      else if (path.endsWith('/documents/PRIVACY'))
        data = {
          type: 'PRIVACY',
          version: 'browser-privacy-v1',
          title: '浏览器测试隐私政策',
          content: '浏览器回归使用的隐私政策正文。',
          effectiveAt: '2026-12-01T00:00:00Z',
        }
      await route.fulfill({ json: success(data) })
    },
  )
  page.on('request', (request) => {
    if (!['GET', 'HEAD'].includes(request.method())) writes.push(request.url())
  })
  for (const [path, title, action] of [
    ['/register', '免费注册', '注册并前往登录'],
    ['/forgot-password', '重设密码', '确认重设密码'],
  ]) {
    await page.goto(path!)
    await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible()
    await expect(page.getByLabel('短信验证码', { exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: action, exact: true })).toBeDisabled()
    if (path === '/register') {
      await page.getByText('《用户注册协议》', { exact: true }).click()
      await expect(page.getByText('浏览器回归使用的注册协议正文。')).toBeVisible()
      await page.getByText('《隐私政策》', { exact: true }).click()
      await expect(page.getByText('浏览器回归使用的隐私政策正文。')).toBeVisible()
      await checkConsumerControls(page, 'register')
    }
  }
  expect(writes).toEqual([])
  expect(reads.length).toBeGreaterThan(0)
  expect(new Set(reads.filter((path) => path !== hotSearch))).toEqual(
    new Set(
      ['site-config', 'documents/TERMS', 'documents/PRIVACY'].map(
        (path) => `/api/mall4cloud_platform/ua/${path}`,
      ),
    ),
  )
  await test.step('signed-in address editor loads the selected record without writing it', async () => {
    await fixtures(page)
    await page.addInitScript(() =>
      sessionStorage.setItem('morrow.consumer.accessToken', 'address-test-token'),
    )
    const address = {
      addrId: '991',
      consignee: '合成收件人',
      mobile: '19900000001',
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '测试路 1 号',
      postCode: '710100',
      isDefault: 1,
      version: 1,
      unavailableReason: null,
    }
    const areas = [
      { areaId: address.provinceId, parentId: '0', name: address.province, level: 0 },
      { areaId: address.cityId, parentId: address.provinceId, name: address.city, level: 1 },
      { areaId: address.areaId, parentId: address.cityId, name: address.area, level: 2 },
    ]
    await page.route('/api/mall4cloud_user/user_addr/list', (route) => {
      expect(route.request().headers().authorization).toBe('address-test-token')
      return route.fulfill({ json: success([address]) })
    })
    await page.route('**/api/mall4cloud_user/area/list_by_pid?**', (route) => {
      const pid = new URL(route.request().url()).searchParams.get('pid')
      return route.fulfill({ json: success(areas.filter((area) => area.parentId === pid)) })
    })
    await page.goto('/account/addresses')
    const row = page
      .getByRole('article')
      .filter({ has: page.getByRole('heading', { name: address.consignee, exact: true }) })
    await row.getByRole('button', { name: '编辑', exact: true }).click()
    await expect(page.getByLabel('区县', { exact: true })).toHaveValue(address.areaId)
    await expect(page.getByLabel('收货人', { exact: true })).toHaveValue(address.consignee)
    await expect(page.getByLabel('手机号', { exact: true })).toHaveValue(address.mobile)
    await checkConsumerControls(page, 'address')
    expect(writes).toEqual([])
  })
})
