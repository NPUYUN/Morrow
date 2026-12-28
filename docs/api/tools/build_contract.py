"""Generate deterministic OpenAPI, field reference, operation checklist and Postman collection."""
import hashlib,json,re,sys,subprocess,os,tempfile
from datetime import datetime,timezone
from collections import Counter,defaultdict
from pathlib import Path
from copy import deepcopy
from contract_operations import OPS,S,ref,ID,KEY,TIME,VER,arr,obj,num,st
from contract_errors import ERRORS
from contract_models import RESPONSE_SCENARIOS,REFUND_ID
from source_inventory import scan
ROOT=Path(__file__).resolve().parents[3]
OUT=ROOT/'docs/api'
BT=chr(96)
def write_stable(path,content):
    data=content.encode('utf-8')
    if path.exists() and path.read_bytes()==data:return
    temporary=None
    try:
        with tempfile.NamedTemporaryFile(dir=path.parent,prefix='.'+path.name+'.',suffix='.tmp',delete=False) as stream:
            temporary=Path(stream.name)
            stream.write(data)
        os.replace(temporary,path)
    finally:
        if temporary is not None:temporary.unlink(missing_ok=True)
def code(s):return BT+str(s)+BT
def schema(v):
    if v is None:return {'type':'null'}
    if isinstance(v,str):return ref(v)
    if isinstance(v,tuple):
        _,name=v;n='Page'+name
        if n not in S:
            obj(n,{'list':arr(ref(name),'本页记录'),'total':num('匹配总数',1),'pages':num('ceil(total/pageSize)，空列表为0',1),'pageNum':num('请求页码',1,lo=1,hi=500),'pageSize':num('实际每页数量，与请求一致',20,lo=1,hi=100)})
        return ref(n)
    return deepcopy(v)
EX_IDS={'userId':'1001','employeeId':'1101','shopUserId':'1101','sysUserId':'1201','shopId':'2001','categoryId':'3001','shopCategoryId':'3101','brandId':'3201','spuId':'4001','skuId':'5001','cartItemId':'6001','shopCartItemId':'6001','addrId':'7001','addressId':'7001','orderId':'9001','orderItemId':'9101','aftersaleId':'9201','refundId':'9301','fileId':'9401'}
EX_VALUES={'availablePoints':1280,'activityStock':100,'soldCount':0,'reservedCount':0,'resellableQuantity':1,'amountFee':28600,'refundedPoints':100,'reversedRewardPoints':278,'quoteId':'Q_8001','paymentGroupId':'PG_9001','attemptId':'PA_9001','tradeId':'8901','actualStock':12,'reservedStock':2,'availableStock':10,'stock':10,'count':1,'quantity':1,'totalNum':1,'goodsFee':29900,'discountFee':2000,'shopCouponFee':2000,'platformCouponFee':0,'pointsFee':100,'freightFee':800,'payableFee':28600,'actualTotal':28600,'total':29900,'itemTotalFee':29900,'spuTotalAmount':29900,'unitPriceFee':29900,'price':29900,'priceFee':29900,'marketPriceFee':39900,'paidGoodsFee':27800,'payableGoodsFee':27800,'refundedFee':0,'refundableFee':27800,'refundedQuantity':0,'refundableQuantity':1,'refundGoodsFee':27800,'refundFreightFee':800,'refundTotalFee':28600,'thresholdFee':19900,'balanceFee':50000,'reservedFee':0,'rewardPoints':3,'pointsUsed':100,'reviewDeadline':'2026-12-01T02:00:00Z','startsAt':'2026-11-29T01:00:00Z','endsAt':'2026-12-29T02:00:00Z','expiresAt':'2026-12-29T02:00:00Z','serverTime':'2026-11-29T02:00:00Z'}
def sample(s,seen=(),field=''):
    if '$ref' in s:
        n=s['$ref'].split('/')[-1]
        value=sample(S[n],seen+(n,),field)
        if n in ['Quote','QuoteRecovery'] and isinstance(value,dict) and 'expiresAt' in value:value['expiresAt']='2026-11-29T02:05:00Z'
        if n in ['PaymentGroup','PaymentAttempt','TradeCreated'] and isinstance(value,dict):value['expiresAt']='2026-11-29T02:30:00Z'
        if n=='Allocation':value['rewardPoints']=278
        if n=='QuoteRecovery':value['trade']=None
        if n=='Quote':value['replacementOf']=None
        if n=='ProductAdmin':
            for sku in value['editable']['skuList']:sku.update(skuId='5001',initialStock=0)
        if n=='InventoryLedger':value.update(kind='REPLENISH',actualDelta=10,reservedDelta=0,actualAfter=22,reservedAfter=2)
        if n=='PointsEntry':value.update(type='SIGN_IN',delta=3,balanceAfter=1283)
        if n=='SignResult':value['account'].update(signedToday=True,availablePoints=1283,ledgerBalance=1283)
        return value
    if (field.endswith('UnavailableReason') or field in ['failureReason','rejectionReason','cancelRefundStatus','cancelTime','finallyTime','deliveryTime','payTime','birthday','readAt']) and 'anyOf' in s:return None
    if 'anyOf' in s:return sample(s['anyOf'][0],seen,field)
    if 'const' in s:return s['const']
    t=s.get('type')
    if t=='object':
        if not s.get('properties'):
            return s.get('examples',[{}])[0]
        return {k:sample(v,seen,k) for k,v in s['properties'].items() if k in s.get('required',s['properties'])}
    if t=='array':
        if field in ['fieldErrors','relatedIds','categories','children','evidence','evidenceFileIds','imageFileIds','images','menuIds','menuPermissionIds','eligibleSpuIds','qualificationFileIds','roleIds']:
            size=s.get('minItems',0)
        else:size=max(1,s.get('minItems',0))
        item=s['items']
        if '$ref' in item and item['$ref'].split('/')[-1] in seen:size=s.get('minItems',0)
        if field=='channels':
            result=[]
            for c in ['ALIPAY','WECHAT','PAYPAL','BALANCE']:
                v=sample(item,seen);v.update(code=c,requiresPaymentPassword=c=='BALANCE');result.append(v)
            return result
        value=[sample(item,seen) for _ in range(min(size,s.get('maxItems',size)))]
        if field=='cartItemIds':return ['6001']
        return value
    if field in EX_IDS and t=='string':return EX_IDS[field]
    if field in EX_VALUES and (t in ['string','integer','number']):return EX_VALUES[field]
    if 'examples' in s:return deepcopy(s['examples'][0])
    if 'enum' in s:return s['enum'][0]
    if t=='null':return None
    if t=='boolean':return False
    if t in ['integer','number']:return s.get('minimum',0)
    if t=='string':return 'example'
    raise ValueError(('No example',s))
