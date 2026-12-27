import { expect, test, type Page } from '@playwright/test'
import { fixtures, success } from './fixtures'

function order(orderId = '701', status = 3, version = 4) {
  return {
    orderId,
    shopId: '77',
    shopName: `店铺${orderId}`,
    paymentGroupId: 'PG1',
    total: 1000,
    actualTotal: 1000,
    status,
    version,
    createTime: '2026-12-01T01:00:00Z',
    totalNum: 1,
    availableActions:
      status === 3
        ? ['CONFIRM_RECEIPT', 'VIEW_LOGISTICS']
        : status === 1
          ? ['CANCEL_UNPAID']
          : ['REVIEW', 'APPLY_AFTERSALE'],
    orderItems: [
      {
        orderItemId: '801',
        spuId: '100',
        skuId: '201',
        spuName: `商品${orderId}`,
        skuName: '默认规格',
        count: 1,
        price: 1000,
        paidGoodsFee: 1000,
        refundableFee: 1000,
        refundableQuantity: 1,
        reviewable: status === 5,
      },
    ],
  }
}
async function setup(page: Page) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'account-a'))
}

test('deleting a completed order uses its version and refreshes only the customer order list', async ({
  page,
}) => {
  await setup(page)
  const completed = { ...order('701', 5), availableActions: ['DELETE_RECORD'] }
  const active = order('702', 3)
  const writes: Array<{ method: string; version: string | null }> = []
  await page.route('**/api/mall4cloud_order/p/myOrder/search_order*', (route) => {
    const list = writes.length ? [active] : [completed, active]
    return route.fulfill({
      json: success({ list, total: list.length, pages: 1, pageNum: 1, pageSize: 10 }),
    })
  })
  await page.route('**/api/mall4cloud_order/p/myOrder/701*', (route) => {
    writes.push({
      method: route.request().method(),
      version: new URL(route.request().url()).searchParams.get('version'),
    })
    return route.fulfill({ json: success(null) })
  })

  await page.goto('/orders')
  const remove = page.getByRole('button', { name: '删除订单记录', exact: true })
  await expect(remove).toHaveCount(1)
  await remove.click()
  await page.getByRole('dialog').getByRole('button', { name: '返回', exact: true }).click()
  expect(writes).toEqual([])
  await remove.click()
  await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByText('订单记录已删除。')).toBeVisible()
  await expect(page.getByText('商品701', { exact: true })).toHaveCount(0)
  await expect(page.getByText('商品702', { exact: true })).toBeVisible()
  expect(writes).toEqual([{ method: 'DELETE', version: '4' }])
})

test('detail receipt requires confirmation and renders only the returned completed order', async ({
  page,
}) => {
  await setup(page)
  const writes: object[] = []
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(order()) }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/receipt/701', (route) => {
    writes.push(route.request().postDataJSON())
    return route.fulfill({ json: success(order('701', 5, 5)) })
  })
  await page.goto('/orders/701')
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('全部商品')
  expect(writes).toEqual([])
  await page.getByRole('dialog').getByRole('button', { name: '返回', exact: true }).click()
  expect(writes).toEqual([])
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认', exact: true }).click()
  await expect(page.getByRole('heading', { name: '已完成', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '评价此商品', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '申请此明细售后', exact: true })).toBeVisible()
  expect(writes).toEqual([{ version: 4 }])
})

test('uncertain receipt persists across reload and is resolved by reading, never blind replay', async ({
  page,
}) => {
  await setup(page)
  let completed = false,
    writes = 0
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(completed ? order('701', 5, 5) : order()) }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/receipt/701', (route) => {
    writes++
    return route.abort('failed')
  })
  await page.goto('/orders/701')
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认', exact: true }).click()
  await expect(page.getByRole('button', { name: '收货结果待核对', exact: true })).toBeDisabled()
  await page.reload()
  await expect(page.getByRole('button', { name: '收货结果待核对', exact: true })).toBeDisabled()
  completed = true
  await page.getByRole('button', { name: '查询订单状态', exact: true }).click()
  await expect(page.getByRole('heading', { name: '已完成', exact: true })).toBeVisible()
  expect(writes).toBe(1)
})

test('a receipt response for another order is uncertain and cannot enable a second receipt', async ({
  page,
}) => {
  await setup(page)
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(order()) }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/receipt/701', (route) =>
    route.fulfill({ json: success(order('702', 5, 5)) }),
  )
  await page.goto('/orders/701')
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认', exact: true }).click()
  await expect(page.getByRole('button', { name: '收货结果待核对', exact: true })).toBeDisabled()
  await expect(page.getByText('商品702', { exact: true })).toHaveCount(0)
})

test('closing a detail page also closes its pending confirmation without sending a request', async ({
  page,
}) => {
  await setup(page)
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(order()) }),
  )
  let writes = 0
  page.on('request', (request) => {
    if (request.url().includes('/receipt/')) writes++
  })
  await page.goto('/')
  await page.goto('/orders/701')
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.goBack()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(writes).toBe(0)
})

