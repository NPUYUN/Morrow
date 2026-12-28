import type { Page } from '@playwright/test'

export function success<T>(data: T) {
  const payload = normalizeOrderPayload(data)
  return {
    code: '00000',
    data: payload,
    msg: 'ok',
    requestId: 'REQ_browser_fixture',
    serverTime: '2026-11-29T02:00:00Z',
  }
}

function normalizeOrderPayload(value: unknown): unknown {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return value
  const row = value as Record<string, any>
  if (
    Array.isArray(row.list) &&
    row.list.some((item: any) => item && typeof item === 'object' && 'orderItems' in item)
  ) {
    const pageSize = row.pageSize ?? 20
    const total = row.total ?? row.list.length
    return {
      ...row,
      list: row.list.map((item: any) => normalizeOrder(item, false)),
      total,
      pages: row.pages ?? Math.ceil(total / pageSize),
      pageNum: row.pageNum ?? 1,
      pageSize,
    }
  }
  return 'orderItems' in row ? normalizeOrder(row, !('list' in row)) : value
}

function normalizeOrder(value: Record<string, any>, detail: boolean) {
  const sourceItems = Array.isArray(value.orderItems) ? value.orderItems : []
  const orderItems = (
    sourceItems.length
      ? sourceItems
      : [
          {
            orderItemId: '9002',
            spuId: '9003',
            skuId: '9004',
            spuName: '合成商品',
            skuName: '默认规格',
            count: 1,
            price: 100,
          },
        ]
  ).map((item: Record<string, any>, index: number) => {
    const count = Number.isSafeInteger(item.count) && item.count > 0 ? item.count : 1
    const price = Number.isSafeInteger(item.price) && item.price >= 0 ? item.price : 100
    const nullable = [
      'paidGoodsFee',
      'refundedFee',
      'refundedQuantity',
      'refundableFee',
      'refundableQuantity',
    ]
    const hasUnknown = nullable.some((key) => item[key] === undefined || item[key] === null)
    return {
      orderItemId: item.orderItemId ?? String(9002 + index),
      spuId: item.spuId ?? '9003',
      skuId: item.skuId ?? '9004',
      spuName: item.spuName ?? '合成商品',
      skuName: item.skuName ?? '默认规格',
      pic: item.pic ?? '',
      count,
      price,
      spuTotalAmount: item.spuTotalAmount ?? price * count,
      paidGoodsFee: item.paidGoodsFee ?? null,
      refundedFee: item.refundedFee ?? null,
      refundedQuantity: item.refundedQuantity ?? null,
      refundableFee: item.refundableFee ?? null,
      refundableQuantity: item.refundableQuantity ?? null,
      afterSaleUnavailableReason:
        item.afterSaleUnavailableReason ?? (hasUnknown ? '合成夹具未提供可核验退款台账' : null),
      reviewable: item.reviewable ?? false,
      appendReviewable: item.appendReviewable ?? false,
    }
  })
  const actualTotal = value.actualTotal === undefined ? null : value.actualTotal
  const refundableFee = value.refundableFee === undefined ? null : value.refundableFee
  const refundableQuantity =
    value.refundableQuantity === undefined ? null : value.refundableQuantity
  const afterSaleEligible = value.afterSaleEligible === undefined ? null : value.afterSaleEligible
  const order = {
    ...value,
    orderId: value.orderId ?? '9001',
    paymentGroupId: value.paymentGroupId ?? null,
    shopId: value.shopId ?? '9005',
    shopName: value.shopName ?? '合成店铺',
    status: value.status ?? 1,
    ...(detail ? { isPayed: value.isPayed ?? null } : {}),
    total:
      value.total ?? orderItems.reduce((sum: number, item: any) => sum + item.spuTotalAmount, 0),
    totalNum: value.totalNum ?? orderItems.reduce((sum: number, item: any) => sum + item.count, 0),
    actualTotal,
    actualTotalUnavailableReason:
      value.actualTotalUnavailableReason ??
      (actualTotal === null ? '合成夹具未提供已确认实付快照' : null),
    paymentUnavailableReason: value.paymentUnavailableReason ?? null,
    afterSaleEligible,
    refundableFee,
    refundableQuantity,
    afterSaleUnavailableReason:
      value.afterSaleUnavailableReason ??
      (refundableFee === null || refundableQuantity === null || afterSaleEligible === null
        ? '合成夹具未提供可核验售后台账'
        : null),
    version: value.version ?? 1,
    availableActions: value.availableActions ?? [],
    cancelRefundStatus: value.cancelRefundStatus ?? null,
    createTime: value.createTime ?? '2026-12-01T00:00:00Z',
    orderItems,
  }
  if (!detail) return order
  const unavailableReasons = { ...(value.unavailableReasons ?? {}) }
  const orderAddr = value.orderAddr === undefined ? null : value.orderAddr
  if (orderAddr === null) unavailableReasons.orderAddr ??= '合成夹具未提供成交时地址快照'
  const fees = value.fees === undefined ? null : value.fees
  if (fees === null) unavailableReasons.fees ??= '合成夹具未提供结算费用快照'
  const allocations = value.allocations ?? []
  if (!allocations.length) unavailableReasons.allocations ??= '合成夹具未提供逐明细分摊快照'
  const invoice = value.invoice === undefined ? { type: 'NONE' } : value.invoice
  if (invoice === null) unavailableReasons.invoice ??= '合成夹具未提供发票快照'
  const remarks = value.remarks === undefined ? '' : value.remarks
  if (remarks === null) unavailableReasons.remarks ??= '合成夹具未提供备注快照'
  const snapshot =
    orderAddr && typeof orderAddr === 'object'
      ? {
          consignee: null,
          mobile: null,
          provinceId: null,
          cityId: null,
          areaId: null,
          province: null,
          city: null,
          area: null,
          addr: null,
          postCode: null,
          unavailableReason: '合成夹具地址资料不完整',
          ...orderAddr,
        }
      : null
  return {
    ...order,
    fees,
    allocations,
    invoice,
    remarks,
    orderAddr: snapshot,
    payTime: value.payTime ?? null,
    deliveryTime: value.deliveryTime ?? null,
    finallyTime: value.finallyTime ?? null,
    cancelTime: value.cancelTime ?? null,
    logistics: value.logistics ?? {
      carrierCode: null,
      carrierName: null,
      trackingNumber: null,
      mode: null,
      status: 'UNAVAILABLE',
      events: [],
      updatedAt: null,
      unavailableReason: '合成夹具未提供物流记录',
    },
    unavailableReasons,
  }
}