def desc(s):
    if '$ref' in s:return s['$ref'].split('/')[-1]
    if 'anyOf' in s:return desc(s['anyOf'][0])+' / null'
    t=s.get('type','object')
    if t=='array':return desc(s['items'])+'[]'
    if t=='object' and isinstance(s.get('additionalProperties'),dict):return 'map<string, '+desc(s['additionalProperties'])+'>'
    if 'enum' in s:return t+' '+','.join(str(v) for v in s['enum'])
    return t+(' ('+s['format']+')' if 'format' in s else '')
def constraints(s):
    pairs=[(k,s[k]) for k in ['minimum','maximum','minLength','maxLength','minItems','maxItems','minProperties','maxProperties','uniqueItems','propertyNames','pattern','const','default','deprecated','writeOnly'] if k in s]
    return '; '.join(k+'='+str(v) for k,v in pairs)
def get_source(op,inventory):
    def matches(template, concrete):
        left,right=template.strip('/').split('/'),concrete.strip('/').split('/')
        if len(left)!=len(right):return False
        for source,target in zip(left,right):
            if source==target:continue
            if source.startswith('{') and source.endswith('}'):
                constraint=source[1:-1].partition(':')[2]
                if target.startswith('{') and target.endswith('}'):continue
                if constraint:
                    try:
                        if not re.fullmatch(constraint,target):return False
                    except re.error:return False
                elif not target:return False
            else:return False
        return True
    return [r for r in inventory if r['method']==op['method'] and matches(r['path'],op['path'])]

def source_fingerprint(root):
    """Hash normalized backend Java contents and repo-relative paths, independent of Git and OS."""
    digest=hashlib.sha256();files=sorted((root/'backend').rglob('*.java'),key=lambda p:p.relative_to(root).as_posix())
    for path in files:
        relative=path.relative_to(root).as_posix().encode('utf-8')
        content=path.read_bytes().replace(b'\r\n',b'\n').replace(b'\r',b'\n')
        digest.update(len(relative).to_bytes(8,'big'));digest.update(relative)
        digest.update(len(content).to_bytes(8,'big'));digest.update(content)
    return digest.hexdigest(),len(files)

