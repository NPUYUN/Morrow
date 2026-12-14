import { createContext } from './regression-context.mjs'
import fs from 'node:fs/promises'
import path from 'node:path'
const ctx=await createContext(process.env.MORROW_ENV_FILE),{state,need,request,save}=ctx
const get=async(a,p)=>need(await request(a,'GET',p)), suffix=state.runId.slice(0,8)
const once=async(k,a,p,b)=>state.intents[k]?.completed?state.intents[k].result:need(await ctx.write(k,a,'POST',p,b))
const checks=[]
function check(name,passed){checks.push({name,passed:!!passed});if(!passed)throw Error(name)}
const base='/mall4cloud_product/admin/spu'
if(!state.customProduct){
 const image=await ctx.upload('merchant','PRODUCT','custom-product')
 state.customProductInput={name:'整体回归商品-'+suffix,sellingPoint:'本轮隔离样本',categoryId:'9910000001103',shopCategoryId:'9910000001202',brandId:null,mainImgFileId:image.fileId,imageFileIds:[image.fileId],detail:'<p>独立回归环境合成商品。</p>',spuAttrValues:[],skuList:[{skuName:'标准规格',properties:'-',priceFee:10000,marketPriceFee:12000,initialStock:200,merchantCode:'REG-'+suffix,memberPrices:[]}],seq:1,supportsSevenDay:true};await save()
 const page=await get('merchant',base+'/page?pageNum=1&pageSize=100&name='+encodeURIComponent(state.customProductInput.name))
 state.customProduct=page.list.find(x=>x.name===state.customProductInput.name)??need(await request('merchant','POST',base,state.customProductInput));await save()
}
let product=await get('merchant',base+'?spuId='+state.customProduct.spuId)
if(['DRAFT','REJECTED'].includes(product.reviewStatus))product=need(await request('merchant','POST',`/mall4cloud_product/m/spu/${product.spuId}/submit-review`,{version:product.version}))
if(product.reviewStatus==='PENDING')product=await once('custom-product-approve','platform',`/mall4cloud_product/p/spu/${product.spuId}/review`,{decision:'APPROVE',reason:'隔离整体回归审核',version:product.version})
product=await get('merchant',base+'?spuId='+product.spuId)
if(product.saleStatus!=='ON_SALE')need(await request('merchant','PUT',base+'/prod_status',{spuId:product.spuId,status:1,version:product.version,reason:'本轮隔离回归上架'}))
state.customProduct=await get('merchant',base+'?spuId='+product.spuId);await save();check('Fresh product approved and published',state.customProduct.saleStatus==='ON_SALE')
state.shippingAddresses??={}
for(const actor of ['consumer','second']){
 if(!state.shippingAddresses[actor]){
  const input={consignee:'回归合成收件人',mobile:ctx.config[actor==='consumer'?'MORROW_DEMO_PHONE':'MORROW_TEST_PHONE'],provinceId:'61',cityId:'6101',areaId:'610116',province:'陕西省',city:'西安市',area:'长安区',addr:'独立回归地址-'+suffix,postCode:'710100',isDefault:1}
  state.shippingAddresses[actor]=need(await request(actor,'POST','/mall4cloud_user/user_addr',input));await save()
 }
}
if(!state.freight){const before=await get('merchant','/mall4cloud_multishop/m/freight-rule');state.freight={before,after:need(await request('merchant','PUT','/mall4cloud_multishop/m/freight-rule',{defaultFee:500,freeThresholdFee:15000,regions:[],version:before.version}))};await save()}
if(!state.pointsFunding){const points=await get('consumer','/mall4cloud_user/a/points/account');state.pointsFunding=await once('points-funding-initial','platform','/mall4cloud_user/p/points/adjustments',{userId:ctx.config.MORROW_DEMO_USER_ID,delta:10000,reason:'独立整体回归积分批次',expiresAt:new Date(Date.now()+365*86400000).toISOString(),version:points.version});await save()}
if(!state.balanceFunding){
 let security=await get('consumer','/mall4cloud_auth/a/security')
 if(!security.paymentPasswordSet){let sms
 const previous=state.sms?.consumer
 if(previous?.scene==='PAYMENT_PASSWORD'&&Date.now()-previous.at<240000){const sink=await(await fetch(`http://127.0.0.1:9101/ua/local-test/sms/${ctx.config.MORROW_DEMO_PHONE}/${previous.requestId}`)).json();sms={smsRequestId:previous.requestId,smsCode:sink.code}}
 else sms=await ctx.sms('consumer',ctx.config.MORROW_DEMO_PHONE,'PAYMENT_PASSWORD');need(await request('consumer','PUT','/mall4cloud_auth/a/payment-password',{...sms,newPassword:state.credentials.paymentPassword,version:security.paymentPasswordVersion}))}
 const balance=await get('consumer','/mall4cloud_payment/a/balance');state.balanceFunding=await once('balance-funding-initial','platform','/mall4cloud_payment/p/balance/test-credits',{userId:ctx.config.MORROW_DEMO_USER_ID,amountFee:1000000,reason:'隔离整体回归明确TEST充值',version:balance.version});await save()
}
check('Fresh points and TEST balance funded',!!state.pointsFunding&&!!state.balanceFunding)
if(!state.applicationInput){const image=await ctx.upload('second','SHOP_QUALIFICATION','application');state.applicationInput={shopName:'回归入驻店-'+suffix,contactName:'合成负责人',contactPhone:ctx.config.MORROW_TEST_PHONE,categoryIds:['9910000001103'],description:'独立整体回归入驻资料',businessAddress:'陕西省西安市长安区合成地址',qualificationFileIds:[image.fileId],version:0};await save()}
let app=await get('second','/mall4cloud_multishop/a/shop-application')
if(!app){app=need(await request('second','PUT','/mall4cloud_multishop/a/shop-application/draft',state.applicationInput));state.applicationDraft=app;await save()}
if(app.status==='DRAFT'){app=await once('applicationSubmit','second','/mall4cloud_multishop/a/shop-application/submit',{...state.applicationInput,version:app.version});state.applicationSubmitted=app;await save()}
if(app.status==='SUBMITTED'&&!state.applicationRejected){app=await once('application-review-reject-1','platform',`/mall4cloud_multishop/p/shop_applications/${app.applicationId}/review`,{decision:'REJECT',reason:'本轮合成资料补充后重提',version:app.version});state.applicationRejected=app;await save()}
if(app.status==='REJECTED'){app=await once('application-resubmit-1','second','/mall4cloud_multishop/a/shop-application/submit',{...state.applicationInput,description:'已补充经营说明的隔离样本',version:app.version});state.applicationResubmitted=app;await save()}
if(!state.intents['application-approve-1']){ctx.intent('application-approve-1',{decision:'APPROVE',reason:'本轮隔离回归审核通过',version:app.version});await save()}
check('Fresh application rejected and resubmitted',app.status==='SUBMITTED'||app.status==='APPROVED')
await fs.writeFile(path.join(ctx.runtime,'business-provision.json'),JSON.stringify({phase:'provision',checks,at:new Date().toISOString()},null,2));console.log('Provision passed',checks.length)
