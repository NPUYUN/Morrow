import { expect, test } from '@playwright/test'

test.afterEach(async ({ page }, info) => {
  if (process.env.MORROW_CAPTURE_QA !== '1' || info.status !== 'passed') return
  for (const width of [1440, 320]) {
    await page.setViewportSize({ width, height: 900 })
    await expect(page.locator('body')).toBeVisible()
    await page.screenshot({ path: info.outputPath(`management-${width}.png`), fullPage: true })
  }
})

const time = '2026-12-03T02:00:00Z'

function envelope(data: unknown, code = '00000', msg = 'ok') {
  return { code, data, msg, requestId: 'REQ_management_fixture', serverTime: time }
}

function session(sysType: 1 | 2, values: string[]) {
  return envelope({
    sysType,
    tenantId: sysType === 1 ? '2001' : '0',
    employeeId: sysType === 1 ? '1001' : '1002',
    roleIds: ['3001'],
    menus: [],
    permissions: values,
    permissionVersion: 8,
  })
}

test('platform activity management distinguishes loading, empty, filtered empty and data', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'platform-production', 'platform production site only')
  await asRole(page, 'morrow.platform.accessToken', 'platform-activity-management-token')
  let permissions = ['p-act:read', 'p-act:write']
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(2, permissions) }),
  )
  const requests: URL[] = []
  let mode: 'empty' | 'data' | 'failure' = 'empty'
  await page.route('**/api/mall4cloud_multishop/p/activities/page**', async (route) => {
    const url = new URL(route.request().url())
    requests.push(url)
    await new Promise((resolve) => setTimeout(resolve, 80))
    if (mode === 'failure') {
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          data: null,
          msg: '活动读取暂不可用。',
          requestId: 'REQ_activity_fixture',
          serverTime: time,
        },
      })
      return
    }
    const list =
      mode === 'data'
        ? [
            {
              activityId: '8801',
              name: '平台课程活动',
              bannerFileId: '8802',
              startsAt: time,
              endsAt: '2027-01-01T00:00:00Z',
              status: 'DRAFT',
              version: 1,
              skus: [],
            },
          ]
        : []
    await route.fulfill({
      json: envelope({
        list,
        total: list.length,
        pages: list.length ? 1 : 0,
        pageNum: 1,
        pageSize: 20,
      }),
    })
  })
  await page.goto('/activities')
  await expect(page.getByRole('status').filter({ hasText: '正在读取活动' })).toBeVisible()
  await expect(page.getByText('暂无活动，您可以创建活动草稿。')).toBeVisible()
  await expect(page.getByRole('button', { name: '新建活动' })).toBeVisible()
  await page.getByLabel('搜索活动').fill('DF28-P-NO-MATCH-9999')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect.poll(() => requests.at(-1)?.searchParams.get('keyword')).toBe('DF28-P-NO-MATCH-9999')
  await expect(page.getByText('没有找到与“DF28-P-NO-MATCH-9999”匹配的活动。')).toBeVisible()
  mode = 'data'
  await page.getByLabel('搜索活动').fill('课程')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect(page.getByRole('heading', { name: '平台课程活动' })).toBeVisible()
  mode = 'failure'
  await page.getByLabel('搜索活动').fill('暂不可用')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('活动读取暂不可用。')
  await expect(page.getByRole('button', { name: '新建活动' })).toBeVisible()
  mode = 'empty'
  permissions = ['p-act:read']
  await page.getByRole('button', { name: '清除', exact: true }).click()
  await expect(page.getByText('暂无活动。', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '新建活动' })).toHaveCount(0)
})

test('platform role search sends the frozen keyword field and displays server zero totals', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'platform-production', 'platform production site only')
  await asRole(page, 'morrow.platform.accessToken', 'platform-role-search-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(2, ['adm-role:read']) }),
  )
  const queries: URL[] = []
  await page.route('**/api/mall4cloud_rbac/role/page**', (route) => {
    const url = new URL(route.request().url())
    queries.push(url)
    return route.fulfill({
      json: envelope({
        list: [],
        total: 0,
        pages: 0,
        pageNum: Number(url.searchParams.get('pageNum') || 1),
        pageSize: Number(url.searchParams.get('pageSize') || 10),
      }),
    })
  })
  await page.goto('/roles')
  await expect(page.getByText('暂无记录。')).toBeVisible()
  await page.getByLabel('搜索').fill('DF28-P-NO-MATCH-9999')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('keyword')).toBe('DF28-P-NO-MATCH-9999')
  expect(queries.at(-1)?.searchParams.has('roleName')).toBe(false)
  await expect(page.getByText('没有符合条件的记录。')).toBeVisible()
  await expect(page.getByText('共 0 条')).toBeVisible()
})

function aftersale(overrides: Record<string, unknown> = {}) {
  return {
    aftersaleId: '9101',
    orderId: '9001',
    shopId: '2001',
    status: 'PENDING_REVIEW',
    type: 'RETURN_REFUND',
    items: [{ orderItemId: '9201', quantity: 2, refundGoodsFee: 29900 }],
    refundGoodsFee: 29900,
    refundFreightFee: 800,
    refundTotalFee: 30700,
    reasonCode: 'QUALITY',
    description: '外包装破损，请核验。',
    evidence: [
      {
        fileId: '9301',
        url: 'https://files.fixture.test/aftersale-9301?signature=short-lived',
        thumbnailUrl: null,
        contentType: 'image/jpeg',
        size: 1024,
        status: 'READY',
        expiresAt: null,
      },
      {
        fileId: '9302',
        url: 'https://files.fixture.test/processing-9302?signature=must-not-render',
        thumbnailUrl: null,
        contentType: 'image/jpeg',
        size: 1024,
        status: 'PROCESSING',
        expiresAt: null,
      },
    ],
    inspectionEvidence: [],
    createdAt: time,
    reviewDeadline: '2026-12-05T02:00:00Z',
    returnAddress: null,
    returnInfo: null,
    timeline: [
      {
        time,
        code: 'APPLICATION_SUBMITTED',
        title: '申请售后',
        content: '请核验',
        actorType: 'CONSUMER',
      },
    ],
    refundId: null,
    availableActions: [],
    rejectionReason: null,
    version: 2,
    ...overrides,
  }
}

