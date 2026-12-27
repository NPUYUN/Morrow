import type { Page } from '@playwright/test'
import { failure, success } from '../e2e/fixtures'
export { success, failure }
export const address = {
  addrId: '51',
  consignee: '合成退货员',
  mobile: '19900000001',
  provinceId: '61',
  cityId: '6101',
  areaId: '610116',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '合成退货接收处一号楼',
  postCode: '',
  isDefault: 0,
  version: 1,
  unavailableReason: null,
}
export const aftersale = {
  aftersaleId: '81',
  orderId: '71',
  shopId: '77',
  status: 'PENDING_REVIEW',
  type: 'REFUND_ONLY',
  items: [{ orderItemId: '31', quantity: 2, refundGoodsFee: 1000 }],
  refundGoodsFee: 1000,
  refundFreightFee: 0,
  refundTotalFee: 1000,
  reasonCode: 'OTHER',
  description: '<b>合成售后说明</b>',
  createdAt: '2026-12-03T01:00:00Z',
  reviewDeadline: '2026-12-05T01:00:00Z',
  evidence: [],
  returnAddress: null,
  returnInfo: null,
  availableActions: [] as string[],
  timeline: [],
  refundId: null,
  rejectionReason: null,
  version: 1,
}
export const review = {
  reviewId: '91',
  spuId: '101',
  orderItemId: '31',
  nickname: '合成买家',
  rating: 5,
  likeCount: 0,
  liked: false,
  rewardEligible: false,
  rewardGranted: false,
  canAppend: false,
  appendDeadline: null,
  anonymous: false,
  avatarUrl: null,
  content: '<b>合成买家评价</b>',
  images: [],
  createdAt: '2026-12-03T01:00:00Z',
  appendContent: '使用后的追评',
  appendImages: [],
  appendCreatedAt: '2026-12-03T02:00:00Z',
  merchantReply: null as string | null,
  status: 'APPROVED',
  rejectionReason: null as string | null,
  version: 1,
}
export async function setup(page: Page, role: 'merchant' | 'platform') {
  const state = {
    session: {
      sysType: role === 'merchant' ? 1 : 2,
      tenantId: role === 'merchant' ? '77' : '0',
      employeeId: '11',
      roleIds: ['21'],
      permissionVersion: 1,
      permissions:
        role === 'merchant'
          ? [
              'aftersale:read',
              'aftersale:review',
              'aftersale:inspect',
              'shop:read',
              'shop:write',
              'review:read',
              'review:reply',
            ]
          : ['review:audit'],
    },
    aftersale: structuredClone(aftersale),
    review: { ...structuredClone(review), status: role === 'merchant' ? 'APPROVED' : 'PENDING' },
    address: structuredClone(address) as typeof address | null,
    calls: [] as {
      method: string
      path: string
      key?: string
      body: Record<string, unknown> | null
      token?: string
    }[],
  }
  await page.addInitScript(
    (role) => sessionStorage.setItem(`morrow.${role}.accessToken`, `${role}-session`),
    role,
  )
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const req = route.request(),
        url = new URL(req.url()),
        path = url.pathname.slice(4),
        method = req.method(),
        body = method !== 'GET' ? req.postDataJSON() : null
      state.calls.push({
        method,
        path,
        body,
        key: req.headers()['idempotency-key'],
        token: req.headers().authorization,
      })
      if (path === '/mall4cloud_rbac/session')
        return route.fulfill({ json: success(state.session) })
      if (path.endsWith('/login_out')) return route.fulfill({ json: success(null) })
      if (path.endsWith('/ua/login'))
        return route.fulfill({
          json: success({
            accessToken: `${role}-session-new`,
            expiresIn: 1800,
            sysType: role === 'merchant' ? 1 : 2,
          }),
        })
      if (path === '/mall4cloud_user/area/list_by_pid') {
        const pid = url.searchParams.get('pid'),
          rows =
            pid === '0'
              ? [{ areaId: '61', parentId: '0', name: '陕西省', level: 0 }]
              : pid === '61'
                ? [{ areaId: '6101', parentId: '61', name: '西安市', level: 1 }]
                : [{ areaId: '610116', parentId: '6101', name: '长安区', level: 2 }]
        return route.fulfill({ json: success(rows) })
      }
      if (path === '/mall4cloud_multishop/m/return-address') {
        if (method === 'PUT')
          state.address = { ...address, ...body, version: (state.address?.version || 0) + 1 }
        return route.fulfill({ json: success(state.address) })
      }
      if (path.startsWith('/mall4cloud_order/m/aftersales')) {
        if (path.endsWith('/page'))
          return route.fulfill({
            json: success({
              list: [state.aftersale],
              total: 1,
              pages: 1,
              pageNum: Number(url.searchParams.get('pageNum') || 1),
              pageSize: Number(url.searchParams.get('pageSize') || 20),
            }),
          })
        if (method === 'POST') {
          state.aftersale = {
            ...state.aftersale,
            version: state.aftersale.version + 1,
            status: path.endsWith('/review')
              ? body.decision === 'REJECT'
                ? 'REJECTED'
                : state.aftersale.type === 'RETURN_REFUND'
                  ? 'WAIT_RETURN'
                  : 'REFUNDING'
              : 'REFUNDING',
          }
        }
        return route.fulfill({ json: success(state.aftersale) })
      }
      if (path.includes('/reviews')) {
        if (path.endsWith('/page'))
          return route.fulfill({
            json: success({
              list: [state.review],
              total: 1,
              pages: 1,
              pageNum: Number(url.searchParams.get('pageNum') || 1),
              pageSize: Number(url.searchParams.get('pageSize') || 20),
            }),
          })
        if (method === 'POST')
          state.review = {
            ...state.review,
            version: state.review.version + 1,
            ...(path.endsWith('/reply')
              ? { merchantReply: body.reply }
              : {
                  status: body.decision === 'APPROVE' ? 'APPROVED' : 'REJECTED',
                  rejectionReason: body.reason,
                }),
          }
        return route.fulfill({ json: success(state.review) })
      }
      return route.fulfill({ status: 404, json: failure('NOT_FOUND', '此测试未提供该接口') })
    },
  )
  return state
}
