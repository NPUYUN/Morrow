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