function review(overrides: Record<string, unknown> = {}) {
  return {
    reviewId: '9401',
    spuId: '9501',
    nickname: '匿名用户',
    avatarUrl: null,
    rating: 5,
    content: '课程内容完整，图片与实物一致。',
    images: ['https://files.fixture.test/review-main-9401.jpg'],
    createdAt: time,
    merchantReply: null,
    appendContent: '追加体验稳定。',
    likeCount: 0,
    liked: false,
    orderItemId: '9201',
    status: 'APPROVED',
    rejectionReason: null,
    rewardEligible: true,
    rewardGranted: false,
    canAppend: false,
    appendDeadline: '2026-12-20T02:00:00Z',
    version: 3,
    appendImages: ['https://files.fixture.test/review-append-9401.jpg'],
    appendCreatedAt: time,
    anonymous: true,
    ...overrides,
  }
}

function refund(overrides: Record<string, unknown> = {}) {
  return {
    refundId: '9601',
    aftersaleId: '9101',
    orderId: '9001',
    amountFee: 30700,
    currency: 'CNY',
    channel: 'ALIPAY',
    status: 'UNKNOWN',
    refundedPoints: 0,
    reversedRewardPoints: 0,
    returnedCouponIds: [],
    createdAt: time,
    completedAt: null,
    failureReason: null,
    version: 2,
    ...overrides,
  }
}

async function asRole(page: import('@playwright/test').Page, key: string, value: string) {
  if (key === 'morrow.merchant.accessToken') {
    // The shop shell reads its badge independently of the detail page.
    await page.route('**/api/mall4cloud_order/m/messages/unread-count', (route) =>
      route.fulfill({ json: envelope({ orders: 0, aftersales: 0, total: 0 }) }),
    )
  }
  await page.addInitScript(
    ({ key, value }) => {
      if (!sessionStorage.getItem(key)) sessionStorage.setItem(key, value)
    },
    { key, value },
  )
}

test('merchant aftersale detail displays only READY private evidence and uses versioned authorized approval', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-management-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(1, ['aftersale:read', 'aftersale:review', 'shop:read']) }),
  )

  let current = aftersale()
  let detailReads = 0
  let fileMutations = 0
  let writeCount = 0
  let savedHeaders: Record<string, string> = {}
  let savedBody: unknown
  await page.route('**/api/mall4cloud_order/m/aftersales/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.route('**/api/mall4cloud_order/m/aftersales/9101', (route) => {
    detailReads++
    const refreshed = {
      ...current,
      evidence: current.evidence.map((file: ReturnType<typeof aftersale>['evidence'][number]) => ({
        ...file,
        url: file.url?.replace('short-lived', `detail-${detailReads}`),
      })),
    }
    return route.fulfill({ json: envelope(refreshed) })
  })
  await page.route('**/api/mall4cloud_biz/a/files/**', async (route) => {
    fileMutations++
    await route.fulfill({ status: 500 })
  })
  await page.route('**/api/mall4cloud_multishop/m/return-address', (route) =>
    route.fulfill({ json: envelope(null) }),
  )
  await page.route('**/api/mall4cloud_payment/m/refunds/9601', (route) =>
    route.fulfill({ json: envelope(refund()) }),
  )
  await page.route('**/api/mall4cloud_user/area/list_by_pid**', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  await page.route('**/api/mall4cloud_order/m/aftersales/9101/review', async (route) => {
    writeCount++
    savedHeaders = route.request().headers()
    savedBody = route.request().postDataJSON()
    current = aftersale({
      status: 'WAIT_RETURN',
      version: 3,
      refundId: '9601',
      returnAddress: {
        addrId: '7101',
        version: 1,
        consignee: '退货联系人',
        mobile: '13800000000',
        provinceId: '1001',
        cityId: '1002',
        areaId: '1003',
        province: '陕西省',
        city: '西安市',
        area: '长安区',
        addr: '校园退货地址 1 号',
        isDefault: 1,
        postCode: '710000',
        unavailableReason: null,
      },
    })
    await route.fulfill({ json: envelope(current) })
  })
  await page.route('https://files.fixture.test/**', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'image/jpeg',
      body: Buffer.from([0xff, 0xd8, 0xff, 0xd9]),
    }),
  )

  await page.goto('/aftersales')
  await page.getByRole('link', { name: '查看详情' }).click()
  await expect(page.getByText('查看授权附件 9301')).toBeVisible()
  await expect(page.getByRole('link', { name: /9301/ })).toHaveAttribute(
    'href',
    'https://files.fixture.test/aftersale-9301?signature=detail-1',
  )
  await expect(page.getByText(/9302 · PROCESSING · 非 READY 文件不可读取或引用/)).toBeVisible()
  await expect(page.getByRole('link', { name: /9302/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '提交审核' })).toBeEnabled()
  await page.getByRole('button', { name: '提交审核' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交' }).dblclick()
  await expect(page.getByText('审核时固定的退货地址快照')).toBeVisible()
  await expect(page.getByText('校园退货地址 1 号')).toBeVisible()
  await expect(page.getByText('退款编号 9601')).toBeVisible()
  await expect(page.getByText(/退款处理中.*不表示退款已成功/)).toBeVisible()
  await page.getByRole('button', { name: '重新读取详情与附件链接' }).click()
  await expect(page.getByRole('link', { name: /9301/ })).toHaveAttribute(
    'href',
    'https://files.fixture.test/aftersale-9301?signature=detail-2',
  )
  expect(fileMutations).toBe(0)
  expect(writeCount).toBe(1)
  expect(savedBody).toEqual({ version: 2, decision: 'APPROVE', reason: '' })
  expect(savedHeaders['idempotency-key']).toBeTruthy()
})

