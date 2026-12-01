import { expect, it } from 'vitest'
import { allocatePaidGoods, initialiseOrder } from './order-state'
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
