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

/** Explicit prototype read models; never imported by the normal runtime. */
export function prototypeAddress(address: any) {
  const knownXiAn = address.province === '陕西省' && address.city === '西安市'
  const areaId = knownXiAn
    ? ({ 长安区: '610116', 碑林区: '610103', 雁塔区: '610113' } as Record<string, string>)[
        address.area
      ]
    : undefined
  const provinceId = address.provinceId ?? (areaId ? '610000' : null)
  const cityId = address.cityId ?? (areaId ? '610100' : null)
  const districtId = address.areaId ?? areaId ?? null
  return {
    addrId: String(address.addrId),
    consignee: address.consignee,
    mobile: address.mobile,
    province: address.province,
    city: address.city,
    area: address.area,
    addr: address.addr,
    provinceId,
    cityId,
    areaId: districtId,
    postCode: address.postCode ?? '',
    isDefault: Number(address.isDefault) === 1 ? (1 as const) : (0 as const),
    version: address.version ?? 1,
    unavailableReason: provinceId && cityId && districtId ? null : '演示历史地址未保存完整地区ID',
  }
}

function prototypeTime(value: string) {
  return new Date(
    /(?:Z|[+-]\d{2}:\d{2})$/i.test(value) ? value : value.replace(' ', 'T') + '+08:00',
  ).toISOString()
}

export function prototypeLogistics(order: any, events: any[] = []) {
  const shipped = [3, 5].includes(order.status)
  return {
    carrierCode: shipped ? 'YTO' : null,
    carrierName: shipped ? '圆通速递' : null,
    trackingNumber: shipped ? 'YD20261128' + order.orderId : null,
    mode: shipped ? ('TEST' as const) : null,
    status: shipped ? ('IN_TRANSIT' as const) : ('UNAVAILABLE' as const),
    events: shipped
      ? events.map((event) => ({
          time: prototypeTime(event.date),
          status: 'IN_TRANSIT' as const,
          description: event.content + '（订单' + order.orderId + '）',
          location: '西安',
        }))
      : [],
    updatedAt: shipped ? prototypeTime(order.deliveryTime || order.createTime) : null,
    unavailableReason: shipped ? null : '该演示订单尚未发货。',
  }
}

export function prototypeOrder(order: any, detail = false, events: any[] = []) {
  initialiseOrder(order)
  const paid = [2, 3, 5].includes(order.status) || (order.status === 6 && Boolean(order.payTime))
  const items = order.orderItems.map((item: any) => ({
    orderItemId: String(item.orderItemId),
    spuId: String(item.spuId),
    skuId: String(item.skuId),
    spuName: item.spuName,
    skuName: item.skuName,
    pic: item.pic,
    count: item.count,
    price: item.price,
    spuTotalAmount: item.spuTotalAmount,
    paidGoodsFee: paid ? item.paidGoodsFee : null,
    refundedFee: item.refundedFee,
    refundedQuantity: item.refundedQuantity,
    refundableFee: item.refundableFee,
    refundableQuantity: item.refundableQuantity,
    afterSaleUnavailableReason: paid ? null : '演示订单尚无成功付款',
    reviewable: item.reviewable,
    appendReviewable: item.appendReviewable,
  }))
  const refundableFee = items.reduce((total: number, item: any) => total + item.refundableFee, 0)
  const refundableQuantity = items.reduce(
    (total: number, item: any) => total + item.refundableQuantity,
    0,
  )
  const afterSaleEligible =
    [2, 3, 5].includes(order.status) && refundableFee > 0 && refundableQuantity > 0
  const availableActions = [
    ...(order.status === 1 ? ['PAY', 'CANCEL_UNPAID'] : []),
    ...(order.status === 3 ? ['CONFIRM_RECEIPT'] : []),
    ...([3, 5].includes(order.status) ? ['VIEW_LOGISTICS'] : []),
    ...(afterSaleEligible ? ['APPLY_AFTERSALE'] : []),
    ...(order.status === 5 && items.some((item: any) => item.reviewable) ? ['REVIEW'] : []),
    ...(order.status === 5 && items.some((item: any) => item.appendReviewable)
      ? ['APPEND_REVIEW']
      : []),
  ]
  const summary = {
    orderId: String(order.orderId),
    paymentGroupId: order.paymentGroupId ?? null,
    shopId: String(order.shopId),
    shopName: order.shopName,
    status: order.status,
    isPayed: paid ? 1 : 0,
    actualTotal: paid ? order.actualTotal : null,
    actualTotalUnavailableReason: paid ? null : '演示订单尚无成功付款',
    paymentUnavailableReason: null,
    total: order.total,
    totalNum: order.totalNum,
    createTime: prototypeTime(order.createTime),
    orderItems: items,
    version: order.version,
    availableActions,
    cancelRefundStatus: null,
    afterSaleEligible,
    refundableFee,
    refundableQuantity,
    afterSaleUnavailableReason: afterSaleEligible ? null : '该演示订单当前没有可申请的售后额度',
  }
  if (!detail) return summary
  const address = order.orderAddr ? prototypeAddress(order.orderAddr) : null
  const {
    addrId: _addrId,
    version: _version,
    isDefault: _isDefault,
    ...snapshot
  } = address || ({} as any)
  const freightFee = order.freightFee ?? 0
  const fees = order.fees ?? {
    goodsFee: order.total,
    discountFee: Math.max(0, order.total + freightFee - order.actualTotal),
    pointsFee: 0,
    freightFee,
    payableFee: order.actualTotal,
  }
  return {
    ...summary,
    fees,
    allocations: items.map((item: any) => ({
      orderItemId: item.orderItemId,
      skuId: item.skuId,
      goodsFee: item.spuTotalAmount,
      shopCouponFee: fees.discountFee === 0 ? 0 : null,
      platformCouponFee: fees.discountFee === 0 ? 0 : null,
      pointsFee: fees.pointsFee === 0 ? 0 : null,
      payableGoodsFee: order.orderItems.find(
        (source: any) => String(source.orderItemId) === item.orderItemId,
      ).paidGoodsFee,
      rewardPoints: null,
      unavailableReason: '原型快照未声明实际奖励发放',
    })),
    remarks: order.remarks ?? '',
    invoice: order.invoice ?? { type: 'NONE' },
    orderAddr: address ? snapshot : null,
    logistics: prototypeLogistics(order, events),
    payTime: paid && order.payTime ? prototypeTime(order.payTime) : null,
    deliveryTime: [3, 5].includes(order.status)
      ? prototypeTime(order.deliveryTime || order.createTime)
      : null,
    finallyTime: order.status === 5 ? prototypeTime(order.finallyTime || order.createTime) : null,
    cancelTime: order.status === 6 ? prototypeTime(order.cancelTime || order.createTime) : null,
    unavailableReasons: address ? {} : { orderAddr: '原型历史订单未记录地址快照' },
  }
}