test('merchant permissions missing or wrong shop response never enables aftersale writes', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-management-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(1, ['aftersale:read']) }),
  )
  await page.route('**/api/mall4cloud_order/m/aftersales/page**', (route) =>
    route.fulfill({
      json: envelope({
        list: [aftersale({ shopId: '2999' })],
        total: 1,
        pages: 1,
        pageNum: 1,
        pageSize: 20,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_multishop/m/return-address', (route) =>
    route.fulfill({ json: envelope(null) }),
  )
  await page.route('**/api/mall4cloud_user/area/list_by_pid**', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  let writes = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/9101/review', async (route) => {
    writes++
    await route.fulfill({ json: envelope(aftersale()) })
  })
  await page.goto('/aftersales')
  await expect(page.getByText('其他店铺的售后记录')).toBeVisible()
  await expect(page.getByText('9101', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '提交审核' })).toHaveCount(0)
  expect(writes).toBe(0)
})

test('merchant inspection uploads only READY evidence, recovers the same inspect intent, and rereads private links', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-inspection-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({
      json: session(1, ['aftersale:read', 'aftersale:inspect', 'shop:read']),
    }),
  )
  let current = aftersale({ status: 'RETURNING' })
  await page.route('**/api/mall4cloud_order/m/aftersales/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  let detailReads = 0
  await page.route('**/api/mall4cloud_order/m/aftersales/9101', (route) => {
    detailReads++
    return route.fulfill({ json: envelope(current) })
  })
  await page.route('**/api/mall4cloud_multishop/m/return-address', (route) =>
    route.fulfill({ json: envelope(null) }),
  )
  await page.route('**/api/mall4cloud_user/area/list_by_pid**', (route) =>
    route.fulfill({ json: envelope([]) }),
  )
  const ticketBodies: Array<Record<string, unknown>> = []
  let ticketSequence = 0
  let firstFileStatus = 'PROCESSING'
  const ticketExpiresAt = new Date(Date.now() + 5 * 60_000).toISOString()
  await page.route('**/api/mall4cloud_biz/a/files/upload-ticket', async (route) => {
    ticketSequence++
    const ticketBody = route.request().postDataJSON() as Record<string, unknown>
    ticketBodies.push(ticketBody)
    const fileId = ticketSequence === 1 ? '9412' : '9413'
    await route.fulfill({
      json: envelope({
        fileId,
        uploadUrl: `https://storage.fixture.test/put/${fileId}`,
        method: 'PUT',
        headers: { 'Content-Type': ticketBody.contentType },
        expiresAt: ticketExpiresAt,
        maxSize: 50 * 1024 * 1024,
      }),
    })
  })
  await page.route('https://storage.fixture.test/put/**', (route) => route.fulfill({ status: 200 }))
  await page.route('**/api/mall4cloud_biz/a/files/*/complete', async (route) => {
    const fileId = route.request().url().includes('9412') ? '9412' : '9413'
    await route.fulfill({
      json: envelope({
        fileId,
        url: null,
        thumbnailUrl: null,
        contentType: fileId === '9412' ? 'video/mp4' : 'image/jpeg',
        size: 4,
        status: fileId === '9412' ? 'PROCESSING' : 'REJECTED',
        expiresAt: null,
        ...(fileId === '9413' ? { failureReason: '安全检查拒绝该图片。' } : {}),
      }),
    })
  })
  await page.route('**/api/mall4cloud_biz/a/files/9412', (route) =>
    route.fulfill({
      json: envelope({
        fileId: '9412',
        url: null,
        thumbnailUrl: null,
        contentType: 'video/mp4',
        size: 4,
        status: firstFileStatus,
        expiresAt: null,
      }),
    }),
  )
  await page.route('**/api/mall4cloud_biz/a/files/9413', (route) =>
    route.fulfill({
      json: envelope({
        fileId: '9413',
        url: null,
        thumbnailUrl: null,
        contentType: 'image/jpeg',
        size: 4,
        status: 'REJECTED',
        expiresAt: null,
      }),
    }),
  )
  const inspectWrites: Array<{ body: unknown; key: string | undefined }> = []
  await page.route('**/api/mall4cloud_order/m/aftersales/9101/inspect', async (route) => {
    inspectWrites.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    current = aftersale({
      status: 'REFUNDING',
      version: 3,
      inspectionEvidence: [
        {
          fileId: '9412',
          url: 'https://storage.fixture.test/inspection-9412?signature=first',
          thumbnailUrl: null,
          contentType: 'video/mp4',
          size: 4,
          status: 'READY',
          expiresAt: ticketExpiresAt,
        },
      ],
    })
    if (inspectWrites.length === 1) {
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          data: null,
          msg: '验货操作结果暂未确认。',
          requestId: 'REQ_inspection_unknown',
          details: { operationState: 'UNKNOWN', retryable: true },
        },
      })
      return
    }
    await route.fulfill({ json: envelope(current) })
  })

  await page.goto('/aftersales')
  await page.getByRole('link', { name: '查看详情' }).click()
  const upload = page.getByLabel('上传本店验货凭证')
  await upload.setInputFiles({
    name: 'inspection-ready.mp4',
    mimeType: 'video/mp4',
    buffer: Buffer.from([255, 216, 255, 217]),
  })
  await expect(page.getByText(/inspection-ready.mp4 · 9412 · PROCESSING/)).toBeVisible()
  await page.reload()
  await expect(page.getByText(/inspection-ready.mp4 · 9412 · PROCESSING/)).toBeVisible()
  firstFileStatus = 'READY'
  await page.getByRole('button', { name: '刷新状态' }).click()
  await expect(page.getByText(/inspection-ready.mp4 · 9412 · READY/)).toBeVisible()

  await upload.setInputFiles({
    name: 'inspection-rejected.jpg',
    mimeType: 'image/jpeg',
    buffer: Buffer.from([255, 216, 255, 217]),
  })
  await expect(page.getByText(/inspection-rejected.jpg · 9413 · REJECTED/)).toBeVisible()
  await expect(page.getByText('安全检查说明：安全检查拒绝该图片。')).toBeVisible()
  await page.getByRole('button', { name: '从本次验货移除' }).last().click()
  await expect(page.getByText(/inspection-rejected.jpg/)).toHaveCount(0)
  await page.reload()
  await expect(page.getByText(/inspection-ready.mp4 · 9412 · READY/)).toBeVisible()
  await expect(page.getByText(/9413/)).toHaveCount(0)
  await page.getByLabel('确认本次售后所列商品均已收到').check()
  await page.getByRole('button', { name: '提交验货结果' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByRole('button', { name: '恢复本次验货' })).toBeVisible()
  await expect(upload).toBeDisabled()
  await expect(page.getByRole('button', { name: '从本次验货移除' })).toBeDisabled()
  // A committed response may be lost; reload must still expose original-key recovery after
  // RETURNING advances to REFUNDING, without restoring already-bound upload selections.
  await page.reload()
  await expect(upload).toHaveCount(0)
  await expect(page.getByRole('button', { name: '恢复本次验货' })).toBeVisible()
  await page.getByRole('button', { name: '恢复本次验货' }).click()
  await expect(
    page.getByText('验货结果已由服务端记录；退款和回库结果请以服务端后续状态为准。'),
  ).toBeVisible()
  expect(ticketBodies).toHaveLength(2)
  expect(ticketBodies[0]).toMatchObject({ scene: 'AFTERSALE_INSPECTION', contextId: '9101' })
  expect(inspectWrites).toHaveLength(2)
  expect(inspectWrites[0].body).toMatchObject({ evidenceFileIds: ['9412'], version: 2 })
  expect(inspectWrites[1].body).toEqual(inspectWrites[0].body)
  expect(inspectWrites[1].key).toBe(inspectWrites[0].key)

  await page.getByRole('button', { name: '重新读取详情与附件链接' }).click()
  await expect(page.getByRole('link', { name: '查看授权验货凭证 9412' })).toBeVisible()
  await expect(page.getByRole('link', { name: '查看授权验货凭证 9412' })).toHaveAttribute(
    'href',
    'https://storage.fixture.test/inspection-9412?signature=first',
  )
  const remainingUploads = await page.evaluate(() =>
    Object.keys(sessionStorage).filter((key) => key.startsWith('morrow.merchant.files.upload.')),
  )
  expect(remainingUploads).toEqual([])
  expect(detailReads).toBeGreaterThanOrEqual(2)
})

