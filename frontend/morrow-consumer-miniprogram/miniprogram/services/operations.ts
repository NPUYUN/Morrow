import { protectedRequest, signedIn } from './session'
import { id, integer, optionalText, request, row, rows, invalid } from './transport'
import { money } from './catalog'

export interface ProductCoupon {
  canRecover?: boolean
  couponId: string
  name: string
  discountText: string
  thresholdText: string
  canClaim: boolean
  reason: string
}
export interface ServicePromise {
  code: string
  label: string
}
export async function productCoupons(spuId: string): Promise<ProductCoupon[]> {
  const value = signedIn()
    ? await protectedRequest('GET', '/mall4cloud_user/a/coupons/eligibility', {
        query: { spuId: id(spuId), pageNum: 1, pageSize: 100 },
      })
    : await request('GET', '/mall4cloud_multishop/ua/coupons/available', {
        query: { spuId: id(spuId), pageNum: 1, pageSize: 100 },
      })
  return rows(row(value).list).map((value) => {
    const item = row(value),
      threshold = integer(item.thresholdFee)
    return {
      couponId: id(item.couponId),
      name: optionalText(item.name),
      discountText: money(integer(item.discountFee)),
      thresholdText: threshold ? '满 ' + money(threshold) + ' 元可用' : '无门槛',
      canClaim: item.canClaim !== false && integer(item.remainingQuantity) > 0,
      reason: optionalText(item.reason),
    }
  })
}
export async function servicePromises(shopId: string, spuId?: string): Promise<ServicePromise[]> {
  const value = row(
    await request('GET', '/mall4cloud_multishop/ua/shop_detail/head_info', {
      query: { shopId: id(shopId), spuId: spuId ? id(spuId) : undefined },
    }),
  )
  return rows(value.servicePromises || [])
    .map((value) => {
      const item = row(value)
      return { code: optionalText(item.code), label: optionalText(item.label) }
    })
    .filter((item) => item.label)
}
export async function claimCoupon(couponId: string, key: string) {
  const value = row(
    await protectedRequest('POST', '/mall4cloud_user/a/coupons/' + id(couponId) + '/claim', {
      key,
    }),
  )
  if (id(value.couponId) !== couponId) return invalid('领取结果尚未确认，请恢复原请求。')
  return { couponInstanceId: id(value.couponInstanceId) }
}
export interface FreightHint {
  shopId: string
  status: string
  text: string
}
export async function cartHints(cartItemIds: string[], addressId?: string): Promise<FreightHint[]> {
  const value = row(
    await protectedRequest('POST', '/mall4cloud_order/a/cart/promotion-hints', {
      data: {
        cartItemIds: cartItemIds.map(id),
        ...(addressId ? { addressId: id(addressId) } : {}),
      },
    }),
  )
  return rows(value.shops).map((value) => {
    const item = row(value),
      status = optionalText(item.status)
    const difference = item.differenceFee == null ? null : integer(item.differenceFee)
    const text =
      status === 'AVAILABLE'
        ? '运费 ¥' +
          money(integer(item.freightFee)) +
          (item.thresholdFee == null
            ? ''
            : difference
              ? '，再选 ¥' + money(difference) + ' 可包邮'
              : '，已达到包邮门槛')
        : status === 'ADDRESS_REQUIRED'
          ? '选择地址后核算运费' + (difference ? '，距包邮还差 ¥' + money(difference) : '')
          : status === 'NOT_CONFIGURED'
            ? '店铺尚未配置运费'
            : '配送费用暂不可读取'
    return { shopId: id(item.shopId), status, text }
  })
}
