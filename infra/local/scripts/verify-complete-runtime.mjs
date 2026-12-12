import {createContext} from './complete-business-context.mjs'
import fs from 'node:fs/promises'
import path from 'node:path'
import {execFile} from 'node:child_process'
import {promisify} from 'node:util'
const ctx=await createContext(process.env.MORROW_ENV_FILE),checks=[]
function check(name,passed,detail={}){checks.push({name,passed:!!passed,detail});if(!passed)throw Error(name)}
const services={leaf:9100,rbac:9102,user:9105,multishop:9103,platform:9112,biz:9114,product:9104,search:9108,auth:9101,payment:9113,order:9106,gateway:8000}
const health=await Promise.all(Object.entries(services).map(async([service,port])=>{const response=await fetch('http://127.0.0.1:'+port+(service==='gateway'?'/actuator/health':'/feign/insider/health'),{headers:{[ctx.config.MORROW_FEIGN_KEY]:ctx.config.MORROW_FEIGN_SECRET},signal:AbortSignal.timeout(10000)}),body=await response.json();return {service,status:response.status,health:service==='gateway'?body.status:body.data?.status,code:body.code}}))
check('Twelve actual applications return healthy status',health.length===12&&health.every(v=>v.status===200&&v.health==='UP'),{services:health.map(v=>({service:v.service,status:v.health}))})
const sites=await Promise.all([5180,5181,5182].map(async port=>{const response=await fetch('http://127.0.0.1:'+port,{signal:AbortSignal.timeout(10000)});return {port,status:response.status,app:(await response.text()).includes('id="app"')}}))
check('Three production sites serve application entry',sites.every(v=>v.status===200&&v.app),{sites})
const orderId=ctx.state.final.received.orderId
if(!/^[1-9][0-9]{0,18}$/.test(orderId))throw Error('Invalid runtime proof order')
const order=ctx.need(await ctx.request('consumer','GET','/mall4cloud_order/p/myOrder/order_detail?orderId='+orderId))
const execute=promisify(execFile),container=(await execute('docker',['ps','--filter','label=com.docker.compose.project='+ctx.config.MORROW_COMPOSE_PROJECT,'--filter','label=com.docker.compose.service=mysql','--format','{{.ID}}'])).stdout.trim()
if(!/^[a-f0-9]{12,64}$/.test(container))throw Error('Expected dedicated MySQL')
const stored=(await execute('docker',['exec',container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "$1"','sh',"SELECT DATE_FORMAT(finally_time,'%Y-%m-%dT%H:%i:%sZ') FROM mall4cloud_order.`order` WHERE order_id="+orderId+';'])).stdout.trim()
check('Native Date projection agrees with stored UTC timestamp',Number.isFinite(Date.parse(stored))&&Date.parse(order.finallyTime)===Date.parse(stored),{orderId,storedUtc:stored,returnedUtc:order.finallyTime})
const report={phase:'runtime-final',checks,at:new Date().toISOString()};await fs.writeFile(path.join(ctx.runtime,'business-runtime-final.json'),JSON.stringify(report,null,2)+'\n');console.log(JSON.stringify(report,null,2))