test('merchant reply sends one stable idempotency key and reads the current review projection', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-review-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(1, ['review:read', 'review:reply']) }),
  )
  let current = review()
  await page.route('**/api/mall4cloud_product/m/reviews/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.route('**/api/mall4cloud_product/m/reviews/9401', (route) =>
    route.fulfill({ json: envelope(current) }),
  )
  const writeHeaders: string[] = []
  let replyWrites = 0
  let replyReadCount = 0
  await page.route('**/api/mall4cloud_product/m/reviews/9401/reply', async (route) => {
    writeHeaders.push(route.request().headers()['idempotency-key'] || '')
    replyWrites++
    if (replyWrites === 1) {
      current = review({ merchantReply: '后续更新的商家回复。', version: 5 })
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          data: null,
          msg: '回复结果暂未确认。',
          requestId: 'REQ_reply_unknown',
          details: { operationState: 'UNKNOWN', retryable: true },
        },
      })
      return
    }
    // Idempotency recovery may return the latest projection after another later reply edit.
    current = review({ merchantReply: '后续更新的商家回复。', version: 5 })
    await route.fulfill({ json: envelope(current) })
  })
  await page.route('**/api/mall4cloud_product/m/reviews/9401', async (route) => {
    replyReadCount++
    await route.fulfill({ json: envelope(current) })
  })

  await page.goto('/reviews')
  await page.getByRole('link', { name: '查看 / 回复' }).click()
  await expect(page.getByText('追加体验稳定。')).toBeVisible()
  await page.getByLabel('回复内容').fill('感谢你分享真实体验。')
  await page.getByRole('button', { name: '保存回复' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByRole('button', { name: '读取并恢复原回复' })).toBeVisible()
  await page.getByRole('button', { name: '读取并恢复原回复' }).click()
  await expect(page.getByText('当前回复：后续更新的商家回复。')).toBeVisible()
  await expect(page.getByText(/原幂等操作已确认.*服务端最新评价/)).toBeVisible()
  expect(replyWrites).toBe(2)
  expect(writeHeaders[0]).toBeTruthy()
  expect(writeHeaders[1]).toBe(writeHeaders[0])
  expect(replyReadCount).toBeGreaterThanOrEqual(2)
})

