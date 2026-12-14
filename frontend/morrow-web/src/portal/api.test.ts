import { expect, it } from 'vitest'
import { isDashboard } from './api'

const dashboard = {
  pendingOrders: 2,
  pendingAftersales: 0,
  pendingApplications: 1,
  pendingProducts: 3,
  unrepliedReviews: 0,
  recentOrders: [
    {
      orderId: 'order-1',
      paymentGroupId: 'payment-1',
      shopId: 'shop-1',
      shopName: '示例店铺',
      status: 2,
      actualTotal: null,
      total: 1299,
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
          price: 1299,
          refundableFee: null,
          refundableQuantity: null,
          aftersaleEligible: false,
        },
      ],
      version: 4,
      availableActions: ['CANCEL_UNPAID'],
      cancelRefundStatus: null,
    },
  ],
  recentApplications: [
    {
      shopName: '申请店铺',
      contactName: '联系人',
      contactPhone: '13800000000',
      categoryIds: ['category-1'],
      description: '',
      businessAddress: '地址',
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
}

it('accepts complete dashboard projections without replacing null actualTotal', () => {
  expect(isDashboard(dashboard)).toBe(true)
})

it('rejects malformed recent rows, counts, and non-UTC timestamps', () => {
  expect(isDashboard({ ...dashboard, pendingOrders: -1 })).toBe(false)
  expect(
    isDashboard({
      ...dashboard,
      recentOrders: [{ ...dashboard.recentOrders[0], orderItems: null }],
    }),
  ).toBe(false)
  expect(
    isDashboard({
      ...dashboard,
      recentApplications: [{ ...dashboard.recentApplications[0], applicationId: null }],
    }),
  ).toBe(false)
  expect(isDashboard({ ...dashboard, generatedAt: '2026-11-29T02:00:00+08:00' })).toBe(false)
})
