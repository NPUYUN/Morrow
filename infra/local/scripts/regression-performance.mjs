import{createContext}from'./regression-context.mjs';import fs from'node:fs/promises';import path from'node:path';import os from'node:os';import crypto from'node:crypto';import{performance}from'node:perf_hooks';import{execFile}from'node:child_process';import{promisify}from'node:util'
const execute=promisify(execFile),c=await createContext(process.env.MORROW_ENV_FILE),{state,config}=c
const report={runId:state.runId,startedAt:new Date().toISOString(),resource:{platform:os.platform(),logicalCpus:os.cpus().length,physicalMemoryBytes:os.totalmem()},plan:{warmupRequests:5,concurrency:[1,2,4],durationSeconds:5,maxRequestMs:12000,stopFreeMemoryBytes:512*1024*1024,stopErrorRate:0.05,stopP95Ms:3000,tradeSamples:4,providers:'LOCAL_TEST_ONLY',data:'run-specific product, address and trade intents'},steps:[],trades:[],status:'RUNNING'}
const file=path.join(c.runtime,'regression-performance.json');const save=()=>fs.writeFile(file,JSON.stringify(report,null,2))
await save()
let token
async function send(method,url,body,key,authorized=true){const start=performance.now();try{const r=await fetch('http://127.0.0.1:8000'+url,{method,headers:{...(body===undefined?{}:{'Content-Type':'application/json'}),...(authorized?{Authorization:token}:{}),...(key?{'Idempotency-Key':key}:{})},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(12000)});const data=await r.json();return{passed:r.ok&&data.code==='00000',status:r.status,code:data.code,data:data.data,ms:performance.now()-start}}catch(e){return{passed:false,status:0,code:e.name,ms:performance.now()-start}}}
const need=r=>{if(!r.passed)throw Error('Performance operation unresolved: '+r.code);return r.data}
function metrics(samples,seconds){const a=samples.map(x=>x.ms).sort((a,b)=>a-b);const percentile=p=>a[Math.min(a.length-1,Math.ceil(a.length*p)-1)]??null;return{requests:samples.length,successes:samples.filter(x=>x.passed).length,errors:samples.filter(x=>!x.passed).reduce((m,x)=>(m[x.code]=(m[x.code]??0)+1,m),{}),successRate:samples.length?samples.filter(x=>x.passed).length/samples.length:0,tps:seconds?samples.filter(x=>x.passed).length/seconds:0,p50Ms:percentile(.5),p95Ms:percentile(.95),p99Ms:percentile(.99)}}
async function resources(){try{const ids=(await execute('docker',['ps','--filter','label=com.docker.compose.project='+config.MORROW_COMPOSE_PROJECT,'--format','{{.ID}}'],{timeout:10000})).stdout.trim().split(/\s+/);return(await execute('docker',['stats','--no-stream','--format','{{.Name}} CPU={{.CPUPerc}} MEM={{.MemUsage}} IO={{.BlockIO}} NET={{.NetIO}}',...ids],{timeout:10000})).stdout.trim().split('\n')}catch{return['RESOURCE_SAMPLING_FAILED']}}
try{
 token=need(await send('POST','/mall4cloud_auth/ua/login',{principal:config.MORROW_DEMO_PHONE,credentials:config.MORROW_DEMO_PASSWORD,sysType:0},undefined,false)).accessToken
 const input={skuId:state.customProduct.skus[0].skuId,count:1,addressId:state.shippingAddresses.consumer.addrId,points:0}
 for(const workload of ['cached-category-read','checkout-quote']){
  const request=()=>send(workload==='cached-category-read'?'GET':'POST',workload==='cached-category-read'?'/mall4cloud_product/ua/category/shop_category_list':'/mall4cloud_order/a/checkout/buy-now/quote',workload==='cached-category-read'?undefined:input,undefined,workload!=='cached-category-read')
  for(let n=0;n<5;n++)need(await request())
  for(const concurrency of report.plan.concurrency){
   if(os.freemem()<report.plan.stopFreeMemoryBytes){report.status='BLOCKED';report.stopReason='HOST_FREE_MEMORY_BELOW_512_MIB';await save();break}
   const samples=[],begin=performance.now(),until=begin+5000
   await Promise.all(Array.from({length:concurrency},async()=>{while(performance.now()<until)samples.push(await request())}))
   const elapsed=(performance.now()-begin)/1000,summary=metrics(samples,elapsed);report.steps.push({workload,concurrency,elapsedSeconds:elapsed,hostFreeMemoryBytes:os.freemem(),...summary,resources:await resources()});await save()
   if(summary.successRate<.95||summary.p95Ms>3000){report.status='STOPPED';report.stopReason='ERROR_OR_LATENCY_THRESHOLD';break}
  }
  if(report.status!=='RUNNING')break
 }
 if(report.status==='RUNNING'){
  state.performanceIntents??={}
  for(let i=0;i<4;i++){
   if(os.freemem()<report.plan.stopFreeMemoryBytes){report.status='BLOCKED';report.stopReason='HOST_FREE_MEMORY_BELOW_512_MIB';break}
   const start=performance.now(),label='full-transaction-'+i
   state.performanceIntents[label]??={submitKey:crypto.randomUUID(),attemptKey:crypto.randomUUID(),controlKey:crypto.randomUUID()};const intent=state.performanceIntents[label];await c.save()
   if(!intent.quote){intent.quote=need(await send('POST','/mall4cloud_order/a/checkout/buy-now/quote',input));await c.save()}
   intent.trade=need(await send('POST','/mall4cloud_order/a/checkout/submit',{quoteId:intent.quote.quoteId},intent.submitKey));await c.save()
   intent.attempt=need(await send('POST',`/mall4cloud_payment/a/payment/groups/${intent.trade.paymentGroupId}/attempts`,{channel:'ALIPAY'},intent.attemptKey));await c.save()
   const control=need(await send('GET',`/mall4cloud_payment/a/payment/attempts/${intent.attempt.attemptId}/test-result`));if(control.mode!=='TEST')throw Error('Explicit TEST adapter required')
   if(control.status!=='SUCCEEDED'){intent.controlBody??={outcome:'SUCCEEDED',version:control.version};await c.save();need(await send('POST',`/mall4cloud_payment/a/payment/attempts/${intent.attempt.attemptId}/test-result`,intent.controlBody,intent.controlKey))}
   const attempt=need(await send('GET',`/mall4cloud_payment/a/payment/attempts/${intent.attempt.attemptId}`));let order
   for(let n=0;n<30;n++){order=need(await send('GET','/mall4cloud_order/p/myOrder/order_detail?orderId='+intent.trade.orders[0].orderId));if(order.status===2)break;await new Promise(r=>setTimeout(r,300))}
   const passed=attempt.status==='SUCCEEDED'&&order.status===2;intent.completed=passed;await c.save();report.trades.push({label,passed,ms:performance.now()-start,tradeId:intent.trade.tradeId,attemptId:attempt.attemptId});await save();if(!passed)throw Error('Original full transaction not confirmed')
  }
 }
 report.fullTransaction=metrics(report.trades,report.trades.reduce((s,x)=>s+x.ms,0)/1000);report.finalResources=await resources();if(report.status==='RUNNING')report.status='PASS'
}catch(e){report.status='FAIL';report.failure=e.message}
report.completedAt=new Date().toISOString();await save();console.log(JSON.stringify({status:report.status,steps:report.steps.length,trades:report.trades.length,stopReason:report.stopReason}));if(report.status==='FAIL')process.exitCode=1
