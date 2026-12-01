import type { Page } from '@playwright/test'

export function success<T>(data: T) {
  return {
    code: '00000',
    data,
    msg: 'ok',
    requestId: 'REQ_browser_fixture',
    serverTime: '2026-11-29T02:00:00Z',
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
      if (url.pathname.endsWith('/simple_page'))
        data = {
          list: [{ spus: url.searchParams.get('keyword') === '不存在' ? [] : products }],
          total: 40,
          pages: 2,
          pageNum: Number(url.searchParams.get('pageNum') || 1),
          pageSize: Number(url.searchParams.get('pageSize') || 20),
        }
      else if (url.pathname.endsWith('/shop_category_list'))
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