test('merchant reply version conflict is surfaced without retrying or changing the original intent', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-review-conflict-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(1, ['review:read', 'review:reply']) }),
  )
  let current = review()
  await page.route('**/api/mall4cloud_product/m/reviews/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.route('**/api/mall4cloud_product/m/reviews/9401', (route) =>
    route.fulfill({ json: envelope(current) }),
  )
  const writes: Array<{ body: unknown; key: string | undefined }> = []
  await page.route('**/api/mall4cloud_product/m/reviews/9401/reply', async (route) => {
    writes.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    current = review({ version: 4 })
    await route.fulfill({
      status: 409,
      json: {
        code: 'VERSION_CONFLICT',
        data: null,
        msg: '评价版本已变化，请重新读取。',
        requestId: 'REQ_reply_version_conflict',
        details: { operationState: 'REJECTED' },
      },
    })
  })

  await page.goto('/reviews')
  await page.getByRole('link', { name: '查看 / 回复' }).click()
  await page.getByLabel('回复内容').fill('请先核实当前版本。')
  await page.getByRole('button', { name: '保存回复' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByRole('button', { name: '读取并恢复原回复' })).toHaveCount(0)
  await expect(page.getByRole('alert')).toContainText('评价版本已变化，请重新读取。')
  expect(writes).toHaveLength(1)
  expect(writes[0].body).toEqual({ reply: '请先核实当前版本。', version: 3 })
  expect(writes[0].key).toBeTruthy()
})

test('platform review audit includes pending append images and restores the same keyed decision', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'platform-production', 'platform production site only')
  await asRole(page, 'morrow.platform.accessToken', 'platform-review-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(2, ['review:audit']) }),
  )
  let current = review({
    status: 'PENDING',
    appendContent: '补充图片尚待审核。',
    appendImages: ['https://files.fixture.test/pending-append.jpg'],
  })
  await page.route('**/api/mall4cloud_product/p/reviews/page**', (route) =>
    route.fulfill({
      json: envelope({ list: [current], total: 1, pages: 1, pageNum: 1, pageSize: 20 }),
    }),
  )
  await page.route('**/api/mall4cloud_product/p/reviews/9401', (route) =>
    route.fulfill({ json: envelope(current) }),
  )
  const writes: Array<{ body: unknown; key: string | undefined }> = []
  await page.route('**/api/mall4cloud_product/p/reviews/9401/review', async (route) => {
    const headers = route.request().headers()
    writes.push({ body: route.request().postDataJSON(), key: headers['idempotency-key'] })
    if (writes.length === 1) {
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          data: null,
          msg: '审核结果暂未确认。',
          requestId: 'REQ_review_unknown',
          details: { operationState: 'UNKNOWN', retryable: true },
        },
      })
      return
    }
    current = review({ status: 'APPROVED', appendContent: '补充图片尚待审核。', version: 4 })
    await route.fulfill({ json: envelope(current) })
  })

  await page.goto('/reviews')
  await page.getByRole('link', { name: '查看详情' }).click()
  await expect(page.getByText('补充图片尚待审核。')).toBeVisible()
  await expect(page.getByRole('img', { name: '追评图片1' })).toHaveAttribute(
    'src',
    'https://files.fixture.test/pending-append.jpg',
  )
  await page.getByRole('button', { name: '提交评价审核' }).click()
  await page.getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByRole('button', { name: '恢复原审核请求' })).toBeVisible()
  await page.getByRole('button', { name: '恢复原审核请求' }).click()
  await expect(page.getByRole('heading', { name: '已通过', exact: true })).toBeVisible()
  expect(writes).toHaveLength(2)
  expect(writes[0].body).toEqual({ version: 3, decision: 'APPROVE', reason: '' })
  expect(writes[1].body).toEqual(writes[0].body)
  expect(writes[0].key).toBeTruthy()
  expect(writes[1].key).toBe(writes[0].key)
  await expect(page.getByText('未确认发放')).toBeVisible()
})

const managementContexts = [
  {
    project: 'merchant-production',
    storageKey: 'morrow.merchant.accessToken',
    kind: 'aftersale',
    resource: 'aftersales',
    api: '/mall4cloud_order/m/aftersales',
    sysType: 1 as const,
    permissions: ['aftersale:read', 'aftersale:review'],
    firstId: '9101',
    secondId: '9102',
    detailLink: '查看详情',
    backLink: '返回售后列表',
    submit: '提交审核',
    busy: '正在提交…',
    action: 'review',
  },
  {
    project: 'merchant-production',
    storageKey: 'morrow.merchant.accessToken',
    kind: 'reply',
    resource: 'reviews',
    api: '/mall4cloud_product/m/reviews',
    sysType: 1 as const,
    permissions: ['review:read', 'review:reply'],
    firstId: '9401',
    secondId: '9402',
    detailLink: '查看 / 回复',
    backLink: '返回评价列表',
    submit: '保存回复',
    busy: '正在保存…',
    action: 'reply',
  },
  {
    project: 'platform-production',
    storageKey: 'morrow.platform.accessToken',
    kind: 'audit',
    resource: 'reviews',
    api: '/mall4cloud_product/p/reviews',
    sysType: 2 as const,
    permissions: ['review:audit'],
    firstId: '9401',
    secondId: '9402',
    detailLink: '查看详情',
    backLink: '返回评价列表',
    submit: '提交评价审核',
    busy: '正在提交…',
    action: 'review',
  },
] as const

function contextRow(context: (typeof managementContexts)[number], id: string, completed = false) {
  if (context.kind === 'aftersale')
    return aftersale({
      aftersaleId: id,
      type: 'REFUND_ONLY',
      status: completed ? 'REFUNDING' : 'PENDING_REVIEW',
      evidence: [],
      version: completed ? 3 : 2,
    })
  return review({
    reviewId: id,
    status: context.kind === 'reply' || completed ? 'APPROVED' : 'PENDING',
    merchantReply: completed && context.kind === 'reply' ? '原记录的商家回复。' : null,
    images: [],
    appendContent: null,
    appendImages: [],
    version: completed ? 4 : 3,
  })
}

