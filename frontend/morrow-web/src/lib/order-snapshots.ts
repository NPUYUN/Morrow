import type { OrderDetail } from '../api/trade'

const amount = (value: unknown): value is number =>
  typeof value === 'number' &&
  Number.isSafeInteger(value) &&
  value >= 0 &&
  value <= 1_000_000_000_000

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
