import type { Order, OrderDetail } from '../api/trade'

const amount = (value: unknown): value is number =>
  typeof value === 'number' &&
  Number.isSafeInteger(value) &&
  value >= 0 &&
  value <= 1_000_000_000_000

export function orderGoodsAmount(
  order: Pick<Order, 'orderItems' | 'totalNum'> | undefined,
): number | null {
  if (
    !order ||
    !Array.isArray(order.orderItems) ||
    order.orderItems.length === 0 ||
    !Number.isSafeInteger(order.totalNum) ||
    order.totalNum <= 0
  )
    return null

  const seen = new Set<string>()
  let quantity = 0
  let goodsFee = 0
  for (const item of order.orderItems) {
    if (
      !item.orderItemId ||
      seen.has(item.orderItemId) ||
      !Number.isSafeInteger(item.count) ||
      item.count <= 0 ||
      !amount(item.spuTotalAmount)
    )
      return null
    seen.add(item.orderItemId)
    quantity += item.count
    goodsFee += item.spuTotalAmount
    if (!Number.isSafeInteger(quantity) || !amount(goodsFee)) return null
  }
  return quantity === order.totalNum ? goodsFee : null
}

export function orderFees(order: OrderDetail | undefined): OrderDetail['fees'] {
  const fees = order?.fees
  if (!fees || !Object.values(fees).every(amount)) return null
  const { goodsFee, discountFee, pointsFee, freightFee, payableFee } = fees
  return [goodsFee, discountFee, pointsFee, freightFee, payableFee].every(amount) &&
    discountFee <= goodsFee &&
    pointsFee <= goodsFee - discountFee &&
    goodsFee - discountFee - pointsFee + freightFee === payableFee
    ? fees
    : null
}

export function orderAllocation(order: OrderDetail, itemId: string) {
  const rows = order.allocations?.filter((row) => row.orderItemId === itemId) || []
  const item = order.orderItems.find((row) => row.orderItemId === itemId),
    row = rows[0]
  if (
    rows.length !== 1 ||
    !row ||
    !item ||
    row.skuId !== item.skuId ||
    !amount(row.goodsFee) ||
    !amount(row.payableGoodsFee) ||
    row.payableGoodsFee > row.goodsFee ||
    [row.shopCouponFee, row.platformCouponFee, row.pointsFee, row.rewardPoints].some(
      (value) => value !== null && !amount(value),
    )
  )
    return null
  return row
}
