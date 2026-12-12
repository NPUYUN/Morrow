import type { Id } from '../api/shop'
import { isBuyNowCount, isDecimalId } from './checkout'
import { siteStorageKey } from './site'

export interface BuyNowItem {
  spuId: Id
  skuId: Id
  count: number
}

const key = siteStorageKey('checkout.buyNow')

export function saveBuyNow(item: BuyNowItem) {
  if (!isDecimalId(item.spuId) || !isDecimalId(item.skuId) || !isBuyNowCount(item.count))
    throw new Error('直购商品或数量无效。')
  sessionStorage.setItem(key, JSON.stringify(item))
}

export function readBuyNow(): BuyNowItem | undefined {
  try {
    const item = JSON.parse(sessionStorage.getItem(key) || 'null') as Partial<BuyNowItem> | null
    if (item && isDecimalId(item.spuId) && isDecimalId(item.skuId) && isBuyNowCount(item.count))
      return { spuId: item.spuId, skuId: item.skuId, count: item.count }
  } catch {
    /* Invalid local intent never changes server state. */
  }
  return undefined
}

export function clearBuyNow() {
  sessionStorage.removeItem(key)
}