def response_scenarios(op,data,all_schemas):
    names=set()
    def find(schema,seen=()):
        if isinstance(schema,str):schema={'$ref':'#/components/schemas/'+schema}
        if isinstance(schema,tuple):schema={'$ref':'#/components/schemas/Page'+schema[1]}
        if not isinstance(schema,dict):return
        ref0=schema.get('$ref')
        if ref0 and ref0.startswith('#/components/schemas/'):
            name=ref0.rsplit('/',1)[-1]
            if name not in seen:
                names.add(name);find(all_schemas.get(name,{}),seen+(name,))
        for key in ['properties','items','allOf','anyOf','oneOf']:
            node=schema.get(key)
            if isinstance(node,dict):
                for value in node.values():find(value,seen)
            elif isinstance(node,list):
                for value in node:find(value,seen)
            else:find(node,seen)
    find(op['response'])
    variants={}
    for name,scenario in RESPONSE_SCENARIOS.items():
        if not names.intersection(scenario['models']):continue
        if scenario.get('roles') and not set(scenario['roles']).intersection(op['roles']):continue
        if scenario.get('operations') and op['id'] not in scenario['operations']:continue
        value=deepcopy(data)
        def visit(node,predicate,mutate):
            if isinstance(node,dict):
                if predicate(node):mutate(node)
                for child in list(node.values()):visit(child,predicate,mutate)
            elif isinstance(node,list):
                for child in node:visit(child,predicate,mutate)
        if name=='unknownSettlement':
            def mutate_order(order):
                order.update(deepcopy(scenario['fields']))
                for item in order.get('orderItems',[]):item.update(deepcopy(scenario['itemFields']))
            visit(value,lambda node:'orderItems' in node and 'actualTotal' in node,mutate_order)
        elif name=='noShipment':
            visit(value,lambda node:'carrierCode' in node and 'events' in node and 'updatedAt' in node,
                  lambda logistics:logistics.update(deepcopy(scenario['fields'])))
        elif name=='unknownDeadline':
            visit(value,lambda node:'deadline' in node and 'refundableFreightFee' in node,
                  lambda eligibility:eligibility.update(deepcopy(scenario['fields'])))
        elif name=='merchantShipAction':
            visit(value,lambda node:'orderItems' in node and 'availableActions' in node,
                  lambda order:order.update(deepcopy(scenario['fields'])))
        variants[name]={'summary':scenario['summary'],'value':value}
    return variants
