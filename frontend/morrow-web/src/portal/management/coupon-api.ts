import { ApiError, request } from '../../api/client'
import type { ManagedPage, ManagementRole, RequestContext } from './api'

export const couponStatuses = {
  DRAFT: '草稿',
  SCHEDULED: '待开始',
  ACTIVE: '发放中',
  ENDED: '已结束',
  DISABLED: '已停发',
} as const
export type CouponStatus = keyof typeof couponStatuses
export type CouponSettings = {
  name: string
  scope: 'SHOP' | 'PLATFORM'
  thresholdFee: number
  discountFee: number
  totalQuantity: number
  perUserLimit: number
  startsAt: string
  expiresAt: string
  eligibleSpuIds: string[]
}
export interface ManagedCoupon extends Omit<CouponSettings, 'totalQuantity'> {
  couponId: string
  shopId: string | null
  remainingQuantity: number
  claimedCount: number
  status: CouponStatus
  version: number
}

const id = (value: unknown): value is string =>
  typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value)
const count = (value: unknown): value is number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
export function couponAdminApi(role: ManagementRole) {
  const scope: 'SHOP' | 'PLATFORM' = role === 'merchant' ? 'SHOP' : 'PLATFORM'
  const base =
    role === 'merchant' ? '/mall4cloud_multishop/m/coupons' : '/mall4cloud_platform/p/coupons'
  const options = (ctx: RequestContext) => ({ expectedSession: ctx.token, signal: ctx.signal })
  function row(value: unknown, tenantId: string): ManagedCoupon {
    const item = value as ManagedCoupon | null
    if (
      !item ||
      !id(item.couponId) ||
      item.scope !== scope ||
      item.shopId !== (scope === 'SHOP' ? tenantId : null) ||
      typeof item.name !== 'string' ||
      typeof item.startsAt !== 'string' ||
      typeof item.expiresAt !== 'string' ||
      !Number.isFinite(Date.parse(item.startsAt)) ||
      !Number.isFinite(Date.parse(item.expiresAt)) ||
      ![
        item.thresholdFee,
        item.discountFee,
        item.perUserLimit,
        item.remainingQuantity,
        item.claimedCount,
        item.version,
      ].every(count) ||
      item.version < 1 ||
      !Array.isArray(item.eligibleSpuIds) ||
      !item.eligibleSpuIds.every(id) ||
      !Object.hasOwn(couponStatuses, item.status)
    )
      throw new ApiError('优惠券数据与当前管理范围不一致。', 'INVALID_RESPONSE', 502)
    return item
  }
  return {
    base,
    scope,
    prefix: role === 'merchant' ? 'm-coupon' : 'p-coupon',
    async page(
      params: { pageNum: number; pageSize: number; keyword?: string; status?: CouponStatus },
      tenantId: string,
      ctx: RequestContext,
    ) {
      const data = await request<ManagedPage<unknown>>('GET', base + '/page', {
        ...options(ctx),
        params,
      })
      if (
        !data ||
        !Array.isArray(data.list) ||
        ![data.total, data.pages, data.pageNum, data.pageSize].every(count)
      )
        throw new ApiError('优惠券分页数据不完整。', 'INVALID_RESPONSE', 502)
      return { ...data, list: data.list.map((item) => row(item, tenantId)) }
    },
    async detail(couponId: string, tenantId: string, ctx: RequestContext) {
      return row(await request('GET', base, { ...options(ctx), params: { couponId } }), tenantId)
    },
    async save(
      input: CouponSettings,
      tenantId: string,
      ctx: RequestContext,
      current?: Pick<ManagedCoupon, 'couponId' | 'version'>,
    ) {
      return row(
        await request(current ? 'PUT' : 'POST', base, {
          ...options(ctx),
          data: current
            ? { ...input, couponId: current.couponId, version: current.version }
            : input,
        }),
        tenantId,
      )
    },
    remove(couponId: string, version: number, ctx: RequestContext) {
      return request<void>('DELETE', base, { ...options(ctx), params: { couponId, version } })
    },
    async action(
      couponId: string,
      action: 'publish' | 'disable',
      body: Record<string, unknown>,
      key: string,
      tenantId: string,
      ctx: RequestContext,
    ) {
      return row(
        await request('POST', `${base}/${couponId}/${action}`, {
          ...options(ctx),
          data: body,
          headers: { 'Idempotency-Key': key },
        }),
        tenantId,
      )
    },
  }
}