function deferred() {
  let release!: () => void
  const ready = new Promise<void>((resolve) => {
    release = resolve
  })
  return { ready, release }
}

for (const context of managementContexts) {
  test(`${context.kind} navigation resets busy state and ignores the previous write completion`, async ({
    page,
  }, info) => {
    test.skip(info.project.name !== context.project, `${context.project} only`)
    await asRole(page, context.storageKey, `${context.kind}-busy-token`)
    await page.route('**/api/mall4cloud_rbac/session', (route) =>
      route.fulfill({ json: session(context.sysType, [...context.permissions]) }),
    )
    const originalWrite = deferred()
    const nextWrite = deferred()
    const writes: string[] = []
    await page.route(`**/api${context.api}/**`, async (route) => {
      const path = new URL(route.request().url()).pathname.replace(/^\/api/, '')
      if (route.request().method() === 'POST') {
        const id = path.split('/').at(-2)!
        writes.push(id)
        await (id === context.firstId ? originalWrite.ready : nextWrite.ready)
        await route.fulfill({ json: envelope(contextRow(context, id, true)) })
      } else if (path.endsWith('/page')) {
        await route.fulfill({
          json: envelope({
            list: [contextRow(context, context.firstId), contextRow(context, context.secondId)],
            total: 2,
            pages: 1,
            pageNum: 1,
            pageSize: 20,
          }),
        })
      } else {
        await route.fulfill({ json: envelope(contextRow(context, path.split('/').at(-1)!)) })
      }
    })
    try {
      await page.goto(`/${context.resource}/${context.firstId}`)
      await expect(page.getByRole('button', { name: context.submit, exact: true })).toBeVisible()
      if (context.kind === 'reply') await page.getByLabel('回复内容').fill('原记录的商家回复。')
      await page.getByRole('button', { name: context.submit, exact: true }).click()
      await page.getByRole('button', { name: '确认提交' }).click()
      await expect.poll(() => writes).toEqual([context.firstId])
      await page.getByRole('link', { name: context.backLink, exact: true }).click()
      await page.getByRole('link', { name: context.detailLink, exact: true }).nth(1).click()
      if (context.kind === 'reply') await page.getByLabel('回复内容').fill('原记录的商家回复。')
      await expect(page.getByRole('button', { name: context.submit, exact: true })).toBeEnabled()
      await page.getByRole('button', { name: context.submit, exact: true }).click()
      await page.getByRole('button', { name: '确认提交' }).click()
      await expect.poll(() => writes).toEqual([context.firstId, context.secondId])
      const oldResponse = page.waitForResponse(
        (response) =>
          response.request().method() === 'POST' &&
          response.url().includes(`${context.api}/${context.firstId}/${context.action}`),
      )
      originalWrite.release()
      await oldResponse
      // Let the old response's client/finally handlers run before observing the new operation.
      await page.evaluate(
        () =>
          new Promise<void>((resolve) =>
            requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
          ),
      )
      const busyControl =
        context.kind === 'audit'
          ? page.getByRole('button', { name: /^(正在提交…|恢复原审核请求)$/ }).first()
          : page.getByRole('button', { name: context.busy, exact: true })
      await expect(busyControl).toBeDisabled()
      if (context.kind === 'audit') await expect(page.getByText('处理结果已更新。')).toHaveCount(0)
      nextWrite.release()
      await expect(page.getByRole('button', { name: context.busy, exact: true })).toHaveCount(0)
      expect(writes).toEqual([context.firstId, context.secondId])
    } finally {
      originalWrite.release()
      nextWrite.release()
    }
  })

  test(`${context.kind} permission loss invalidates an already running detail read`, async ({
    page,
  }, info) => {
    test.skip(info.project.name !== context.project, `${context.project} only`)
    await asRole(page, context.storageKey, `${context.kind}-permission-token`)
    const permissionRead = deferred()
    const detailRead = deferred()
    let rejectPermission = false
    let pendingPermissions = 0
    let detailReads = 0
    let lateDetailDelivered = false
    let writes = 0
    await page.route('**/api/mall4cloud_rbac/session', async (route) => {
      if (rejectPermission && (context.kind !== 'audit' || pendingPermissions === 0)) {
        pendingPermissions++
        await permissionRead.ready
        await route.fulfill({
          status: 503,
          json: envelope(null, 'SERVICE_UNAVAILABLE', '授权读取失败'),
        })
      } else {
        await route.fulfill({ json: session(context.sysType, [...context.permissions]) })
      }
    })
    await page.route(`**/api${context.api}/**`, async (route) => {
      if (route.request().method() === 'POST') {
        writes++
        await route.fulfill({ json: envelope(contextRow(context, context.firstId, true)) })
        return
      }
      detailReads++
      if (detailReads > 1) await detailRead.ready
      try {
        await route.fulfill({ json: envelope(contextRow(context, context.firstId)) })
      } finally {
        if (detailReads > 1) lateDetailDelivered = true
      }
    })
    try {
      await page.goto(`/${context.resource}/${context.firstId}`)
      await expect(page.getByRole('button', { name: context.submit, exact: true })).toBeVisible()
      if (context.kind === 'reply') await page.getByLabel('回复内容').fill('原记录的商家回复。')
      rejectPermission = true
      await page.getByRole('button', { name: context.submit, exact: true }).click()
      if (context.kind === 'reply') await page.getByRole('button', { name: '确认提交' }).click()
      await expect.poll(() => pendingPermissions).toBeGreaterThan(0)
      await page.getByRole('button', { name: '刷新', exact: true }).click()
      await expect.poll(() => detailReads).toBe(2)
      permissionRead.release()
      await expect(page.getByText('授权读取失败').first()).toBeVisible()
      detailRead.release()
      await expect.poll(() => lateDetailDelivered).toBe(true)
      await page.evaluate(
        () =>
          new Promise<void>((resolve) =>
            requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
          ),
      )
      await expect(page.getByRole('button', { name: context.submit, exact: true })).toHaveCount(0)
      await expect(page.locator('article.review-detail, article.management-detail')).toHaveCount(0)
      if (context.kind === 'audit') {
        await expect(page.getByRole('heading', { name: '评价内容', exact: true })).toHaveCount(0)
      }
      expect(writes).toBe(0)
    } finally {
      permissionRead.release()
      detailRead.release()
    }
  })
}

