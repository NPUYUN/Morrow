import { expect, it } from 'vitest'
import { allocatePaidGoods, initialiseOrder, prototypeAddress, prototypeOrder } from './order-state'
import { parseAddress, parseOrderDetail, parseOrderPage } from '../api/trade'
import { syncInventory } from './inventory-state'
import { canAppendReview } from '../lib/review'
it('allocates paid goods in integer cents without refunding freight or losing rounding cents', () => {
  expect(
    allocatePaidGoods([{ itemTotalFee: 100 }, { itemTotalFee: 100 }, { itemTotalFee: 100 }], 100),
  ).toEqual([34, 33, 33])
  const result = allocatePaidGoods(
    [{ itemTotalFee: 999999999999 }, { itemTotalFee: 1 }],
    999999999999,
  )
  expect(result.reduce((s, n) => s + n, 0)).toBe(999999999999)
})
it('new unpaid orders become refundable in the same session after payment', () => {
  const order: any = {
    status: 1,
    actualTotal: 271,
    freightFee: 20,
    orderItems: [
      { count: 2, price: 100, spuTotalAmount: 200 },
      { count: 1, price: 100, spuTotalAmount: 100 },
    ],
  }
  initialiseOrder(order)
  expect(order.orderItems.map((i: any) => i.refundableQuantity)).toEqual([0, 0])
  order.status = 2
  initialiseOrder(order, true)
  expect(order.version).toBe(1)
  expect(order.orderItems.reduce((n: number, i: any) => n + i.refundableFee, 0)).toBe(251)
  expect(order.orderItems.map((i: any) => i.refundableQuantity)).toEqual([2, 1])
})
it('inventory covers every SKU, preserves adjustments and updates after product edits and removal', () => {
  const state: any = {
    products: [],
    resources: {
      'merchant.products': [
        {
          id: '1',
          name: '耳机',
          skus: [
            { name: '标准', stock: 8, price: 9 },
            { name: '礼盒', stock: 0, price: 12 },
          ],
        },
      ],
      'merchant.inventory': [],
    },
  }
  syncInventory(state)
  const ids = state.resources['merchant.inventory'].map((s: any) => s.skuId)
  expect(new Set(ids).size).toBe(2)
  state.resources['merchant.inventory'][1].stock = 4
  syncInventory(state)
  expect(state.resources['merchant.products'][0].skus[1].stock).toBe(4)
  state.resources['merchant.products'][0].skus[0].stock = 11
  syncInventory(state, false)
  expect(state.resources['merchant.inventory'][0].stock).toBe(11)
  expect(state.resources['merchant.inventory'].map((s: any) => s.skuId)).toEqual(ids)
  state.resources['merchant.products'] = []
  syncInventory(state, false)
  expect(state.resources['merchant.inventory']).toEqual([])
})
it('append actions respect frozen canAppend and completed append state', () => {
  const row = { orderId: '1', orderItemId: '2' }
  expect(canAppendReview(row)).toBe(true)
  for (const patch of [
    { canAppend: false },
    { append: { content: '已追加' } },
    { appendContent: '已追加' },
    { appendCreatedAt: '2026-11-30T02:00:00Z' },
  ])
    expect(canAppendReview({ ...row, ...patch })).toBe(false)
})

it('projects prototype addresses with durable region/version fields and explicit unknown regions', () => {
  const known = prototypeAddress({
    addrId: '501',
    consignee: '林同学',
    mobile: '13800000000',
    province: '陕西省',
    city: '西安市',
    area: '长安区',
    addr: '校园收件处',
    isDefault: 1,
  })
  expect(parseAddress(known)).toMatchObject({
    provinceId: '610000',
    cityId: '610100',
    areaId: '610116',
    version: 1,
  })
  const unknown = prototypeAddress({
    ...known,
    province: '历史省份',
    city: '历史城市',
    area: '历史区县',
    provinceId: null,
    cityId: null,
    areaId: null,
  })
  expect(parseAddress(unknown).unavailableReason).toBeTruthy()
})

it('keeps prototype summaries and immutable detail snapshots compatible with current strict parsers', () => {
  const address = prototypeAddress({
    addrId: '501',
    consignee: '林同学',
    mobile: '13800000000',
    province: '陕西省',
    city: '西安市',
    area: '长安区',
    addr: '校园收件处',
    isDefault: 1,
  })
  const order: any = {
    orderId: '901',
    paymentGroupId: 'G901',
    shopId: '1',
    shopName: '演示店铺',
    status: 1,
    total: 100,
    actualTotal: 100,
    totalNum: 1,
    createTime: '2026-11-28T02:30:00Z',
    orderAddr: { ...address },
    orderItems: [
      {
        orderItemId: '401',
        spuId: '100',
        skuId: '200',
        spuName: '演示商品',
        skuName: '标准款',
        pic: '',
        count: 1,
        price: 100,
        spuTotalAmount: 100,
      },
    ],
  }
  const unpaid = parseOrderPage({
    list: [prototypeOrder(order)],
    total: 1,
    pages: 1,
    pageNum: 1,
    pageSize: 20,
  })
  expect(unpaid.list[0].actualTotal).toBeNull()
  expect(unpaid.list[0].availableActions).toEqual(['PAY', 'CANCEL_UNPAID'])
  order.status = 3
  order.payTime = '2026-11-28T02:35:00Z'
  initialiseOrder(order, true)
  address.addr = '修改后的地址簿地址'
  const detail = parseOrderDetail(
    prototypeOrder(order, true, [{ date: '2026-11-28 10:30', content: '演示轨迹' }]),
  )
  expect(detail.orderAddr?.addr).toBe('校园收件处')
  expect(detail.orderAddr).not.toHaveProperty('addrId')
  expect(detail.allocations[0]).toMatchObject({ orderItemId: '401', payableGoodsFee: 100 })
  expect(detail.logistics.events[0].time).toBe('2026-11-28T02:30:00.000Z')
  expect(detail.availableActions).toContain('CONFIRM_RECEIPT')
})
