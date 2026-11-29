import type { Id } from '../api/shop'

export interface BuyNowItem {
  spuId: Id
  skuId: Id
  count: number
}
const key = 'morrow.checkout.buyNow'
export function saveBuyNow(item: BuyNowItem) {
  sessionStorage.setItem(key, JSON.stringify(item))
}
export function readBuyNow(): BuyNowItem | undefined {
  try {
    const item = JSON.parse(sessionStorage.getItem(key) || 'null')
    if (item?.spuId && item.skuId && Number.isSafeInteger(item.count) && item.count > 0)
      return { spuId: String(item.spuId), skuId: String(item.skuId), count: item.count }
  } catch {}
  return undefined
}