test('late receipt success cannot alter another account or recreate its recovery markers', async ({
  page,
}) => {
  await setup(page)
  let release!: () => void
  const pending = new Promise<void>((resolve) => {
    release = resolve
  })
  let started = false
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(order()) }),
  )
  await page.route('**/api/mall4cloud_order/p/myOrder/receipt/701', async (route) => {
    started = true
    await pending
    await route.fulfill({ json: success(order('701', 5, 5)) }).catch(() => {})
  })
  await page.goto('/orders/701')
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '确认', exact: true }).click()
  await expect.poll(() => started).toBe(true)
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(page).toHaveURL(/\/$/)
  release()
  await expect(page.getByText('订单已按服务端返回状态更新。', { exact: true })).toHaveCount(0)
  expect(
    await page.evaluate(() =>
      Object.keys(sessionStorage).filter(
        (key) => key.startsWith('morrow.receipt.') || key.startsWith('morrow.idempotency.'),
      ),
    ),
  ).toEqual([])
})

for (const value of [null, order('702')])
  test(`detail rejects ${value ? 'foreign identity' : 'null'} without showing another order`, async ({
    page,
  }) => {
    await setup(page)
    await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
      route.fulfill({ json: success(value) }),
    )
    await page.goto('/orders/701')
    await expect(page.getByRole('alert')).toContainText(
      value ? '返回的订单与当前页面不一致' : '契约不符',
    )
    await expect(page.getByText('商品702', { exact: true })).toHaveCount(0)
    await expect(page.getByRole('button', { name: '确认收货', exact: true })).toHaveCount(0)
  })

test('a server-eligible append action links to owned reviews instead of an unavailable button', async ({
  page,
}) => {
  await setup(page)
  const value = { ...order('701', 5, 5), availableActions: ['APPEND_REVIEW'] }
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({ json: success(value) }),
  )
  await page.goto('/orders/701')
  await expect(page.getByRole('link', { name: '查看与追加评价', exact: true })).toHaveAttribute(
    'href',
    '/account/reviews',
  )
  await expect(page.getByRole('button', { name: /追加评价.*暂不可用/ })).toHaveCount(0)
})

test('order detail renders immutable snapshots and preserves unknown allocation fields', async ({
  page,
}) => {
  await setup(page)
  let snapshots = true
  await page.route('**/api/mall4cloud_order/p/myOrder/order_detail*', (route) =>
    route.fulfill({
      json: success({
        ...order('701', 5),
        fees: snapshots
          ? { goodsFee: 1000, discountFee: 0, pointsFee: 0, freightFee: 200, payableFee: 1200 }
          : null,
        remarks: snapshots ? '请放在合成收货点' : null,
        invoice: snapshots
          ? { type: 'ORDINARY', title: '合成发票抬头', taxNumber: 'TESTONLY' }
          : null,
        orderAddr: snapshots
          ? {
              consignee: '合成收货人',
              mobile: '19900000001',
              provinceId: '610000',
              cityId: '610100',
              areaId: '610116',
              province: '陕西省',
              city: '西安市',
              area: '长安区',
              addr: '下单时的地址快照',
              postCode: null,
              unavailableReason: null,
            }
          : null,
        allocations: snapshots
          ? [
              {
                orderItemId: '801',
                skuId: '201',
                goodsFee: 1000,
                payableGoodsFee: 1000,
                shopCouponFee: null,
                platformCouponFee: null,
                pointsFee: null,
                rewardPoints: null,
                unavailableReason: '未保存逐行分类',
              },
            ]
          : [],
        unavailableReasons: {
          fees: '历史费用快照缺失',
          remarks: '历史备注快照缺失',
          invoice: '历史发票快照缺失',
          orderAddr: '历史地址快照缺失',
        },
      }),
    }),
  )
  await page.goto('/orders/701')
  await expect(page.getByText('请放在合成收货点', { exact: true })).toBeVisible()
  await expect(page.getByText('合成发票抬头', { exact: true })).toBeVisible()
  await expect(page.getByText(/下单时的地址快照/)).toBeVisible()
  await page.getByText('查看费用分摊', { exact: true }).click()
  await expect(page.getByText('暂无明细', { exact: true })).toHaveCount(3)
  const fees = page
    .locator('section.trade-section')
    .filter({ has: page.getByRole('heading', { name: '费用明细', exact: true }) })
  await expect(fees).toContainText('¥12.00')
  snapshots = false
  await page.reload()
  await expect(page.getByText('历史费用快照缺失', { exact: true })).toBeVisible()
  await expect(page.getByText('历史发票快照缺失', { exact: true })).toBeVisible()
  await expect(page.getByText('历史地址快照缺失', { exact: true })).toBeVisible()
  await expect(page.getByText('合成发票抬头', { exact: true })).toHaveCount(0)
})
