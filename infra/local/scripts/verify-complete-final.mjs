// Focused final business assertions. All writes use the real gateway; SQL is read-only evidence.
import {createContext} from './complete-business-context.mjs'
import fs from 'node:fs/promises'
import path from 'node:path'
import crypto from 'node:crypto'
import {execFile} from 'node:child_process'
import {promisify} from 'node:util'
const ctx=await createContext(process.env.MORROW_ENV_FILE),{state,need,request,save}=ctx
const phase=process.argv[2],checks=[]
const get=async(actor,url)=>need(await request(actor,'GET',url))
async function check(name,passed,detail={}){checks.push({name,passed:!!passed,detail});if(!passed)throw Error(name)}
async function once(scope,actor,url,body,method='POST'){if(state.intents[scope]?.completed)return state.intents[scope].result;return need(await ctx.write(scope,actor,method,url,body))}
async function wait(read,predicate){for(let n=0;n<30;n++){const value=await read();if(predicate(value))return value;await new Promise(resolve=>setTimeout(resolve,1000))}throw Error('Timed out waiting for committed business result')}
state.final??={}
if(phase==='maintenance'){
  if(!state.final.trade){
    const input={skuId:state.customProduct.skus[0].skuId,count:1,addressId:state.shippingAddresses.consumer.addrId,points:0,invoice:{type:'ORDINARY',title:'本地合成凭证抬头',taxNumber:'91330100123456789A'}}
    if(!state.final.quote || Date.parse(state.final.quote.expiresAt)<=Date.now())state.final.quote=need(await request('consumer','POST','/mall4cloud_order/a/checkout/buy-now/quote',input))
    await save();state.final.trade=await once('final-invoice-submit','consumer','/mall4cloud_order/a/checkout/submit',{quoteId:state.final.quote.quoteId});await save()
  }
  const trade=state.final.trade,orderId=trade.orders[0].orderId,invoicePath='/mall4cloud_order/a/orders/'+orderId+'/invoice'
  let order=await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId)
  if(order.status===1){
    const rejected=await request('consumer','PUT','/mall4cloud_order/a/orders/'+orderId+'/address',{addressId:state.shippingAddresses.consumer.addrId,version:order.version,reason:'未付款应重新报价'})
    await check('Unpaid address changes require explicit requote',rejected.body.code==='ADDRESS_CHANGE_REQUIRES_REQUOTE')
    let attempt=await once('final-invoice-attempt','consumer',`/mall4cloud_payment/a/payment/groups/${trade.paymentGroupId}/attempts`,{channel:'ALIPAY'})
    if(attempt.status!=='SUCCEEDED'){const control=await get('consumer',`/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`);await check('Invoice trade uses explicit TEST channel',control.mode==='TEST');await once('final-invoice-paid','consumer',`/mall4cloud_payment/a/payment/attempts/${attempt.attemptId}/test-result`,{outcome:'SUCCEEDED',version:control.version})}
    await get('consumer','/mall4cloud_payment/a/payment/attempts/'+attempt.attemptId)
    order=await wait(()=>get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId),value=>value.status===2)
  }
  if(!state.final.address){
    const old=state.shippingAddresses.consumer
    state.final.address=need(await request('consumer','POST','/mall4cloud_user/user_addr',{consignee:'本地合成收件人',mobile:'19900000000',provinceId:old.provinceId,cityId:old.cityId,areaId:old.areaId,province:old.province,city:old.city,area:old.area,addr:'本地换址自检-'+state.runId.slice(0,8),isDefault:0,postCode:'710100'}));await save()
  }
  if(order.status===2){
    const before=order.orderAddr.orderAddrId,fees=order.fees
    const body=state.intents['final-change-address']?.body||{addressId:state.final.address.addrId,version:order.version,reason:'核验已付款地址复制快照'}
    const updated=await once('final-change-address','consumer',`/mall4cloud_order/a/orders/${orderId}/address`,body,'PUT')
    const replay=need(await request('consumer','PUT',`/mall4cloud_order/a/orders/${orderId}/address`,body))
    await check('Paid address creates a private new snapshot without changing fees',updated.orderAddr.addr===state.final.address.addr && JSON.stringify(updated.fees)===JSON.stringify(fees) && replay.orderAddr.orderAddrId===updated.orderAddr.orderAddrId,{orderId,oldSnapshot:before,newSnapshot:updated.orderAddr.orderAddrId})
    const foreign=await request('second','PUT',`/mall4cloud_order/a/orders/${orderId}/address`,body)
    await check('Foreign consumer cannot change this order address',foreign.status===404 || foreign.status===403)
    order=await get('merchant','/mall4cloud_order/m/order/order_info/'+orderId)
  }
  let invoice=await get('consumer',invoicePath)
  if(invoice.status!=='COMPLETED'){
    const forbidden=await request('secondShop','POST',`/mall4cloud_order/m/orders/${orderId}/invoice`,{decision:'COMPLETE',documentFileId:null,reason:'不应允许跨店处理',version:invoice.version})
    await check('Another shop cannot process the invoice',forbidden.status===403 || forbidden.status===404)
    invoice=await once('final-invoice-process','merchant',`/mall4cloud_order/m/orders/${orderId}/invoice`,{decision:'COMPLETE',documentFileId:null,reason:'课程合成订单TEST凭证',version:invoice.version})
  }
  invoice=await get('consumer',invoicePath)
  const document=await get('consumer',invoice.documentUrl)
  await check('Invoice produces a real protected TEST voucher',invoice.status==='COMPLETED' && invoice.isTest===true && document.orderId===orderId && document.isTest===true && document.invoice.taxNumber==='91330100123456789A')
  const denied=await request('second','GET',invoice.documentUrl)
  await check('Invoice document denies other consumers',denied.status===403 || denied.status===404)
  let merchant=await get('merchant','/mall4cloud_order/m/order/order_info/'+orderId)
  if(merchant.status===2)await once('final-invoice-shipment','merchant','/mall4cloud_order/m/order/delivery',{orderId,carrierCode:'MORROW_LOCAL_TEST',trackingNumber:'MORROWTEST'+orderId.padStart(12,'0'),version:merchant.version})
  order=await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId)
  if(order.status===3)order=await once('final-invoice-receipt','consumer','/mall4cloud_order/p/myOrder/receipt/'+orderId,{version:order.version},'PUT')
  state.final.received=order;await save()
  await check('Updated address survives shipping and receipt',order.status===5 && order.orderAddr.addr===state.final.address.addr)
}else if(phase==='review-interactions'){
  const order=state.final.received;if(!order)throw Error('Run maintenance first')
  const created=await once('final-review-create','consumer','/mall4cloud_product/a/reviews',{orderItemId:order.orderItems[0].orderItemId,rating:5,logisticsRating:5,serviceRating:5,content:'待审核的合成评价，准备验证本人修改和审核状态。',imageFileIds:[],anonymous:false})
  state.final.reviewId=created.reviewId;await save()
  let review=(await get('consumer','/mall4cloud_product/a/reviews/page?pageNum=1&pageSize=100')).list.find(r=>r.reviewId===created.reviewId)
  if(review.canEdit){
    const input={content:'已修订的合成使用评价，地址和物流均已核验，等待平台审核通过。',imageFileIds:[],version:review.version}
    const other=await request('second','PUT',`/mall4cloud_product/a/reviews/${review.reviewId}`,input)
    await check('Other consumer cannot edit a review',other.status===403||other.status===404)
    const edited=await once('final-review-edit','consumer',`/mall4cloud_product/a/reviews/${review.reviewId}`,input,'PUT')
    await check('Owner edit returns to pending at next version',edited.status==='PENDING'&&edited.version>review.version&&edited.content===input.content)
    review=edited
  }
  if(review.status!=='APPROVED')await once('final-review-approve','platform',`/mall4cloud_product/p/reviews/${review.reviewId}/review`,{decision:'APPROVE',reason:'核验修订后审核',version:review.version})
  const like=need(await request('second','PUT',`/mall4cloud_product/a/reviews/${review.reviewId}/like`,{liked:true}))
  const repeated=need(await request('second','PUT',`/mall4cloud_product/a/reviews/${review.reviewId}/like`,{liked:true}))
  await check('Repeated like records one relation',like.liked===true&&like.likeCount===repeated.likeCount&&like.likeCount>=1)
  const unlike=need(await request('second','PUT',`/mall4cloud_product/a/reviews/${review.reviewId}/like`,{liked:false}))
  await check('Unlike removes only this relation',unlike.liked===false&&unlike.likeCount===like.likeCount-1)
  const report=await once('final-review-report','second',`/mall4cloud_product/a/reviews/${review.reviewId}/reports`,{reason:'OTHER',description:'本地合成举报，用于核验平台处理和重复请求'})
  const original=state.intents['final-review-report'],replay=need(await request('second','POST',`/mall4cloud_product/a/reviews/${review.reviewId}/reports`,original.body,original.key))
  await check('Report reuses original idempotent record',report.id===replay.id)
  const reports=await get('platform','/mall4cloud_product/p/review-reports/page?pageNum=1&pageSize=100'),current=reports.list.find(v=>v.reportId===report.id)
  if(current.status==='PENDING')await once('final-report-resolve','platform',`/mall4cloud_product/p/review-reports/${report.id}/resolve`,{decision:'KEEP',reason:'合成举报审核后保留评价',version:current.version})
  const resolved=(await get('platform','/mall4cloud_product/p/review-reports/page?pageNum=1&pageSize=100')).list.find(v=>v.reportId===report.id)
  await check('Platform resolution is persisted',resolved.status==='RESOLVED'&&resolved.decision==='KEEP')
  const hiddenEdit=await request('consumer','PUT',`/mall4cloud_product/a/reviews/${review.reviewId}`,{content:'审核后不可绕过审核改正文',imageFileIds:[],version:review.version+1})
  await check('Approved review body cannot be silently edited',hiddenEdit.body.code!=='00000'&&hiddenEdit.status<500)
}else if(phase==='platform-intervention'){
  const orderId=state.freshUnknownTrade.orders[0].orderId,order=await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId)
  const line=order.orderItems[0],fee=order.allocations.find(v=>v.orderItemId===line.orderItemId).payableGoodsFee
  const original=await once('final-platform-valid-apply','consumer','/mall4cloud_order/a/aftersales',{orderId,items:[{orderItemId:line.orderItemId,quantity:1,refundGoodsFee:fee}],type:'REFUND_ONLY',reasonCode:'OTHER',description:'合成平台介入重占用核验',refundFreightFee:0,evidenceFileIds:[],version:order.version})
  const id=original.aftersaleId,path='/mall4cloud_order/a/aftersales/'+id
  let after=await get('merchant','/mall4cloud_order/m/aftersales/'+id)
  if(after.status==='PENDING_REVIEW')after=await once('final-platform-merchant-reject','merchant',`/mall4cloud_order/m/aftersales/${id}/review`,{decision:'REJECT',reason:'合成商家驳回，供消费者申请平台介入',version:after.version})
  if(after.status==='REJECTED'&&!state.intents['final-platform-request']?.completed){const denied=await request('second','POST',path+'/platform-review',{reason:'跨人请求应拒绝',version:after.version},crypto.randomUUID());await check('Other consumer cannot request intervention',denied.status===403||denied.status===404);after=await once('final-platform-request','consumer',path+'/platform-review',{reason:'请求平台复核合成售后',version:after.version});await check('Merchant-rejected request reclaims original guarded reservation',after.status==='PLATFORM_PENDING')}
  const pending=state.intents['final-platform-request'];const replay=need(await request('consumer','POST',path+'/platform-review',pending.body,pending.key));await check('Original intervention key replays same aftersale',replay.aftersaleId===id)
  after=await get('platform','/mall4cloud_order/p/aftersales/'+id)
  if(after.status==='PLATFORM_PENDING')await once('final-platform-reject','platform',`/mall4cloud_order/p/aftersales/${id}/arbitrate`,{decision:'REJECT',reason:'合成平台最终裁决，不触发退款',refundGoodsFee:fee,refundFreightFee:0,version:after.version})
  const final=await get('consumer',path),reopen=await request('consumer','POST',path+'/platform-review',{reason:'不得重开已裁决申请',version:final.version},crypto.randomUUID())
  await check('Final platform decision cannot be reopened',final.status==='REJECTED'&&reopen.body.code!=='00000'&&reopen.status<500)
}else if(phase==='notices-audit'){
  const title='本地正式公告-'+state.runId.slice(0,8)
  let notice=(await get('platform','/mall4cloud_platform/p/notices/page?pageNum=1&pageSize=100&keyword='+encodeURIComponent(title))).list.find(v=>v.title===title)
  if(!notice)notice=need(await request('platform','POST','/mall4cloud_platform/p/notices',{title,content:'<p>合成公告<strong>已发布</strong></p><script>alert(1)</script>',startsAt:new Date(Date.now()-60000).toISOString(),endsAt:new Date(Date.now()+86400000).toISOString(),status:1}))
  state.final.noticeId=notice.noticeId;await save()
  const published=await get('','/mall4cloud_platform/ua/site-config')
  await check('Published sanitized notice reaches public site configuration',published.notices.some(v=>v.noticeId===notice.noticeId&&!v.content.includes('<script>')))
  const stale=await request('platform','PUT','/mall4cloud_platform/p/notices',{...notice,version:Math.max(0,notice.version-1)})
  await check('Notice rejects stale version',stale.status===409||stale.status===422)
  const audit=await get('platform','/mall4cloud_platform/p/audit-logs/page?pageNum=1&pageSize=100&resourceType=NOTICE')
  await check('Notice audit uses actual actor and resource',audit.list.some(v=>v.resourceId===notice.noticeId))
  const merchant=await get('merchant','/mall4cloud_multishop/m/audit-logs/page?pageNum=1&pageSize=100')
  await check('Merchant audit exposes its own real staff events',merchant.list.length>0&&merchant.list.every(v=>v.sysType===1))
  const denied=await request('platformReader','POST','/mall4cloud_platform/p/notices',{title:'不应创建',content:'拒绝只读写入',startsAt:new Date().toISOString(),endsAt:new Date(Date.now()+60000).toISOString(),status:0})
  await check('Readonly platform account cannot publish notices',denied.status===403)
}else if(phase==='identity'){
  const site=await get('','/mall4cloud_platform/ua/site-config')
  state.final.phoneAccount??={oldPhone:'199000000'+String(crypto.randomInt(10,50)),newPhone:'199000000'+String(crypto.randomInt(50,100)),password:'Local_'+crypto.randomBytes(6).toString('hex')};await save()
  const account=state.final.phoneAccount
  async function smsFor(phone,scene){while(account.lastSmsAt && Date.now()-account.lastSmsAt<62000)await new Promise(resolve=>setTimeout(resolve,Math.min(30000,62000-(Date.now()-account.lastSmsAt))));const proof=await ctx.sms('',phone,scene);account.lastSmsAt=Date.now();await save();return proof}
  if(!account.registered){const sms=await smsFor(account.oldPhone,'REGISTER');need(await request('','POST','/mall4cloud_user/ua/user/register',{userName:account.oldPhone,password:account.password,nickName:'换绑合成会员',agreementVersion:site.agreementVersion,...sms}));account.registered=true;await save()}
  if(!account.changed){
    await ctx.loginAs('phoneActor',account.oldPhone,account.password,0)
    const login=await smsFor(account.oldPhone,'LOGIN'),token=need(await request('','POST','/mall4cloud_auth/ua/sms/login',{phone:account.oldPhone,smsRequestId:login.smsRequestId,code:login.smsCode}))
    await check('SMS login issues original consumer tokens',typeof token.accessToken==='string'&&typeof token.refreshToken==='string')
    const security=await get('phoneActor','/mall4cloud_auth/a/security'),old=await smsFor(account.oldPhone,'CHANGE_PHONE'),next=await smsFor(account.newPhone,'CHANGE_PHONE')
    const input={newPhone:account.newPhone,oldSmsRequestId:old.smsRequestId,oldCode:old.smsCode,newSmsRequestId:next.smsRequestId,newCode:next.smsCode,version:security.version}
    const result=need(await request('phoneActor','PUT','/mall4cloud_auth/a/phone',input));account.changed=true;account.version=result.version;await save()
    await check('Phone change advances security CAS version',result.version===security.version+1&&result.sessions===0)
    const response=await fetch('http://127.0.0.1:8000/mall4cloud_auth/a/security',{headers:{Authorization:token.accessToken}})
    await check('Phone change revokes earlier login sessions',response.status===401)
  }
  await ctx.loginAs('phoneActor',account.newPhone,account.password,0)
  const security=await get('phoneActor','/mall4cloud_auth/a/security')
  await check('New phone authenticates existing member and security revision',security.version===account.version&&security.maskedPhone===account.newPhone.slice(0,3)+'****'+account.newPhone.slice(7))
  const messages=await wait(()=>get('phoneActor','/mall4cloud_user/a/messages/page?pageNum=1&pageSize=100'),page=>page.list.some(v=>v.type==='SECURITY'))
  await check('Phone change emits one durable masked security message',messages.list.filter(v=>v.type==='SECURITY').length===1&&messages.list.every(v=>!v.content.includes(account.oldPhone)&&!v.content.includes(account.newPhone)))
  const arbitrary=await request('','POST','/mall4cloud_auth/ua/wechat/login',{code:'synthetic-invalid',openid:'must-not-be-trusted'})
  await check('Client openid is rejected before provider configuration',arbitrary.status===422)
  const disabled=await request('','POST','/mall4cloud_auth/ua/wechat/login',{code:'synthetic-invalid'})
  await check('Missing real WeChat credentials never produce fake identity',disabled.status===503)
}else if(phase==='financial-audit'){
  const execute=promisify(execFile),container=(await execute('docker',['ps','--filter','label=com.docker.compose.project='+ctx.config.MORROW_COMPOSE_PROJECT,'--filter','label=com.docker.compose.service=mysql','--format','{{.ID}}'])).stdout.trim()
  if(!/^[a-f0-9]{12,64}$/.test(container))throw Error('Expected one dedicated MySQL')
  const sql=async(text)=>(await execute('docker',['exec',container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "$1"','sh',text])).stdout.trim()
  const group=state.replacementTrade.paymentGroupId;if(!/^[a-f0-9-]{36}$/.test(group))throw Error('Invalid audit group')
  const hold=(await sql("SELECT amount_fee,status,refunded_fee FROM mall4cloud_payment.morrow_balance_hold WHERE payment_group_id='"+group+"';")).split('\t')
  await check('Cancelled balance order refunds exactly its captured amount',hold[0]==='16200'&&hold[1]==='DEBITED'&&hold[2]==='16200',{amount:hold[0],refunded:hold[2]})
  const rows=await sql("SELECT business_key,COUNT(*),SUM(delta_fee) FROM mall4cloud_payment.morrow_balance_ledger WHERE business_key IN(SELECT CONCAT('refund-',refund_id) FROM mall4cloud_payment.checkout_aftersale_refund WHERE payment_group_id='"+group+"' AND status='SUCCEEDED') AND type='REFUND' GROUP BY business_key;")
  await check('Balance refund ledger is unique',rows.split('\n').length===1&&rows.split('\t')[1]==='1'&&rows.split('\t')[2]==='16200')
  const batches=await sql("SELECT rb.refunded_points,ab.points,b.expires_at FROM mall4cloud_user.morrow_points_refund_batch rb JOIN mall4cloud_user.morrow_points_reservation r ON r.reservation_id=rb.reservation_id JOIN mall4cloud_user.morrow_points_reservation_batch ab ON ab.reservation_id=rb.reservation_id AND ab.batch_id=rb.batch_id AND ab.order_item_id=rb.order_item_id JOIN mall4cloud_user.morrow_points_batch b ON b.batch_id=rb.batch_id WHERE r.payment_group_id='"+group+"';")
  await check('Points refund rejoins original allocation and expiry',batches.includes('1000\t1000\t'),{batches})
  const originalCoupons=[state.coupons.shopInstance.couponInstanceId,state.coupons.platformInstance.couponInstanceId]
  if(!originalCoupons.every(id=>/^[1-9][0-9]{0,18}$/.test(id)))throw Error('Invalid run-specific coupon identities')
  const coupons=await sql('SELECT COUNT(*) FROM mall4cloud_multishop.morrow_marketing_coupon_instance WHERE coupon_instance_id IN('+originalCoupons.join(',')+') AND status=\'AVAILABLE\';')
  await check('Original shop and platform coupon instances are available again',coupons==='2')
  const ledger=await get('merchant',`/mall4cloud_product/m/inventory/ledger?skuId=${state.customProduct.skus[0].skuId}&pageNum=1&pageSize=100`)
  const originalId=(await sql('SELECT aftersale_id FROM mall4cloud_order.order_aftersale WHERE order_id='+state.exchangeOrder.orderId+' AND status=\'COMPLETED\';')).trim();if(!/^[1-9][0-9]{0,18}$/.test(originalId))throw Error('Missing original exchange cancellation');
  const paidCancelId=(await sql("SELECT aftersale_id FROM mall4cloud_payment.checkout_aftersale_refund WHERE payment_group_id='"+group+"' AND status='SUCCEEDED';")).trim();if(!/^[1-9][0-9]{0,18}$/.test(paidCancelId))throw Error('Missing paid cancellation refund proof');
  for(const [id,quantity] of [[originalId,2],[state.aftersales['partial-cash'].aftersaleId,1],[state.aftersales['zero-return'].aftersaleId,1],[paidCancelId,2]]){const entries=ledger.list.filter(v=>v.kind==='REFUND_RESTOCK'&&String(v.businessId).includes('aftersale:'+id+':'));await check('Aftersale '+id+' restocks once at authorized quantity',entries.length===1&&entries[0].actualDelta===quantity,{entries:entries.map(v=>({entryId:v.entryId,actualDelta:v.actualDelta}))})}
}else throw Error('Unknown final phase')
const report={phase,checks,at:new Date().toISOString()};await fs.writeFile(path.join(ctx.runtime,'business-'+phase+'.json'),JSON.stringify(report,null,2)+'\n');state.businessEvidence??=[];state.businessEvidence.push(...checks.map(v=>({...v,phase,at:report.at})));await save();console.log(JSON.stringify(report,null,2))
