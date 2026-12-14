import{createContext}from'./regression-context.mjs';import crypto from'node:crypto';import fs from'node:fs/promises';import path from'node:path'
const c=await createContext(process.env.MORROW_ENV_FILE),{state,request,need,save}=c;state.regression??={};const checks=[],base='/mall4cloud_multishop/m/shop_user',suffix=state.runId.slice(0,8)
const get=async(a,p)=>need(await request(a,'GET',p))
async function check(id,name,passed,detail={}){checks.push({id,name,passed:!!passed,detail});await fs.writeFile(path.join(c.runtime,'regression-staff.json'),JSON.stringify({checks,at:new Date().toISOString()},null,2));if(!passed)throw Error(name)}
if(!state.regression.staff){let list=await get('merchant',base+'/page?pageNum=1&pageSize=100&nickName='+encodeURIComponent('回归员工-'+suffix));let row=list.list.find(x=>x.nickName==='回归员工-'+suffix);if(!row){need(await request('merchant','POST',base,{nickName:'回归员工-'+suffix,code:'REG-'+suffix,phoneNum:'19900000021',roleIds:['39002'],status:1}));row=(await get('merchant',base+'/page?pageNum=1&pageSize=100&nickName='+encodeURIComponent('回归员工-'+suffix))).list.find(x=>x.nickName==='回归员工-'+suffix)}state.regression.staff=row;await save()}
let staff=await get('merchant',base+'?shopUserId='+state.regression.staff.shopUserId)
await check('R01','Merchant employee created in owning tenant',staff.shopId===c.config.MORROW_DEMO_SHOP_ID)
const duplicate=await request('merchant','POST',base,{nickName:'冲突工号应拒绝',code:staff.code,phoneNum:'19900000022',roleIds:['39002'],status:1});await check('R02','Duplicate employee code rejected',duplicate.status===409&&duplicate.body.code!=='00000',{code:duplicate.body.code})
const foreign=await request('secondShop','GET',base+'?shopUserId='+staff.shopUserId);await check('R03','Cross-tenant employee lookup denied',foreign.status===404)
const accountBase='/mall4cloud_multishop/shop_user/account';state.credentials.staffPassword??='Staff7_'+crypto.randomBytes(4).toString('hex');state.regression.staffUsername??='rgs_'+suffix;await save()
if(!staff.hasAccount){need(await request('merchant','POST',accountBase,{shopUserId:staff.shopUserId,userName:state.regression.staffUsername,password:state.credentials.staffPassword,status:1,version:staff.version}));staff=await get('merchant',base+'?shopUserId='+staff.shopUserId)}
if(staff.status!==0){
 const login=need(await request('','POST','/mall4cloud_auth/ua/login',{principal:state.regression.staffUsername,credentials:state.credentials.staffPassword,sysType:1}))
 const before=await fetch('http://127.0.0.1:8000/mall4cloud_rbac/session',{headers:{Authorization:login.accessToken}});await check('R04','Scoped employee can authenticate and read own grants',before.status===200)
 need(await request('merchant','PUT',base,{shopUserId:staff.shopUserId,nickName:staff.nickName,code:staff.code,phoneNum:staff.phoneNum,roleIds:['39002'],status:0,version:staff.version}))
 const expired=await fetch('http://127.0.0.1:8000/mall4cloud_rbac/session',{headers:{Authorization:login.accessToken}});await check('R05','Employee disable revokes original session',expired.status===401)
 const stale=await request('merchant','PUT',base,{shopUserId:staff.shopUserId,nickName:staff.nickName,code:staff.code,phoneNum:staff.phoneNum,roleIds:['39002'],status:1,version:staff.version});await check('R06','Stale employee update cannot reactivate account',stale.status===409&&stale.body.code==='VERSION_CONFLICT')
}
const current=await get('merchant',base+'?shopUserId='+staff.shopUserId);await check('R07','Final employee remains disabled',current.status===0)
const audit=await get('merchant','/mall4cloud_multishop/m/audit-logs/page?pageNum=1&pageSize=100');await check('R08','Employee audit projection includes actual mutation',audit.list.some(x=>x.resourceId===staff.shopUserId&&x.sysType===1))
console.log(JSON.stringify({phase:'staff',passed:checks.length}))