export function failure(
  code: string,
  msg: string,
  operationState: 'REJECTED' | 'PROCESSING' | 'UNKNOWN' = 'REJECTED',
) {
  return {
    code,
    msg,
    data: null,
    requestId: 'REQ_browser_fixture',
    details: {
      fieldErrors: [],
      relatedIds: [],
      retryable: operationState !== 'REJECTED',
      operationState,
    },
  }
}

export const products = Array.from({ length: 20 }, (_, index) => ({
  spuId: String(100 + index),
  spuName: [
    '轻量保温杯 500ml 随行水杯',
    '无线降噪蓝牙耳机',
    '纯棉休闲短袖 T 恤',
    '桌面折叠收纳盒',
    '便携充电宝 10000mAh',
  ][index % 5],
  priceFee: 2990 + index * 100,
  mainImgUrl: '',
  hasStock: index !== 4,
  saleNum: 100 + index,
}))
export const detail = {
  saleStatus: 'ON_SALE',
  spuId: '100',
  name: products[0].spuName,
  priceFee: 2990,
  mainImgUrl: '',
  totalStock: 8,
  detail: '食品接触用不锈钢内胆。容量 500ml。',
  skus: [
    { skuId: '201', skuName: '米白色 · 500ml', stock: 5, priceFee: 2990 },
    { skuId: '202', skuName: '深蓝色 · 500ml', stock: 3, priceFee: 3990 },
    { skuId: '203', skuName: '浅绿色 · 500ml', stock: 0, priceFee: 2990 },
  ],
}
const catalogProducts = Array.from({ length: 40 }, (_, index) => ({
  ...products[index % products.length],
  spuId: String(100 + index),
}))

// Contract fixtures exist only in Playwright; the shipped application has no mock switch.
export async function fixtures(page: Page) {
  const changes: Record<string, unknown>[] = []
  let count = 2,
    checked = 1,
    deleted = false,
    cartItemId = '301'
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const url = new URL(route.request().url()),
        body = route.request().postDataJSON()
      let data: unknown = []
      if (
        url.pathname === '/api/mall4cloud_multishop/ua/storefront/home' &&
        url.searchParams.get('shopId') === '0' &&
        url.searchParams.get('client') === 'WEB'
      ) {
        // A valid unconfigured home falls back to category floors. An invalid payload must not.
        data = {
          configured: false,
          serverTime: '2026-11-29T02:00:00Z',
          banners: [],
          sections: [],
        }
      } else if (url.pathname.endsWith('/simple_page')) {
        const pageNum = Math.max(1, Number(url.searchParams.get('pageNum') || 1))
        const pageSize = Math.max(1, Number(url.searchParams.get('pageSize') || 10))
        const matches = url.searchParams.get('keyword') === '不存在' ? [] : catalogProducts
        const total = matches.length
        data = {
          list: [{ spus: matches.slice((pageNum - 1) * pageSize, pageNum * pageSize) }],
          total,
          pages: Math.ceil(total / pageSize),
          pageNum,
          pageSize,
        }
      } else if (url.pathname.endsWith('/shop_category_list'))
        data = [
          {
            categoryId: '1',
            parentId: '0',
            level: 0,
            name: '家居生活',
            categories: [
              {
                categoryId: '3',
                parentId: '1',
                level: 1,
                name: '杯具',
                categories: [{ categoryId: '4', parentId: '3', level: 2, name: '保温杯' }],
              },
            ],
          },
          { categoryId: '2', parentId: '0', level: 0, name: '数码配件' },
        ]
      else if (url.pathname.endsWith('/prod_info')) data = detail
      else if (url.pathname.endsWith('/ua/login'))
        data = { accessToken: 'test-session', expiresIn: 1800, sysType: 0 }
      else if (url.pathname.endsWith('/shop_cart/info'))
        data = {
          shopCarts: deleted
            ? []
            : [
                {
                  shopId: '1',
                  shopName: '生活用品店',
                  shopCartItem: [
                    {
                      cartItemId,
                      spuId: '100',
                      skuId: '201',
                      spuName: products[0].spuName,
                      skuName: '米白色 · 500ml',
                      imgUrl: '',
                      count,
                      isChecked: checked,
                      skuPriceFee: 2990,
                      totalAmount: 2990 * count,
                      available: true,
                      availableStock: 8,
                      unavailableReason: null,
                    },
                  ],
                },
              ],
          totalMoney: checked && !deleted ? count * 2990 : 0,
        }
      else if (url.pathname.endsWith('/change_item')) {
        changes.push(body)
        if (deleted && body.count > 0) {
          count = body.count
          deleted = false
          cartItemId = '302'
        } else count += body.count
        data = null
      } else if (url.pathname.endsWith('/check_items')) {
        checked = body[0].isChecked
        data = null
      } else if (url.pathname.endsWith('/delete_item')) {
        count = 0
        deleted = true
        data = null
      }
      await route.fulfill({ status: 200, json: success(data) })
    },
  )
  return changes
}