test('merchant refund UNKNOWN is query-only and FAILED recovery keeps the original refund version and key', async ({
  page,
}, info) => {
  test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
  await asRole(page, 'morrow.merchant.accessToken', 'merchant-refund-token')
  await page.route('**/api/mall4cloud_rbac/session', (route) =>
    route.fulfill({ json: session(1, ['aftersale:read', 'refund:retry']) }),
  )
  await page.route('**/api/mall4cloud_order/m/aftersales/9101', (route) =>
    route.fulfill({
      json: envelope(aftersale({ status: 'REFUNDING', refundId: '9601', version: 17 })),
    }),
  )
  let current = refund()
  await page.route('**/api/mall4cloud_payment/m/refunds/9601', (route) =>
    route.fulfill({ json: envelope(current) }),
  )
  const writes: Array<{ body: unknown; key: string | undefined }> = []
  await page.route('**/api/mall4cloud_payment/m/refunds/9601/retry', async (route) => {
    writes.push({
      body: route.request().postDataJSON(),
      key: route.request().headers()['idempotency-key'],
    })
    if (writes.length === 1) {
      current = refund({ status: 'UNKNOWN', version: 3 })
      await route.fulfill({
        status: 503,
        json: {
          code: 'SERVICE_UNAVAILABLE',
          msg: '渠道暂未确认',
          data: null,
          requestId: 'REQ_refund_unknown',
          details: { operationState: 'UNKNOWN', retryable: true },
        },
      })
    } else {
      current = refund({ status: 'PROCESSING', version: 5 })
      await route.fulfill({ json: envelope(current) })
    }
  })
  await page.goto('/aftersales/9101')
  await expect(page.getByText(/退款状态：UNKNOWN/)).toBeVisible()
  await expect(page.getByRole('button', { name: '重试原退款单', exact: true })).toHaveCount(0)
  expect(writes).toHaveLength(0)
  current = refund({ status: 'FAILED', failureReason: '明确失败', version: 2 })
  await page.getByRole('button', { name: '查询原退款单', exact: true }).click()
  await page.getByRole('button', { name: '重试原退款单', exact: true }).click()
  await expect(page.getByText('渠道暂未确认')).toBeVisible()
  await page.getByRole('button', { name: '查询原退款单', exact: true }).click()
  await expect(page.getByText(/退款状态：UNKNOWN/)).toBeVisible()
  expect(writes).toHaveLength(1)
  await expect(page.getByRole('button', { name: '恢复原退款重试', exact: true })).toHaveCount(0)
  current = refund({ status: 'FAILED', version: 4 })
  await page.getByRole('button', { name: '查询原退款单', exact: true }).click()
  await page.getByRole('button', { name: '恢复原退款重试', exact: true }).click()
  await expect(page.getByText(/退款状态：PROCESSING/)).toBeVisible()
  expect(writes).toHaveLength(2)
  expect(writes[0].body).toEqual({ version: 2 })
  expect(writes[1].body).toEqual(writes[0].body)
  expect(writes[0].key).toBeTruthy()
  expect(writes[1].key).toBe(writes[0].key)
})

for (const mismatch of [false, true]) {
  test(`merchant refund retry rejects ${mismatch ? 'a foreign aftersale projection' : 'missing retry permission'}`, async ({
    page,
  }, info) => {
    test.skip(info.project.name !== 'merchant-production', 'merchant production site only')
    await asRole(page, 'morrow.merchant.accessToken', 'merchant-refund-negative-token')
    await page.route('**/api/mall4cloud_rbac/session', (route) =>
      route.fulfill({
        json: session(1, mismatch ? ['aftersale:read', 'refund:retry'] : ['aftersale:read']),
      }),
    )
    await page.route('**/api/mall4cloud_order/m/aftersales/9101', (route) =>
      route.fulfill({ json: envelope(aftersale({ status: 'REFUNDING', refundId: '9601' })) }),
    )
    await page.route('**/api/mall4cloud_payment/m/refunds/9601', (route) =>
      route.fulfill({
        json: envelope(refund({ status: 'FAILED', ...(mismatch ? { aftersaleId: '9199' } : {}) })),
      }),
    )
    let writes = 0
    await page.route('**/api/mall4cloud_payment/m/refunds/9601/retry', (route) => {
      writes++
      return route.fulfill({ json: envelope(refund()) })
    })
    await page.goto('/aftersales/9101')
    if (mismatch)
      await expect(page.getByText('退款记录与当前售后或授权金额不一致，已停止操作。')).toBeVisible()
    else await expect(page.getByText(/退款状态：FAILED/)).toBeVisible()
    await expect(page.getByRole('button', { name: '重试原退款单', exact: true })).toHaveCount(0)
    expect(writes).toBe(0)
  })
}