CURRENT_IDS={'AUTH-001','AUTH-002','CAT-001','CAT-002','CAT-003','CAT-004','CAT-005','CART-001','CART-002','CART-003','CART-004','ADDR-001','TRD-001','TRD-002','PAY-001','PAY-002','PAY-003','ORD-001','ORD-002','ORD-004','ORD-005'}
def build():
    inventory=scan(ROOT)
    backend_fingerprint,backend_java_file_count=source_fingerprint(ROOT)
    paths={};index=[];collection=[]
    for op in OPS:
        req=schema(op['request']) if op['request'] is not None else None
        res=schema(op['response'])
        parameters=deepcopy(op['parameters'])
        for key in re.findall(r'{([^}]+)}',op['path']):
            if key=='key':p=st('白名单配置键','site.name')
            elif key=='type':p={'type':'string','enum':['TERMS','PRIVACY','SHOP_RULES'],'description':'文档类型','examples':['TERMS']}
            elif key=='refundId':p=REFUND_ID
            elif key in ['quoteId','paymentGroupId','attemptId']:p=KEY
            else:p=ID
            parameters.insert(0,dict(name=key,**{'in':'path'},required=True,description=p['description'],schema=deepcopy(p)))
        if op['idempotency']:
            parameters.append(dict(name='Idempotency-Key',**{'in':'header'},required=True,description='16—128位随机业务幂等键；同用户/方法/路径/键只允许同一请求摘要，成功结果至少24小时可恢复。',schema=st('幂等键','0f5a52be-1414-4abe-9f3c-e2c232068001',lo=16,hi=128,pattern=r'^[A-Za-z0-9_-]+$')))
        if 'INTERNAL' in op['roles']:
            parameters.extend([dict(name=n,**{'in':'header'},required=True,description=d,schema=st(d,e,hi=128)) for n,d,e in [('X-Inside-Timestamp','UTC Unix秒，容差300秒','1795917600'),('X-Inside-Nonce','一次性nonce，300秒内不得重放','example-unique-nonce-1001')]])
        request_props=S.get(op['request'],{}).get('properties',{}) if isinstance(op['request'],str) else {}
        errors=sorted(set(['A00004','A00008','FORBIDDEN','NOT_FOUND','VALIDATION_FAILED','RATE_LIMITED','A00005','SERVICE_UNAVAILABLE']+op['errors']+(['VERSION_CONFLICT'] if op['method'] in ['PUT','PATCH','DELETE'] or 'version' in request_props else [])+(['IDEMPOTENCY_CONFLICT'] if op['idempotency'] else [])))
        success=dict(type='object',properties={'code':{'type':'string','const':'00000'},'data':res,'msg':{'type':'string','const':'ok'},'requestId':deepcopy(KEY),'serverTime':deepcopy(TIME)},required=['code','data','msg','requestId','serverTime'],additionalProperties=False)
        example={'code':'00000','data':sample(res),'msg':'ok','requestId':'REQ_demo_1001','serverTime':'2026-11-29T02:00:00Z'}
        if op['id']=='TRD-004':example['data']['replacementOf']='PG_9001'
        if isinstance(op['response'],tuple):
            example['data']['total']=1;example['data']['pages']=1
        variants=response_scenarios(op,example,S)
        success_examples={'success':{'summary':'正常成功响应','value':example},**variants}
        responses={'200':{'description':'成功；data字段按模型，不以空对象代替null','content':{'application/json':{'schema':success,'examples':success_examples}}}}
        for status in sorted({ERRORS[c]['httpStatus'] for c in errors}):
            code0=next(c for c in errors if ERRORS[c]['httpStatus']==status)
            detail=ERRORS[code0]
            er={'code':code0,'msg':detail['message'],'data':None,'requestId':'REQ_demo_error_1001','details':{'fieldErrors':[],'relatedIds':[],'retryable':detail['retryable'],'operationState':detail['operationState']}}
            status_codes=[c for c in errors if ERRORS[c]['httpStatus']==status]
            responses[str(status)]={'description':' / '.join(status_codes),'content':{'application/json':{'schema':{'allOf':[ref('ApiError'),{'properties':{'code':{'enum':status_codes}}}]},'example':er}}}
        src=get_source(op,inventory)
        source_state='REUSE_EXTEND' if src else 'NEW'
        note=op['note'] or '按请求/响应模型实现；校验身份、归属、字段和状态，成功后返回权威数据。'
        item={'operationId':op['id'],'summary':op['title'],'description':note,'tags':[op['tag']],'security':[] if op['roles']==['PUBLIC'] else ([{'ServiceSignature':[]}] if 'INTERNAL' in op['roles'] else [{'AccessToken':[]}]),'parameters':parameters,'responses':responses,'x-priority':op['priority'],'x-roles':op['roles'],'x-permission':op['permission'],'x-business-rules':op['rules'],'x-error-codes':errors,'x-backend-owner':'Morrow' ,'x-delivery-status':'PENDING_LOCAL_VERIFICATION','x-source-status':source_state,'x-source-evidence':src,'x-frontend-status':'ROUTE_USED_NEEDS_CONTRACT_VERIFICATION' if op['id'] in CURRENT_IDS else 'ADAPTER_OR_PAGE_ACTION_PENDING'}
        if req is not None:item['requestBody']={'required':True,'content':{'application/json':{'schema':req,'example':sample(req)}}}
        method=op['method'].lower()
        if method in paths.setdefault(op['path'],{}):raise ValueError('duplicate method/path '+str(op))
        paths[op['path']][method]=item
        index.append({**{k:op[k] for k in ['id','method','path','title','tag','priority','roles','rules','idempotency','permission']},'sourceStatus':source_state,'sourceEvidence':src,'requestSchema':req,'responseSchema':res,'frontendStatus':item['x-frontend-status'],'status':'PENDING_LOCAL_VERIFICATION','owner':'Morrow' })
        url=op['path'];query=[]
        for p in parameters:
            if p['in']=='path':url=url.replace('{'+p['name']+'}',str(sample(p['schema'],field=p['name'])))
            if p['in']=='query':query.append({'key':p['name'],'value':str(sample(p['schema'],field=p['name'])),'disabled':not p['required'],'description':p['description']})
        headers=[{'key':'locale','value':'zh_CN'}]
        if item['security']:headers.append({'key':'X-Inside-Signature' if 'INTERNAL' in op['roles'] else 'Authorization','value':'{{insideSignature}}' if 'INTERNAL' in op['roles'] else '{{accessToken}}'})
        for p in parameters:
            if p['in']=='header':headers.append({'key':p['name'],'value':str(sample(p['schema']))})
        request={'method':op['method'],'description':note,'header':headers,'url':{'raw':'{{baseUrl}}'+url,'host':['{{baseUrl}}'],'path':url.strip('/').split('/'),'query':query}}
        if req is not None:
            headers.append({'key':'Content-Type','value':'application/json'})
            request['body']={'mode':'raw','raw':json.dumps(sample(req),ensure_ascii=False,indent=2),'options':{'raw':{'language':'json'}}}
        collection.append({'name':op['id']+' '+op['title'],'request':request,'response':[]})
    spec={'openapi':'3.1.1','info':{'title':'鑫动商城前后端完整开发契约','version':'1.0.0','description':'2026-11-29冻结基准；已知响应修订与待双方确认项见响应差异修订记录。接口验证状态见本地完整软件接口执行清单；路由映射不代表字段/规则已实现。','contact':{'name':'Morrow 全量接管'}},'jsonSchemaDialect':'https://json-schema.org/draft/2020-12/schema','servers':[{'url':'/api','description':'PC同源网关；实际网关服务前缀保留。'}],'tags':[{'name':t} for t in dict.fromkeys(o['tag'] for o in OPS)],'paths':paths,'components':{'securitySchemes':{'AccessToken':{'type':'apiKey','in':'header','name':'Authorization','description':'上游原始accessToken；不加Bearer。sysType/tenantId来自Token。'},'ServiceSignature':{'type':'apiKey','in':'header','name':'X-Inside-Signature','description':'内部HMAC-SHA256；同时要求Timestamp/Nonce；公网网关必须拒绝inside路由。'}},'schemas':S},'x-source-backend-fingerprint':backend_fingerprint,'x-rules-document':'../decisions/业务规则确认.md'}
    S['ApiError']['properties']['code']['enum']=sorted(ERRORS)
    for name,data in [('openapi-v1.json',spec),('interface-inventory-v1.json',{'version':'1.0.0','operations':index}),('upstream-controller-inventory.json',{'note':'静态Spring注解扫描；外部路径为服务前缀+Controller路径，不包含Feign，不证明运行/网关别名。','backendFingerprint':backend_fingerprint,'operations':inventory}),('error-codes-v1.json',ERRORS)]:
        write_stable(OUT/name,json.dumps(data,ensure_ascii=False,indent=2)+'\n')
    col={'info':{'name':'Morrow API contract v1.0','schema':'https://schema.getpostman.com/json/collection/v2.1.0/collection.json','description':'仅请求模板，默认Token为空；需要先准备测试种子数据。不要对生产批量运行写操作。'},'variable':[{'key':'baseUrl','value':'http://127.0.0.1:5173/api'},{'key':'accessToken','value':''},{'key':'insideSignature','value':''}],'item':collection}
    write_stable(OUT/'postman-v1.json',json.dumps(col,ensure_ascii=False,indent=2)+'\n')
    # One concise operation section plus complete linked schema tables, all generated together.
    md=['# 全量接口清单 v1.0','','2026-12-11，由 Morrow 全量接管实现。具体实现和运行证据见本地完整软件接口执行清单。','',f'共 {len(OPS)} 个方法/路径；{sum(bool(o["x-source-evidence"]) for path in paths.values() for o in path.values())} 个复用现有Controller路径，其余新增。共享路径按身份/租户隔离，不重复创建商家/平台同义接口。','','[实施说明](接口开发总约定-v1.md) · [字段字典](数据模型字典-v1.md) · [OpenAPI](openapi-v1.json) · [Postman](postman-v1.json) · [页面迁移](前端接口迁移-v1.md) · [验收场景](接口验收场景-v1.md)','','## 总表','','| 编号 | 优先级 | 身份 | 方法与路径 | 用途 | 源码 |','| --- | --- | --- | --- | --- | --- |']
    for o in OPS:
        src=get_source(o,inventory);md.append('| '+ ' | '.join([o['id'],o['priority'],','.join(o['roles']),code(o['method']+' '+o['path']),o['title'],'复用/补齐' if src else '新增'])+' |')
    for o in OPS:
        item=paths[o['path']][o['method'].lower()]
        md+=['',f'## {o["id"]} {o["title"]}','',code(o['method']+' '+o['path']),'',f'优先级 {o["priority"]}；身份 {",".join(o["roles"])}；权限 {o["permission"] or "登录归属/公开读取"}；幂等键'+('必须。' if o['idempotency'] else '无必填，规则见说明。'),'',item['description'],'']
        if item['parameters']:
            md+=['| 参数 | 位置 | 必填 | 类型/约束 | 含义 |','| --- | --- | --- | --- | --- |']
            for p in item['parameters']:md.append('| '+' | '.join([code(p['name']),p['in'],'是' if p['required'] else '否',desc(p['schema'])+'; '+constraints(p['schema']),p['description'].replace('|','/')])+' |')
        if 'requestBody' in item:
            rs=item['requestBody']['content']['application/json']['schema'];md+=['','请求体：'+code(desc(rs))+'；逐字段必填/限制见字段字典。','',BT*3+'json',json.dumps(item['requestBody']['content']['application/json']['example'],ensure_ascii=False,indent=2),BT*3]
        else:md+=['','无请求体。']
        md+=['','成功 '+code('200')+'，'+code('data')+'：'+code(desc(item['responses']['200']['content']['application/json']['schema']['properties']['data']))+'。','错误码：'+', '.join(code(c) for c in item['x-error-codes'])+'。','关联规则：'+(', '.join(o['rules']) or '通用约定')+'。']
        for src in get_source(o,inventory):md+=['源码证据：'+f'[{src["handler"]}](../../{src["source"]}#L{src["line"]})（仅路径存在，字段/规则待补齐）。']
    write_stable(OUT/'全量接口清单-v1.md','\n'.join(md)+'\n')
    md=['# 数据模型字典 v1.0','','[接口总表](全量接口清单-v1.md) · [OpenAPI及各接口完整成功示例](openapi-v1.json)','','字段表是模型定义；required=否表示可以省略，类型含null表示允许显式null。金额字段均为整数分，ID均为字符串。所有模型禁止未定义写字段；读响应按契约交付，扩字段须同步更新本文件与OpenAPI。']
    for name,s in S.items():
        if name.startswith('Page'):continue
        md+=['',f'## {name}','',s.get('description',''),'','| 字段 | 必填 | 类型 | 约束 | 含义 |','| --- | --- | --- | --- | --- |']
        for k,v in s.get('properties',{}).items():
            md.append('| '+' | '.join([code(k),'是' if k in s.get('required',[]) else '否',desc(v).replace('|','/'),constraints(v).replace('|','/'),v.get('description','见 '+desc(v)).replace('|','/')])+' |')
        md+=['','示例：','',BT*3+'json',json.dumps(sample(ref(name)),ensure_ascii=False,indent=2),BT*3]
    write_stable(OUT/'数据模型字典-v1.md','\n'.join(md)+'\n')
    # Editable delivery checklist separate from generated inventory.
    checklist=['# 后端接口实施清单 v1','','2026-11-29，@Zxt-NWPU。每项依次更新：待开发 → 已实现待自测 → 自测通过 → 前端联调通过。当前没有真实接口验收证据，统一以待验收起始。不要用Controller存在或原型测试替代联调证据。','','| 编号 | 范围 | 优先级 | 状态 | 实现提交/自测/联调证据 |','| --- | --- | --- | --- | --- |']
    for o in OPS:checklist.append(f'| {o["id"]} | {o["title"]} | {o["priority"]} | 待验收 | |')
    target=OUT/'后端接口实施清单-v1.md'
    if not target.exists():write_stable(target,'\n'.join(checklist)+'\n')
    else:
        current=target.read_text(encoding='utf-8')
        existing={line.split('|')[1].strip() for line in current.splitlines() if line.startswith('| ') and len(line.split('|'))>2}
        missing=[row for row in checklist[6:] if row.split('|')[1].strip() not in existing]
        if missing:write_stable(target,current.rstrip()+'\n'+'\n'.join(missing)+'\n')
    try:current_head=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True,stderr=subprocess.DEVNULL).strip()
    except (OSError,subprocess.CalledProcessError):current_head='UNAVAILABLE'
    run_report={'generatedAtUtc':datetime.now(timezone.utc).isoformat(timespec='seconds').replace('+00:00','Z'),'checkoutHead':current_head,'backendFingerprint':backend_fingerprint,'backendJavaFileCount':backend_java_file_count,'committedArtifact':False,'note':'本机运行信息；该文件由 .gitignore 排除，不属于契约生成产物。'}
    write_stable(OUT/'contract-generation-run.json',json.dumps(run_report,ensure_ascii=False,indent=2)+'\n')
    print('Generated',len(OPS),'operations,',len(S),'schemas;',len(inventory),'source mappings; backend SHA-256',backend_fingerprint)
    return spec
if __name__=='__main__':build()
