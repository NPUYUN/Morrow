import{createContext}from'./regression-context.mjs'
import fs from'node:fs/promises';import path from'node:path';import crypto from'node:crypto'
const c=await createContext(process.env.MORROW_ENV_FILE),{state,request,need,save}=c
const phase=process.argv[2]??'boundaries',checks=[];state.regression??={}
const get=async(a,p)=>need(await request(a,'GET',p))
async function check(id,name,passed,detail={}){checks.push({id,name,passed:!!passed,detail});await fs.writeFile(path.join(c.runtime,'regression-'+phase+'.json'),JSON.stringify({phase,checks,at:new Date().toISOString()},null,2));if(!passed)throw Error(id+' '+name)}
const quote=async(actor='consumer',skuId=state.customProduct.skus[0].skuId,count=1)=>getQuote(actor,{skuId,count,addressId:state.shippingAddresses[actor].addrId,points:0})
async function getQuote(a,b){return need(await request(a,'POST','/mall4cloud_order/a/checkout/buy-now/quote',b))}
const once=async(k,a,p,b,method='POST')=>state.intents[k]?.completed?state.intents[k].result:need(await c.write(k,a,method,p,b))
if(phase==='boundaries'){
 const calls=[
  ['B01','Anonymous private order denied','','GET','/mall4cloud_order/p/myOrder/order_detail?orderId='+state.channelTrades.ALIPAY.orders[0].orderId,undefined,[401]],
  ['B02','Cross-owner order hidden','second','GET','/mall4cloud_order/p/myOrder/order_detail?orderId='+state.channelTrades.ALIPAY.orders[0].orderId,undefined,[403,404]],
  ['B03','Consumer cannot read platform staff','consumer','GET','/mall4cloud_platform/sys_user/page?pageNum=1&pageSize=10',undefined,[403]],
  ['B04','Read-only merchant cannot update freight','merchantReader','PUT','/mall4cloud_multishop/m/freight-rule',{defaultFee:1,freeThresholdFee:null,regions:[],version:state.freight.after.version},[403]],
  ['B05','Foreign merchant cannot read product','secondShop','GET','/mall4cloud_product/admin/spu?spuId='+state.customProduct.spuId,undefined,[403,404]],
  ['B06','Foreign address cannot be quoted','second','POST','/mall4cloud_order/a/checkout/buy-now/quote',{skuId:state.customProduct.skus[0].skuId,count:1,addressId:state.shippingAddresses.consumer.addrId,points:0},[403,404,409,422]],
 ]
 for(const[id,name,a,m,p,b,statuses]of calls){const r=await request(a,m,p,b,m==='GET'?undefined:crypto.randomUUID());await check(id,name,statuses.includes(r.status)&&r.body.code!=='00000',{http:r.status,code:r.body.code})}
 for(const[count,id]of[[0,'B07'],[-1,'B08'],[1.5,'B09'],[2147483648,'B10']]){const r=await request('consumer','POST','/mall4cloud_order/a/checkout/buy-now/quote',{skuId:state.customProduct.skus[0].skuId,count,addressId:state.shippingAddresses.consumer.addrId,points:0});await check(id,'Invalid quantity rejected: '+count,r.status===422,{code:r.body.code})}
 const freight=await get('merchant','/mall4cloud_multishop/m/freight-rule')
 const stale=await request('merchant','PUT','/mall4cloud_multishop/m/freight-rule',{defaultFee:500,freeThresholdFee:15000,regions:[],version:Math.max(0,freight.version-1)});await check('B11','Stale freight CAS rejected',stale.status===409&&stale.body.code==='VERSION_CONFLICT')
 const malformed=await request('consumer','POST','/mall4cloud_order/a/checkout/submit',{quoteId:'not-a-quote'},crypto.randomUUID());await check('B12','Malformed submission cannot write an order',malformed.body.code!=='00000'&&[404,409,422].includes(malformed.status))
 const ownFile=Object.values(state.uploads).find(x=>x.fileId)
 const forbidden=await request('second','GET','/mall4cloud_biz/a/files/'+ownFile.fileId);await check('B13','Private upload metadata not shared across users',[403,404].includes(forbidden.status))
 const exact=await fetch('http://127.0.0.1:8000/mall4cloud_auth/ua/login',{method:'OPTIONS',headers:{Origin:'https://app.morrow.local','Access-Control-Request-Method':'POST','Access-Control-Request-Headers':'content-type'}})
 await check('B14','Exact App origin preflight supported',exact.status>=200&&exact.status<300&&exact.headers.get('access-control-allow-origin')==='https://app.morrow.local',{http:exact.status})
 const evil=await fetch('http://127.0.0.1:8000/mall4cloud_auth/ua/login',{method:'OPTIONS',headers:{Origin:'https://untrusted.invalid','Access-Control-Request-Method':'POST'}})
 await check('B15','Untrusted App origin rejected',evil.headers.get('access-control-allow-origin')!=='https://untrusted.invalid',{http:evil.status})
}else if(phase==='concurrency'){
 await c.login('consumer');await c.login('second')
 let fixture=state.regression.stockProduct
 if(!fixture){const input=structuredClone(state.customProductInput);input.name='并发唯一库存-'+state.runId.slice(0,8);input.skuList[0].initialStock=1;input.skuList[0].merchantCode='RACE-'+state.runId.slice(0,8);const page=await get('merchant','/mall4cloud_product/admin/spu/page?pageNum=1&pageSize=100&name='+encodeURIComponent(input.name));fixture=page.list.find(x=>x.name===input.name)??need(await request('merchant','POST','/mall4cloud_product/admin/spu',input));state.regression.stockProduct=fixture;await save()}
 let product=await get('merchant','/mall4cloud_product/admin/spu?spuId='+fixture.spuId)
 if(product.reviewStatus==='DRAFT')product=need(await request('merchant','POST',`/mall4cloud_product/m/spu/${product.spuId}/submit-review`,{version:product.version}))
 if(product.reviewStatus==='PENDING')await once('race-approve','platform',`/mall4cloud_product/p/spu/${product.spuId}/review`,{decision:'APPROVE',reason:'单件库存并发核验',version:product.version})
 product=await get('merchant','/mall4cloud_product/admin/spu?spuId='+fixture.spuId)
 if(product.saleStatus!=='ON_SALE')need(await request('merchant','PUT','/mall4cloud_product/admin/spu/prod_status',{spuId:product.spuId,status:1,reason:'隔离库存并发核验',version:product.version}))
 product=await get('merchant','/mall4cloud_product/admin/spu?spuId='+fixture.spuId)
 await check('C01','Attribute-less SKU has no fabricated null specification',product.skus[0].properties==='-')
 if(!state.regression.raceQuotes){state.regression.raceQuotes=await Promise.all(['consumer','second'].map(a=>quote(a,product.skus[0].skuId)));await save()}
 const keys=['consumer','second'].map((a,i)=>{const v=c.intent('race-stock-'+a,{quoteId:state.regression.raceQuotes[i].quoteId});return{actor:a,...v}});await save()
 const results=await Promise.all(keys.map(x=>request(x.actor,'POST','/mall4cloud_order/a/checkout/submit',x.body,x.key)))
 for(let i=0;i<results.length;i++)if(results[i].body.code==='00000'){state.intents['race-stock-'+keys[i].actor].completed=true;state.intents['race-stock-'+keys[i].actor].result=results[i].body.data}
 state.regression.raceResults=results.map((r,i)=>({actor:keys[i].actor,status:r.status,code:r.body.code,data:r.body.data}));await save()
 const winners=state.regression.raceResults.filter(x=>x.code==='00000');await check('C02','Two consumers competing for one item have exactly one committed trade',winners.length===1,{results:state.regression.raceResults.map(x=>({actor:x.actor,http:x.status,code:x.code}))})
 const winner=winners[0],again=need(await request(winner.actor,'POST','/mall4cloud_order/a/checkout/submit',keys.find(x=>x.actor===winner.actor).body,keys.find(x=>x.actor===winner.actor).key));await check('C03','Stock winner recovery preserves original trade',again.tradeId===winner.data.tradeId)
 const stock=await get('merchant','/mall4cloud_product/admin/spu?spuId='+fixture.spuId);await check('C04','Single item is reserved exactly once',stock.skus[0].stock===0&&stock.skus[0].reservedStock===1,{stock:stock.skus[0].stock,reserved:stock.skus[0].reservedStock})
 const orderId=winner.data.orders[0].orderId,order=await get(winner.actor,'/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId)
 await once('race-winner-cancel',winner.actor,'/mall4cloud_order/p/myOrder/cancel/'+orderId,{version:order.version,reason:'回归清理原库存占用'},'PUT')
 const restored=await get('merchant','/mall4cloud_product/admin/spu?spuId='+fixture.spuId);await check('C05','Normal cancellation restores original inventory once',restored.skus[0].stock===1&&restored.skus[0].reservedStock===0)
 if(!state.regression.sameKeyQuote){state.regression.sameKeyQuote=await quote();await save()}
 const original=c.intent('concurrent-submit',{quoteId:state.regression.sameKeyQuote.quoteId});await save()
 const attempts=await Promise.all(Array.from({length:8},()=>request('consumer','POST','/mall4cloud_order/a/checkout/submit',original.body,original.key)))
 const accepted=attempts.filter(x=>x.body.code==='00000').map(x=>x.body.data.tradeId)
 const recovered=need(await request('consumer','POST','/mall4cloud_order/a/checkout/submit',original.body,original.key));state.regression.sameKeyTrade=recovered;original.completed=true;original.result=recovered;await save()
 await check('C06','Eight simultaneous identical submits converge on one trade',accepted.every(x=>x===recovered.tradeId)&&attempts.every(x=>x.body.code==='00000'||['IDEMPOTENCY_CONFLICT','OPERATION_IN_PROGRESS','TRADE_PROCESSING'].includes(x.body.code)),{attempts:8,distinctTradeIds:new Set([...accepted,recovered.tradeId]).size,codes:attempts.map(x=>x.body.code)})
 const changed=await request('consumer','POST','/mall4cloud_order/a/checkout/submit',{quoteId:state.regression.raceQuotes[0].quoteId},original.key);await check('C07','Original key rejects a changed body',changed.status===409&&changed.body.code==='IDEMPOTENCY_CONFLICT')
 const now=Date.now(),native=await get('consumer','/mall4cloud_order/p/myOrder/order_detail?orderId='+recovered.orders[0].orderId);await check('C08','Database default order time agrees with UTC wall time',Math.abs(Date.parse(native.createTime)-now)<120000,{createdAt:native.createTime,observedUtc:new Date(now).toISOString()})
}else throw Error('Unknown extended phase')
console.log(JSON.stringify({phase,passed:checks.length}))
