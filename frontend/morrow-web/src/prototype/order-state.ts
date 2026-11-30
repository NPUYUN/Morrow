export function allocatePaidGoods(items: { itemTotalFee: number }[], total: number): number[] {
  const weights = items.map((i) => BigInt(i.itemTotalFee)),
    sum = weights.reduce((a, b) => a + b, 0n)
  if (!sum) return items.map(() => 0)
  const amount = BigInt(total),
    values = weights.map((w) => Number((amount * w) / sum))
  const ranking = weights
    .map((w, i) => ({ i, remainder: (amount * w) % sum }))
    .sort((a, b) => (a.remainder === b.remainder ? a.i - b.i : a.remainder > b.remainder ? -1 : 1))
  let remainder = total - values.reduce((a, b) => a + b, 0)
  for (const { i } of ranking) {
    if (!remainder) break
    values[i]++
    remainder--
  }
  return values
}
export function initialiseOrder(order: any, activate = false) {
  order.version ||= 1
  const lines = order.orderItems || [],
    paid = [2, 3, 5].includes(order.status)
  const allocation = allocatePaidGoods(
    lines.map((i: any) => ({ itemTotalFee: Number(i.spuTotalAmount ?? i.price * i.count) })),
    Math.max(0, Number(order.actualTotal || 0) - Number(order.freightFee || 0)),
  )
  lines.forEach((item: any, i: number) => {
    item.paidGoodsFee ??= allocation[i]
    item.refundedFee ??= 0
    item.refundedQuantity ??= 0
    if (activate || item.refundableFee === undefined)
      item.refundableFee = paid ? Math.max(0, item.paidGoodsFee - item.refundedFee) : 0
    if (activate || item.refundableQuantity === undefined)
      item.refundableQuantity = paid ? Math.max(0, item.count - item.refundedQuantity) : 0
    if (activate || item.reviewable === undefined) item.reviewable = order.status === 5
    item.appendReviewable ??= order.status === 5
  })
}