for (const role of ['merchant', 'platform'] as const) {
  test(`${role} hot-search filters, pagination, and writes keep title separate from content`, async ({
    page,
  }, info) => {
    test.skip(info.project.name !== `${role}-production`, `${role} production site only`)
    const sysType = role === 'merchant' ? 1 : 2
    await asRole(
      page,
      role === 'merchant' ? 'morrow.merchant.accessToken' : 'morrow.platform.accessToken',
      `${role}-hot-search-token`,
    )
    await page.route('**/api/mall4cloud_rbac/session', (route) =>
      route.fulfill({ json: session(sysType, ['adm-hot:read', 'adm-hot:write']) }),
    )

    const scopedShopId = role === 'merchant' ? '2001' : '0'
    const pageReads: Array<Record<string, string | null>> = []
    let createdBody: Record<string, unknown> | undefined
    let updatedBody: Record<string, unknown> | undefined
    await page.route('**/api/mall4cloud_multishop/admin/hot_search/page**', async (route) => {
      const params = new URL(route.request().url()).searchParams
      const pageNum = Number(params.get('pageNum') || 1)
      const pageSize = Number(params.get('pageSize') || 10)
      pageReads.push({
        pageNum: params.get('pageNum'),
        pageSize: params.get('pageSize'),
        title: params.get('title'),
        content: params.get('content'),
        status: params.get('status'),
        keyword: params.get('keyword'),
      })
      await route.fulfill({
        json: envelope({
          list: [
            {
              hotSearchId: '9822',
              shopId: scopedShopId,
              title: '课程页标题',
              content: '不同的搜索词',
              seq: 8,
              status: 1,
              version: 1,
            },
          ],
          total: 25,
          pages: Math.ceil(25 / pageSize),
          pageNum,
          pageSize,
        }),
      })
    })
    await page.route(/\/api\/mall4cloud_multishop\/admin\/hot_search(?:\?.*)?$/, async (route) => {
      if (route.request().method() === 'PUT') {
        updatedBody = route.request().postDataJSON() as Record<string, unknown>
        await route.fulfill({
          json: envelope({
            hotSearchId: '9822',
            shopId: scopedShopId,
            ...(updatedBody || {}),
            version: 2,
          }),
        })
        return
      }
      if (route.request().method() !== 'POST') {
        await route.fulfill({
          json: envelope({
            hotSearchId: '9822',
            shopId: scopedShopId,
            title: '课程页标题',
            content: '不同的搜索词',
            seq: 8,
            status: 1,
            version: 1,
          }),
        })
        return
      }
      createdBody = route.request().postDataJSON() as Record<string, unknown>
      await route.fulfill({
        json: envelope({
          hotSearchId: '9822',
          shopId: scopedShopId,
          ...(createdBody || {}),
          version: 1,
        }),
      })
    })

    await page.goto('/hot-search')
    await expect.poll(() => pageReads.length).toBe(1)
    expect(pageReads[0]).toMatchObject({ pageNum: '1', pageSize: '10' })

    await page.getByLabel('标题', { exact: true }).fill('课程')
    await page.getByLabel('内容', { exact: true }).fill('Java')
    await page.getByRole('combobox', { name: '状态', exact: true }).selectOption('1')
    await page.getByRole('button', { name: '查询', exact: true }).click()
    await expect
      .poll(() => pageReads.at(-1))
      .toMatchObject({
        pageNum: '1',
        pageSize: '10',
        title: '课程',
        content: 'Java',
        status: '1',
        keyword: null,
      })

    await page.getByRole('button', { name: '下一页', exact: true }).click()
    await expect
      .poll(() => pageReads.at(-1))
      .toMatchObject({
        pageNum: '2',
        title: '课程',
        content: 'Java',
        status: '1',
        pageSize: '10',
      })
    await page.getByRole('combobox', { name: '每页', exact: true }).selectOption('20')
    await expect
      .poll(() => pageReads.at(-1))
      .toMatchObject({
        pageNum: '1',
        pageSize: '20',
        title: '课程',
        content: 'Java',
        status: '1',
      })
    await page.getByRole('combobox', { name: '每页', exact: true }).selectOption('50')
    await expect
      .poll(() => pageReads.at(-1))
      .toMatchObject({
        pageNum: '1',
        pageSize: '50',
        title: '课程',
        content: 'Java',
        status: '1',
      })
    await page.getByRole('button', { name: '重置', exact: true }).click()
    await expect
      .poll(() => pageReads.at(-1))
      .toMatchObject({
        pageNum: '1',
        pageSize: '50',
        title: null,
        content: null,
        status: null,
      })

    const editor = page.locator('form').filter({ has: page.getByLabel('热搜词', { exact: true }) })
    await page.getByRole('button', { name: '新增', exact: true }).click()
    await editor.getByLabel('标题', { exact: true }).fill('课程页标题')
    await editor.getByLabel('热搜词', { exact: true }).fill('不同的搜索词')
    await page.getByLabel('排序', { exact: true }).fill('8')
    await page.getByRole('button', { name: '保存', exact: true }).click()
    await expect
      .poll(() => createdBody)
      .toEqual({
        title: '课程页标题',
        content: '不同的搜索词',
        seq: 8,
        status: 1,
      })
    await expect(page.getByRole('row').filter({ hasText: '课程页标题' })).toBeVisible()
    await expect(page.getByText('搜索词 不同的搜索词', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: '编辑', exact: true }).first().click()
    await expect(editor.getByRole('heading', { name: '编辑' })).toBeVisible()
    await expect(editor.getByLabel('标题', { exact: true })).toHaveValue('课程页标题')
    await editor.getByLabel('标题', { exact: true }).fill('更新后的标题')
    await editor.getByLabel('热搜词', { exact: true }).fill('更新后的内容')
    await expect(page.getByLabel('标题', { exact: true }).first()).toHaveValue('')
    await page.getByRole('button', { name: '保存', exact: true }).click()
    await expect
      .poll(() => updatedBody)
      .toMatchObject({
        hotSearchId: '9822',
        title: '更新后的标题',
        content: '更新后的内容',
        seq: 8,
        status: 1,
        version: 1,
      })
  })
}
