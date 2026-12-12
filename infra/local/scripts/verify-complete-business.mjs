import { createContext } from './complete-business-context.mjs'
import fs from 'node:fs/promises'
import path from 'node:path'
import { execFile as execute } from 'node:child_process'
import { promisify } from 'node:util'
const ctx = await createContext(process.env.MORROW_ENV_FILE)
const { state, need, request, write, save } = ctx
const phase = process.argv[2]
const suffix = state.runId.slice(0, 6)
state.businessEvidence ??= []
const evidenceStart = state.businessEvidence.length
async function check(name, actual, detail = {}) {
  state.businessEvidence.push({ phase, name, passed: Boolean(actual), detail, at: new Date().toISOString() })
  await save()
  if (!actual) throw Error('Business invariant failed: ' + name)
}
const get = async (actor, route) => need(await request(actor, 'GET', route))
async function once(scope, actor, route, body) {
  if (state.intents[scope]?.completed) return state.intents[scope].result
  return need(await write(scope, actor, 'POST', route, body))
}
async function product(actor, key, input) {
  if (!state[key]) {
    // A create response may be lost; discover our unique synthetic name before any retry.
    const page = await get(actor, '/mall4cloud_product/admin/spu/page?pageNum=1&pageSize=100&name=' + encodeURIComponent(input.name))
    const old = page.list?.find(item => item.name === input.name)
    if (old) state[key] = await get(actor, '/mall4cloud_product/admin/spu?spuId=' + old.spuId)
    else state[key] = need(await request(actor, 'POST', '/mall4cloud_product/admin/spu', input))
    await save()
  }
  let item = await get(actor, '/mall4cloud_product/admin/spu?spuId=' + state[key].spuId)
  if (item.reviewStatus === 'DRAFT' || item.reviewStatus === 'REJECTED')
    item = need(await request(actor, 'POST', `/mall4cloud_product/m/spu/${item.spuId}/submit-review`, { version: item.version }))
  if (item.reviewStatus === 'PENDING')
    item = need(await write('product-review-' + item.spuId, 'platform', 'POST', `/mall4cloud_product/p/spu/${item.spuId}/review`, { decision: 'APPROVE', reason: '专用本地合成商品', version: item.version }))
  item = await get(actor, '/mall4cloud_product/admin/spu?spuId=' + item.spuId)
  if (item.saleStatus !== 'ON_SALE') {
    need(await request(actor, 'PUT', '/mall4cloud_product/admin/spu/prod_status', { spuId: item.spuId, status: 1, version: item.version, reason: '本地交付自检上架' }))
    item = await get(actor, '/mall4cloud_product/admin/spu?spuId=' + item.spuId)
  }
  state[key] = item; await save()
  return item
}
async function quoteOrder(label, input) {
  if (state.intents[label + '-submit']?.completed) return state.intents[label + '-submit'].result
  state.quotes ??= {}
  let quote = state.quotes[label]
  if (!quote || Date.parse(quote.expiresAt) <= Date.now()) {
    if (state.intents[label + '-submit']) throw Error('Preserve original submitted quote and recover it before expiry replacement')
    quote = need(await request('consumer', 'POST', '/mall4cloud_order/a/checkout/buy-now/quote', input))
    state.quotes[label] = quote; await save()
  }
  return once(label + '-submit', 'consumer', '/mall4cloud_order/a/checkout/submit', { quoteId: quote.quoteId })
}
async function pay(label, trade, channel) {
  const body = { channel, ...(channel === 'BALANCE' ? { paymentPassword: state.credentials.paymentPassword } : {}) }
  // Password stays in memory; persistent intent identifies only the channel.
  const intent = ctx.intent(label + '-attempt', { channel }); await save()
  let attempt = need(await request('consumer', 'POST', `/mall4cloud_payment/a/payment/groups/${trade.paymentGroupId}/attempts`, body, intent.key))
  state.attempts ??= {}; state.attempts[label] = attempt; await save()
  if (channel !== 'BALANCE' && attempt.status !== 'SUCCEEDED') {
    const mode = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`)
    await check(label + ' explicit TEST mode', mode.mode === 'TEST')
    need(await write(label + '-test-result', 'consumer', 'POST', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`, { outcome: 'SUCCEEDED', version: mode.version }))
    attempt = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}`)
  }
  state.attempts[label] = attempt; await save()
  await check(label + ' payment succeeded', attempt.status === 'SUCCEEDED', { attemptId: attempt.attemptId, channel })
  return attempt
}
const pause = () => new Promise(resolve => setTimeout(resolve, 1000))
async function zeroCashProof(after, orderId) {
  if(!/^[1-9][0-9]{0,18}$/.test(after.aftersaleId) || !/^[1-9][0-9]{0,18}$/.test(orderId)) throw Error('Invalid proof IDs')
  const execFile=promisify(execute)
  const found=await execFile('docker',['ps','--filter',`label=com.docker.compose.project=${ctx.config.MORROW_COMPOSE_PROJECT}`,'--filter','label=com.docker.compose.service=mysql','--format','{{.ID}}'])
  const ids=found.stdout.trim().split(/\s+/)
  if(ids.length!==1 || !ids[0]) throw Error('Expected one owned proof database')
  // Read-only evidence; all business state changes happen through the original APIs/outboxes.
  const sql=`SELECT COUNT(*) FROM mall4cloud_payment.checkout_aftersale_refund WHERE aftersale_id=${after.aftersaleId}; SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt p JOIN mall4cloud_order.checkout_payment_group_order g ON g.payment_group_id=p.payment_group_id WHERE g.order_id=${orderId};`
  const result=await execFile('docker',['exec',ids[0],'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "$1"','sh',sql])
  const values=result.stdout.trim().split(/\s+/).map(Number)
  await check('Zero-cash settlement has no provider refund or payment attempt',values.length===2 && values.every(value=>value===0),{aftersaleId:after.aftersaleId,providerRefunds:values[0],paymentAttempts:values[1]})
}
async function settleAftersale(label, id, zeroCash = false) {
  for (let i = 0; i < 25; i++) {
    const after = await get('consumer', '/mall4cloud_order/a/aftersales/' + id)
    if (after.status === 'COMPLETED') {
      if (zeroCash && after.rightsSettlement?.status === 'COMPLETED') return after
      if (!zeroCash && after.refundId) {
        const settled = need(await request('consumer', 'GET', '/mall4cloud_payment/a/refunds/' + after.refundId))
        if (settled.status === 'SUCCEEDED' && ['COMPLETED','NOT_REQUIRED'].includes(settled.marketingCompensationStatus)) return after
      }
    }
    if (after.refundId && !zeroCash) {
      const refund = await request('consumer', 'GET', '/mall4cloud_payment/a/refunds/' + after.refundId)
      if (refund.body.code === '00000' && refund.body.data.status !== 'SUCCEEDED') {
        const test = await request('consumer', 'GET', '/mall4cloud_payment/a/payment/test-refunds/' + after.refundId)
        if (test.body.code === '00000' && test.body.data.status !== 'SUCCEEDED')
          need(await write(label + '-refund-result', 'consumer', 'POST', '/mall4cloud_payment/a/payment/test-refunds/' + after.refundId, state.intents[label + '-refund-result']?.body ?? { outcome: 'SUCCEEDED', version: test.body.data.version }))
      }
    }
    await pause()
  }
  throw Error('Original aftersale remains pending: ' + id + '; resume without creating another request')
}
async function returnAndInspect(label, orderId, quantity, fee, zeroCash = false) {
  let mine = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + orderId)
  const line = mine.orderItems[0]
  state.aftersales ??= {}
  if (!state.aftersales[label]) {
    state.aftersales[label] = await once(label + '-apply', 'consumer', '/mall4cloud_order/a/aftersales', { orderId, items: [{ orderItemId: line.orderItemId, quantity, refundGoodsFee: fee }], type: 'RETURN_REFUND', reasonCode: 'QUALITY', description: '本地合成退货与可再售回库自检', refundFreightFee: 0, evidenceFileIds: [], version: mine.version }); await save()
  }
  const id = state.aftersales[label].aftersaleId
  let after = await get('merchant', '/mall4cloud_order/m/aftersales/' + id)
  if (after.status === 'PENDING_REVIEW') after = await once(label + '-review', 'merchant', `/mall4cloud_order/m/aftersales/${id}/review`, { decision: 'APPROVE', reason: '合成退货资料完整', version: after.version })
  if (after.status === 'WAIT_RETURN') {
    after = await once(label + '-return', 'consumer', `/mall4cloud_order/a/aftersales/${id}/return`, { carrierCode: 'MORROW_LOCAL_TEST', trackingNumber: 'MORROWTEST' + id.padStart(12,'0'), version: after.version })
  }
  after = await get('merchant', '/mall4cloud_order/m/aftersales/' + id)
  if (after.status === 'RETURNING') await once(label + '-inspect', 'merchant', `/mall4cloud_order/m/aftersales/${id}/inspect`, { received: true, resellable: true, receivedQuantities: [{ orderItemId: line.orderItemId, quantity, resellableQuantity: quantity }], evidenceFileIds: [], remark: 'TEST合成退件确认，可再售数量核对', version: after.version })
  const completed = await settleAftersale(label, id, zeroCash)
  state.aftersales[label] = completed; await save()
  await check(label + ' return and original settlement completed', completed.status === 'COMPLETED', { aftersaleId: id, refundId: completed.refundId })
  return completed
}
if (phase === 'onboarding') {
  let app = await get('second', '/mall4cloud_multishop/a/shop-application')
  if (app.status !== 'APPROVED') app = need(await write('application-approve-1', 'platform', 'POST', `/mall4cloud_multishop/p/shop_applications/${app.applicationId}/review`, state.intents['application-approve-1'].body))
  state.applicationApproved = app; await save()
  await check('Rejected, resubmitted and approved once', app.status === 'APPROVED' && Boolean(app.shopId))
  if (!app.merchantActivated) {
    const sms = await ctx.sms('second', ctx.config.MORROW_TEST_PHONE, 'ACTIVATE_MERCHANT')
    const intent = ctx.intent('application-activation-1', { shopId: app.shopId, smsRequestId: sms.smsRequestId }); await save()
    const result = need(await request('second', 'POST', '/mall4cloud_auth/a/merchant-activation', { ...sms, shopId: app.shopId, newPassword: state.credentials.merchantPassword }, intent.key))
    state.activationResult = result; await save()
  }
  app = await get('second', '/mall4cloud_multishop/a/shop-application'); state.applicationApproved = app; await save()
  await check('Applicant merchant account activated', app.merchantActivated === true)
  await ctx.loginAs('newMerchant', app.merchantUserName ?? state.activationResult?.userName, state.credentials.merchantPassword, 1)
  await check('Approved merchant can authenticate', true, { shopId: app.shopId })
} else if (phase === 'marketing') {
  const image = await ctx.upload('secondShop', 'PRODUCT', 'second-product')
  const input = structuredClone(state.customProductInput)
  Object.assign(input, { name: '第二店合成商品-' + suffix, shopCategoryId: '9910000001302', mainImgFileId: image.fileId, imageFileIds: [image.fileId] })
  input.skuList[0].merchantCode = 'SECOND-' + suffix
  input.skuList[0].priceFee = 8000; input.skuList[0].marketPriceFee = 9000
  await product('secondShop', 'secondProduct', input)
  const freight = await get('secondShop', '/mall4cloud_multishop/m/freight-rule')
  if (!state.secondFreight) {
    state.secondFreight = need(await request('secondShop', 'PUT', '/mall4cloud_multishop/m/freight-rule', { defaultFee: 700, freeThresholdFee: 20000, regions: [], version: freight.version })); await save()
  }
  state.marketingWindow ??= { startsAt: new Date(Date.now() - 60000).toISOString(), expiresAt: new Date(Date.now() + 7 * 86400000).toISOString() }; await save()
  state.coupons ??= {}
  for (const [key, actor, base, scope, fee] of [['shop', 'merchant', '/mall4cloud_multishop/m/coupons', 'SHOP', 500], ['platform', 'platform', '/mall4cloud_platform/p/coupons', 'PLATFORM', 300]]) {
    if (!state.coupons[key]) {
      const name = '本地' + scope + '券-' + suffix
      const page = await get(actor, base + '/page?pageNum=1&pageSize=100')
      state.coupons[key] = page.list.find(item => item.name === name) ?? need(await request(actor, 'POST', base, { name, scope, thresholdFee: 1000, discountFee: fee, totalQuantity: 100, perUserLimit: 10, ...state.marketingWindow, eligibleSpuIds: [] })); await save()
    }
    let coupon = state.coupons[key]
    if (coupon.status === 'DRAFT') coupon = await once('coupon-' + key + '-publish', actor, `${base}/${coupon.couponId}/publish`, { version: coupon.version })
    state.coupons[key] = coupon; await save()
    if (!state.coupons[key + 'Instance']) { state.coupons[key + 'Instance'] = await once('coupon-' + key + '-claim', 'consumer', `/mall4cloud_user/a/coupons/${coupon.couponId}/claim`, undefined); await save() }
  }
  if (!state.activity) {
    const banner = await ctx.upload('merchant', 'SHOP_BANNER', 'activity-banner')
    const name = '本地活动-' + suffix
    const page = await get('merchant', '/mall4cloud_multishop/m/activities/page?pageNum=1&pageSize=100')
    state.activity = page.list.find(item => item.name === name) ?? need(await request('merchant', 'POST', '/mall4cloud_multishop/m/activities', { name, bannerFileId: banner.fileId, startsAt: state.marketingWindow.startsAt, endsAt: state.marketingWindow.expiresAt, skus: [{ skuId: state.customProduct.skus[0].skuId, activityPriceFee: 9000, activityStock: 80, perUserLimit: 50 }] })); await save()
  }
  if (state.activity.status === 'DRAFT') { state.activity = await once('activity-publish', 'merchant', `/mall4cloud_multishop/m/activities/${state.activity.activityId}/publish`, { version: state.activity.version }); await save() }
  await check('Second shop product, freight, coupons and activity maintained through APIs', Boolean(state.secondProduct.spuId && state.activity.activityId))
} else if (phase === 'channels') {
  state.channelTrades ??= {}
  for (const channel of ['ALIPAY', 'WECHAT', 'PAYPAL', 'BALANCE']) {
    const label = 'channel-' + channel
    const trade = await quoteOrder(label, { skuId: state.customProduct.skus[0].skuId, count: 2, addressId: state.shippingAddresses.consumer.addrId, points: 0 })
    state.channelTrades[channel] = trade; await save()
    await pay(label, trade, channel)
    const original = state.intents[label + '-submit']
    const replay = need(await request('consumer', 'POST', '/mall4cloud_order/a/checkout/submit', original.body, original.key))
    await check(label + ' stable original trade', replay.tradeId === trade.tradeId)
  }
 } else if (phase === 'exchange-cancel') {
  const original = await get('consumer', '/mall4cloud_order/a/exchange-orders/' + state.exchangeOrder.exchangeOrderId)
  state.exchangeCancelled = await once('exchange-cancel-1','consumer',`/mall4cloud_order/a/exchange-orders/${original.exchangeOrderId}/cancel`,state.intents['exchange-cancel-1']?.body ?? {version:original.version,reason:'本轮零现金整单取消与原权益恢复'})
  await save()
  let mine
  for(let n=0;n<40;n++) { mine=await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+state.exchangeOrder.orderId); if(mine.status===6)break;await pause() }
  await check('Zero-cash exchange cancellation closes original order',mine.status===6)
} else if (phase === 'zero-return') {
  const exchange = await once('zero-return-create', 'consumer', '/mall4cloud_order/a/exchange-orders', { exchangeProductId: state.exchangeProduct.exchangeProductId, addressId: state.shippingAddresses.consumer.addrId, quantity: 1 })
  state.zeroReturnOrder = exchange; await save()
  let mine = await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+exchange.orderId)
  if (mine.status === 2) await once('zero-return-ship','merchant','/mall4cloud_order/m/order/delivery',{orderId:exchange.orderId,carrierCode:'MORROW_LOCAL_TEST',trackingNumber:'MORROWTEST'+exchange.orderId.padStart(12,'0'),version:mine.version})
  mine = await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+exchange.orderId)
  if (mine.status === 3) need(await write('zero-return-receipt','consumer','PUT','/mall4cloud_order/p/myOrder/receipt/'+exchange.orderId,{version:mine.version}))
  const after = await returnAndInspect('zero-return',exchange.orderId,1,0,true)
  await check('Zero-cash return completes original rights compensation', after.refundTotalFee === 0 && after.rightsSettlement?.status === 'COMPLETED', { aftersaleId:after.aftersaleId })
  await zeroCashProof(after,exchange.orderId)
} else if (phase === 'pickup-messages') {
  const orderId = state.channelTrades.PAYPAL.orders[0].orderId
  const mine = await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId)
  const line = mine.orderItems[0]
  const applied = await once('pickup-apply','consumer','/mall4cloud_order/a/aftersales',{orderId,items:[{orderItemId:line.orderItemId,quantity:1,refundGoodsFee:9000}],type:'RETURN_REFUND',reasonCode:'QUALITY',description:'TEST取件预约和消息自检',refundFreightFee:0,evidenceFileIds:[],version:mine.version})
  let after = await get('merchant','/mall4cloud_order/m/aftersales/'+applied.aftersaleId)
  if(after.status==='PENDING_REVIEW') after=await once('pickup-review','merchant',`/mall4cloud_order/m/aftersales/${applied.aftersaleId}/review`,{decision:'APPROVE',reason:'允许TEST取件',version:after.version})
  let booking = state.pickupBooking
  if(!booking) {
    const slots = await get('consumer',`/mall4cloud_order/a/aftersales/${applied.aftersaleId}/pickup-slots`)
    const slot = slots.find(item=>item.available)
    booking = await once('pickup-book','consumer',`/mall4cloud_order/a/aftersales/${applied.aftersaleId}/pickup`,{addressId:state.shippingAddresses.consumer.addrId,timeSlotId:slot.timeSlotId,version:after.version})
    state.pickupBooking = booking; await save()
  }
  const original = state.intents['pickup-book']
  const replay = need(await request('consumer','POST',`/mall4cloud_order/a/aftersales/${applied.aftersaleId}/pickup`,original.body,original.key))
  const current = await get('consumer',`/mall4cloud_order/a/aftersales/${applied.aftersaleId}/pickup`)
  await check('TEST pickup keeps one appointment and original trace',replay.appointmentId===booking.appointmentId&&current.logistics.mode==='TEST'&&current.logistics.events.length>=1,{appointmentId:booking.appointmentId,startsAt:booking.startsAt,stage:current.logistics.status})
  const stranger=await request('second','GET',`/mall4cloud_order/a/aftersales/${applied.aftersaleId}/pickup`)
  await check('Pickup is private to its owner',stranger.status===404||stranger.status===403)
  const messages=await get('consumer','/mall4cloud_user/a/messages/page?pageNum=1&pageSize=100')
  await check('Order and aftersale messages persisted',messages.total>0)
  const marked=need(await request('consumer','PUT','/mall4cloud_user/a/messages/read',{all:true,ids:[]}))
  const unread=await get('consumer','/mall4cloud_user/a/messages/unread-count')
  await check('Owned inbox read operation clears unread count',unread.count===0||unread.unreadCount===0)
} else if (phase === 'aftersales') {
  const current = await get('merchant', '/mall4cloud_multishop/m/return-address')
  if (!current) {
    const address = { ...state.shippingAddresses.consumer }; delete address.addrId; delete address.unavailableReason
    address.version = 0
    state.returnAddress = need(await request('merchant', 'PUT', '/mall4cloud_multishop/m/return-address', address)); await save()
  }
  const before = await get('merchant', '/mall4cloud_product/admin/spu?spuId=' + state.customProduct.spuId)
  const partial = await returnAndInspect('partial-cash', state.channelTrades.ALIPAY.orders[0].orderId, 1, 9000)
  const native = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + state.channelTrades.ALIPAY.orders[0].orderId)
  await check('Partial refund respects quantity and paid amount', native.orderItems[0].refundedQuantity === 1 && native.orderItems[0].refundedFee === 9000)
  const restockBusiness = 'aftersale:' + partial.aftersaleId + ':restock:' + native.orderItems[0].orderItemId
  let restocks = []
  for (let i=0;i<25;i++) {
    const ledger = await get('merchant','/mall4cloud_product/m/inventory/ledger?skuId='+state.customProduct.skus[0].skuId+'&pageNum=1&pageSize=100')
    restocks = ledger.list.filter(row=>row.businessId===restockBusiness)
    if(restocks.length) break
    await pause()
  }
  await check('Inspected resale stock returns exactly once', restocks.length===1 && restocks[0].kind==='REFUND_RESTOCK' && restocks[0].actualDelta===1,{businessId:restockBusiness,entryId:restocks[0]?.entryId})
  const orderId = state.replacementTrade.orders[0].orderId
  const order = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + orderId)
  let cancelled = await once('balance-paid-cancel', 'consumer', '/mall4cloud_order/a/orders/' + orderId + '/cancel-paid', state.intents['balance-paid-cancel']?.body ?? { version: order.version, reason: '本地整单余额及券积分原路恢复自检' })
  state.balancePaidCancel = cancelled; await save()
  let result
  for (let i=0;i<25;i++) {
    const original = state.intents['balance-paid-cancel']
    cancelled = need(await request('consumer','POST','/mall4cloud_order/a/orders/'+orderId+'/cancel-paid',original.body,original.key))
    result = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + orderId)
    if (cancelled.refundId) await request('consumer','GET','/mall4cloud_payment/a/refunds/'+cancelled.refundId)
    if (result.status === 6) break
    await pause()
  }
  await check('Whole balance cancellation closes original order', result.status === 6, { orderId, refundId: cancelled.refundId })
} else if (phase === 'fulfillment') {
  state.fulfilledOrders ??= {}
  for (const channel of ['ALIPAY','PAYPAL']) {
    const orderId = state.channelTrades[channel].orders[0].orderId
    let order = await get('merchant', '/mall4cloud_order/m/order/order_info/' + orderId)
    if (order.status === 2) {
      const body = { orderId, carrierCode: 'MORROW_LOCAL_TEST', trackingNumber: 'MORROWTEST' + orderId.padStart(12,'0'), version: order.version }
      order = await once('ship-' + channel, 'merchant', '/mall4cloud_order/m/order/delivery', body)
    }
    await check(channel + ' TEST shipment persisted', order.status === 3 || order.status === 5, { orderId })
    let mine = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + orderId)
    if (mine.status === 3) mine = need(await write('receipt-' + channel, 'consumer', 'PUT', '/mall4cloud_order/p/myOrder/receipt/' + orderId, state.intents['receipt-' + channel]?.body ?? { version: mine.version }))
    await check(channel + ' receipt preserves readable original address', mine.status === 5 && mine.orderAddr !== null && mine.orderAddr.provinceId === state.shippingAddresses.consumer.provinceId)
    state.fulfilledOrders[channel] = mine; await save()
  }
  const item = state.fulfilledOrders.ALIPAY.orderItems[0]
  if (!state.orderReview) {
    state.orderReview = await once('review-create', 'consumer', '/mall4cloud_product/a/reviews', { orderItemId: item.orderItemId, rating: 5, logisticsRating: 5, serviceRating: 5, content: '本地合成订单，商品与描述一致，测试物流信息可追溯。', imageFileIds: [], anonymous: true }); await save()
  }
  let review = await get('platform', '/mall4cloud_product/p/reviews/' + state.orderReview.reviewId)
  if (review.status !== 'APPROVED') review = await once('review-approve', 'platform', `/mall4cloud_product/p/reviews/${review.reviewId}/review`, { decision: 'APPROVE', reason: '合成数据内容审核', version: review.version })
  const publicReviews = await get('', `/mall4cloud_product/ua/spu/${state.customProduct.spuId}/reviews?pageNum=1&pageSize=20`)
  await check('Approved order review publicly visible', publicReviews.list.some(value => value.reviewId === review.reviewId))
  const original = state.intents['review-create']
  const replay = need(await request('consumer','POST','/mall4cloud_product/a/reviews',original.body,original.key))
  await check('Review reward submission replays the original review', replay.reviewId === state.orderReview.reviewId)
} else if (phase === 'operations') {
  state.storefront ??= {}
  for (const [actor, role, shop] of [['platform','p','0'], ['merchant','m',state.customProduct.shopId]]) {
    const bannerFile = await ctx.upload(actor, 'SHOP_BANNER', actor + '-home-banner')
    for (const client of ['WEB','MINI']) {
      for (const resource of ['sections','banners']) {
        const key = actor + '-' + client + '-' + resource
        const title = '本地' + client + resource + '-' + suffix
        const base = `/mall4cloud_multishop/${role}/storefront/${resource}`
        const current = await get(actor, base)
        let record = current.list.find(item => item.title === title)
        if (!record) {
          const window = { startsAt: state.marketingWindow.startsAt, endsAt: state.marketingWindow.expiresAt }
          const body = resource === 'sections' ? { title, client, seq: 1, ...window, type: 'SPU_LIST', spuIds: [state.customProduct.spuId], limit: 5 } : { title, client, position: 'HERO', linkType: 'SPU', linkValue: state.customProduct.spuId, fileId: bannerFile.fileId, seq: 1, ...window }
          record = need(await request(actor, 'POST', base, body))
          state.storefront[key] = record; await save()
        }
        if (record.status !== 'PUBLISHED') record = need(await request(actor, 'POST', base + '/' + (record.sectionId ?? record.imgId) + '/publish', { version: record.version }))
        state.storefront[key] = record; await save()
      }
      const home = await get('', `/mall4cloud_multishop/ua/storefront/home?shopId=${shop}&client=${client}`)
      const sectionId = state.storefront[actor + '-' + client + '-sections'].sectionId
      const bannerId = state.storefront[actor + '-' + client + '-banners'].imgId
      await check(actor + ' ' + client + ' published content is publicly readable', home.sections.some(item => item.sectionId === sectionId && item.products?.some(product => product.spuId === state.customProduct.spuId)) && home.banners.some(item => item.imgId === bannerId))
    }
  }
} else if (phase === 'unknown' || phase === 'unknown-fresh') {
  const scope = phase === 'unknown-fresh' ? 'unknown-fresh' : 'unknown'
  const trade = await quoteOrder(scope, { skuId: state.customProduct.skus[0].skuId, count: 1, addressId: state.shippingAddresses.consumer.addrId, points: 0 })
  state[scope === 'unknown' ? 'unknownTrade' : 'freshUnknownTrade'] = trade; await save()
  const attempt = await once(scope + '-attempt', 'consumer', `/mall4cloud_payment/a/payment/groups/${trade.paymentGroupId}/attempts`, { channel: 'WECHAT' })
  state[scope === 'unknown' ? 'unknownAttempt' : 'freshUnknownAttempt'] = attempt; await save()
  let control = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`)
  if (!state.intents[scope + '-set']?.completed) need(await write(scope + '-set', 'consumer', 'POST', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`, { outcome: 'UNKNOWN', version: control.version }))
  const status = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}`)
  await check('Unknown payment remains unresolved', status.status === 'UNKNOWN')
  const competing = await write(scope + '-competing', 'consumer', 'POST', `/mall4cloud_payment/a/payment/groups/${trade.paymentGroupId}/attempts`, { channel: 'PAYPAL' })
  await check('Unknown blocks another payment channel', ['PAYMENT_IN_PROGRESS', 'ORDER_STATE_CONFLICT'].includes(competing.body.code))
  const stranger = await request('second', 'GET', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}`)
  await check('Cross-user attempt denied', stranger.status === 404)
  const group = await get('consumer', '/mall4cloud_payment/a/payment/groups/' + trade.paymentGroupId)
  const closed = await write(scope + '-close', 'consumer', 'POST', `/mall4cloud_payment/a/payment/groups/${trade.paymentGroupId}/close`, state.intents[scope + '-close']?.body ?? { version: group.version, reason: '核验未知付款不可提前释放' })
  const frozen = await get('consumer', '/mall4cloud_payment/a/payment/groups/' + trade.paymentGroupId)
  await check('Unknown does not close or release payment group', frozen.status === 'UNKNOWN' && (closed.body.data?.canRequote === false || ['PAYMENT_IN_PROGRESS','PAYMENT_RESULT_UNKNOWN'].includes(closed.body.code)))
  control = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`)
  const outcome = Date.parse(trade.expiresAt) <= Date.now() ? 'FAILED' : 'SUCCEEDED'
  need(await write(scope + '-resolve', 'consumer', 'POST', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`, { outcome, version: control.version }))
  const resolved = await get('consumer', `/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}`)
  state[scope === 'unknown' ? 'unknownResolved' : 'freshUnknownResolved'] = resolved; await save()
  await check('Original unknown payment resolves without replacement attempt', resolved.status === outcome && resolved.attemptId === attempt.attemptId)
} else if (phase === 'trade') {
  if (!state.twoShopQuote) {
    let cart = await get('consumer', '/mall4cloud_product/a/shop_cart/info')
    for (const [item, count] of [[state.customProduct, 2], [state.secondProduct, 1]]) {
      if (!cart.shopCarts.flatMap(shop => shop.shopCartItem).some(line => line.skuId === item.skus[0].skuId))
        need(await request('consumer', 'POST', '/mall4cloud_product/a/shop_cart/change_item', { spuId: item.spuId, skuId: item.skus[0].skuId, count }))
    }
    cart = await get('consumer', '/mall4cloud_product/a/shop_cart/info')
    const ids = cart.shopCarts.flatMap(shop => shop.shopCartItem).filter(item => [state.customProduct.skus[0].skuId, state.secondProduct.skus[0].skuId].includes(item.skuId)).map(item => item.cartItemId)
    const input = { cartItemIds: ids, addressId: state.shippingAddresses.consumer.addrId, points: 1000, shopCouponIds: { [state.customProduct.shopId]: state.coupons.shopInstance.couponInstanceId }, platformCouponId: state.coupons.platformInstance.couponInstanceId }
    state.twoShopInput = input
    state.twoShopQuote = need(await request('consumer', 'POST', '/mall4cloud_order/a/checkout/quote', input)); await save()
  }
  const quote = state.twoShopQuote
  await check('R06 R07 R08 R16 combined pricing', quote.goodsFee === 26000 && quote.discountFee === 800 && quote.pointsFee === 1000 && quote.freightFee === 700 && quote.payableFee === 24900, { goodsFee: quote.goodsFee, discountFee: quote.discountFee, pointsFee: quote.pointsFee, freightFee: quote.freightFee, payableFee: quote.payableFee })
  const trade = await once('two-shop-submit', 'consumer', '/mall4cloud_order/a/checkout/submit', { quoteId: quote.quoteId })
  state.twoShopTrade = trade; await save()
  const secondOrder = trade.orders.find(item => item.shopId === state.secondProduct.shopId)
  const current = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + secondOrder.orderId)
  const cancel = state.intents['two-shop-cancel']?.completed ? state.intents['two-shop-cancel'].result : need(await write('two-shop-cancel', 'consumer', 'PUT', '/mall4cloud_order/p/myOrder/cancel/' + secondOrder.orderId, { version: current.version, reason: '保留第一店并重新分摊权益' }))
  state.twoShopCancelled = cancel; await save()
  await check('Partial cancellation requires authoritative replacement', cancel.requiresRequote === true)
  if (!state.replacementQuote) {
    const group = await get('consumer', '/mall4cloud_payment/a/payment/groups/' + trade.paymentGroupId)
    const remaining = trade.orders.filter(item => item.orderId !== secondOrder.orderId).map(item => item.orderId)
    state.replacementInput = { ...state.twoShopInput, paymentGroupId: trade.paymentGroupId, orderIds: remaining, version: group.version }; delete state.replacementInput.cartItemIds
    state.replacementQuote = need(await write('two-shop-requote', 'consumer', 'POST', '/mall4cloud_order/a/checkout/requote', state.replacementInput)); await save()
  }
  const replacement = state.replacementQuote
  await check('Replacement keeps original group and goods deadline', replacement.replacementOf === trade.paymentGroupId && Date.parse(replacement.expiresAt) <= Date.parse(trade.expiresAt) && replacement.payableFee === 16200, { replacementOf: replacement.replacementOf, payableFee: replacement.payableFee })
  const migrated = await once('two-shop-replacement-submit', 'consumer', '/mall4cloud_order/a/checkout/submit', { quoteId: replacement.quoteId })
  state.replacementTrade = migrated; await save()
  await check('Replacement retains trade and surviving order identities', migrated.tradeId === trade.tradeId && migrated.orders[0].orderId === trade.orders.find(item => item.shopId === state.customProduct.shopId).orderId && migrated.paymentGroupId !== trade.paymentGroupId)
  await pay('two-shop-replacement', migrated, 'BALANCE')
} else if (phase === 'exchange') {
  if (!state.exchangeProduct) {
    const all = await get('platform', '/mall4cloud_product/p/exchanges/page?pageNum=1&pageSize=100')
    state.exchangeProduct = all.list.find(item => item.skuId === state.customProduct.skus[0].skuId) ?? need(await request('platform', 'POST', '/mall4cloud_product/p/exchanges', { skuId: state.customProduct.skus[0].skuId, pointsRequired: 100, exchangeStock: 20, perUserLimit: 10, status: 1 })); await save()
  }
  const exchange = await once('exchange-create-1', 'consumer', '/mall4cloud_order/a/exchange-orders', { exchangeProductId: state.exchangeProduct.exchangeProductId, addressId: state.shippingAddresses.consumer.addrId, quantity: 2 })
  state.exchangeOrder = exchange; await save()
  const native = await get('consumer', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + exchange.orderId)
  await check('Point exchange uses zero-cash paid order', exchange.freightFee === 0 && exchange.orderType === 'POINT_EXCHANGE' && native.actualTotal === 0, { exchangeOrderId: exchange.exchangeOrderId, orderId: exchange.orderId })
} else if (phase === 'onboarding-product') {
  const app=state.applicationApproved
  await ctx.loginAs('newMerchant',app.merchantUserName ?? state.activationResult.userName,state.credentials.merchantPassword,1)
  const base='/mall4cloud_product/admin/category'
  let categories=await get('newMerchant',base+'/shop_categories')
  for(const name of ['入驻交付分类','入驻交付商品']) {
    if(categories.some(item=>item.name===name)) continue
    const parentId=name==='入驻交付分类'?'0':categories.find(item=>item.name==='入驻交付分类').categoryId
    need(await request('newMerchant','POST',base,{scope:'SHOP',name,parentId,imgFileId:null,seq:1,status:1}))
    categories=await get('newMerchant',base+'/shop_categories')
  }
  const image=await ctx.upload('newMerchant','PRODUCT','new-merchant-product')
  const input=structuredClone(state.customProductInput)
  input.name='新入驻店铺交付商品-'+suffix
  input.shopCategoryId=categories.find(item=>item.name==='入驻交付商品').categoryId
  input.mainImgFileId=image.fileId;input.imageFileIds=[image.fileId]
  input.skuList[0].merchantCode='NEW-'+state.runId.slice(0,8)
  const published=await product('newMerchant','newMerchantProduct',input)
  await check('Approved applicant owns and publishes product',published.shopId===app.shopId && published.saleStatus==='ON_SALE',{spuId:published.spuId,shopId:app.shopId})
  let found=false
  for(let i=0;i<30;i++) {
    const result=await get('','/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=20&keyword='+encodeURIComponent(input.name))
    found=result.list.some(group=>group.spus.some(item=>item.spuId===published.spuId))
    if(found) break
    await pause()
  }
  await check('Approved applicant product reaches public search',found)
} else {
  throw Error('Choose onboarding, marketing, channels, trade or exchange')
}
const summary = { phase, checks: state.businessEvidence.slice(evidenceStart).filter(item => item.phase === phase), at: new Date().toISOString() }
await fs.writeFile(path.join(ctx.runtime, 'business-' + phase + '.json'), JSON.stringify(summary, null, 2))
console.log(JSON.stringify({ phase, passed: summary.checks.filter(item => item.passed).length }))
