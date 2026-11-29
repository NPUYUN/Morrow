"""Offline checks for reference integrity, operation coverage and JSON examples."""
import json,re,sys
from pathlib import Path
from collections import Counter
from jsonschema import Draft202012Validator,FormatChecker
ROOT=Path(__file__).resolve().parents[3]
OUT=ROOT/'docs/api'
def run():
    spec=json.loads((OUT/'openapi-v1.json').read_text(encoding='utf-8'))
    inventory=json.loads((OUT/'interface-inventory-v1.json').read_text(encoding='utf-8'))['operations']
    errors=json.loads((OUT/'error-codes-v1.json').read_text(encoding='utf-8'))
    source_inventory=json.loads((OUT/'upstream-controller-inventory.json').read_text(encoding='utf-8'))['operations']
    issues=[];checks=0
    def fail(path,msg):issues.append(path+': '+msg)
    # A field-specific description must not mutate the shared COUNT schema.
    schemas=spec['components']['schemas']
    stock_description=schemas['SkuWrite']['properties']['initialStock']['description']
    if '已有SKU更新必须0' not in stock_description:fail('SkuWrite.initialStock','missing update stock rule')
    for name,model in schemas.items():
        for field,definition in model.get('properties',{}).items():
            if field!='initialStock' and definition.get('description')==stock_description:
                fail(name+'.'+field,'initialStock description leaked through a shared schema')
    sources=list(dict.fromkeys(row['source'] for row in source_inventory))
    if sources!=sorted(sources):fail('source ordering','must use normalized, case-sensitive source strings on all operating systems')
    def validate(schema,example,path):
        nonlocal checks
        root={**schema,'components':spec['components']}
        try:
            Draft202012Validator.check_schema(root)
            validator=Draft202012Validator(root,format_checker=FormatChecker())
            for err in validator.iter_errors(example):fail(path+'.'+'.'.join(map(str,err.path)),err.message)
        except Exception as ex:fail(path,str(ex))
        checks+=1
    def walk(node,path=''):
        if isinstance(node,dict):
            if '$ref' in node:
                target=node['$ref']
                if not target.startswith('#/'):fail(path,'external/unresolved ref '+target)
                else:
                    value=spec
                    try:
                        for key in target[2:].split('/'):value=value[key.replace('~1','/').replace('~0','~')]
                    except KeyError:fail(path,'missing ref '+target)
            for k,v in node.items():walk(v,path+'/'+k)
        elif isinstance(node,list):
            for i,v in enumerate(node):walk(v,path+'/'+str(i))
    walk(spec)
    ids=[];routes=[];response_examples=0
    for path,methods in spec['paths'].items():
        for method,op in methods.items():
            id=op['operationId'];ids.append(id);routes.append((method.upper(),path))
            if not op.get('x-roles') or not op.get('x-priority'):fail(id,'missing role/priority')
            if not op.get('x-source-status'):fail(id,'missing source classification')
            if op.get('x-permission') is None and any(r in ['MERCHANT','PLATFORM'] for r in op['x-roles']) and id not in ['AUTH-002','AUTH-010','FILE-001','FILE-002','FILE-003','FILE-004','ADM-CAT-06','M-CAT-07','ADM-ATTR-06','ADM-BRAND-07','ADM-MENU-06']:
                fail(id,'management route lacks a permission')
            params=op.get('parameters',[])
            if Counter(p['name'] for p in params if p['in']=='path')!=Counter(re.findall(r'{([^}]+)}',path)):fail(id,'path placeholders mismatch')
            if len([(p['name'],p['in']) for p in params])!=len(set((p['name'],p['in']) for p in params)):fail(id,'duplicate parameter')
            for p in params:
                if p['in']=='path' and not p.get('required'):fail(id,'optional path param')
                if 'examples' in p['schema']:validate(p['schema'],p['schema']['examples'][0],id+' parameter '+p['name'])
            for c in op['x-error-codes']:
                if c not in errors:fail(id,'unregistered error '+c)
            if 'requestBody' in op:
                media=op['requestBody']['content']['application/json']
                validate(media['schema'],media['example'],id+' request')
            for status,res in op['responses'].items():
                media=res['content']['application/json']
                validate(media['schema'],media['example'],id+' response '+status);response_examples+=1
            if op['x-roles']==['PUBLIC'] and op['security']!=[]:fail(id,'public auth mismatch')
            if 'INTERNAL' in op['x-roles'] and op['security']!=[{'ServiceSignature':[]}]:fail(id,'internal auth mismatch')
    if len(set(ids))!=len(ids):fail('operationId','duplicate')
    if set(ids)!=set(o['id'] for o in inventory):fail('inventory','operation coverage mismatch')
    if len(set(routes))!=len(routes):fail('routes','duplicate method/path')
    collection=json.loads((OUT/'postman-v1.json').read_text(encoding='utf-8'))
    if len(collection['item'])!=len(ids):fail('Postman','coverage mismatch')
    if any(v['value'] for v in collection['variable'] if v['key']!='baseUrl'):fail('Postman','nonempty credential')
    for op in inventory:
        for src in op['sourceEvidence']:
            source=ROOT/src['source']
            if not source.is_file():fail(op['id'],'missing source file')
            elif src['line']>len(source.read_text(encoding='utf-8').splitlines()):fail(op['id'],'invalid source line')
    # Generated guide must expose every operation and schema referenced by the spec.
    guide=(OUT/'全量接口清单-v1.md').read_text(encoding='utf-8')
    for id in ids:
        if '## '+id+' ' not in guide:fail(id,'missing human-readable section')
    checklist=(OUT/'后端接口实施清单-v1.md').read_text(encoding='utf-8')
    checklist_ids=re.findall(r'^\| ([A-Z]+(?:-[A-Z]+)*-\d+) \|',checklist,re.M)
    if Counter(checklist_ids)!=Counter(ids):fail('checklist','missing/stale/duplicate operation rows')
    dictionary=(OUT/'数据模型字典-v1.md').read_text(encoding='utf-8')
    for name in spec['components']['schemas']:
        if not name.startswith('Page') and '## '+name+'\n' not in dictionary:fail(name,'missing dictionary entry')
    migration=(OUT/'前端接口迁移-v1.md').read_text(encoding='utf-8')
    portal=(ROOT/'frontend/morrow-web/src/portal/schema.ts').read_text(encoding='utf-8')
    for side,next_side,heading,end_heading in [('merchantResources','platformResources','## 商家 14 个模块','## 平台 21 个模块'),('platformResources',None,'## 平台 21 个模块','## 字段转换与兼容')]:
        source=portal.split('export const '+side)[1]
        if next_side:source=source.split('export const '+next_side)[0]
        keys=re.findall(r"list\(\s*'([^']+)'",source)
        rows=migration.split(heading)[1].split(end_heading)[0]
        mapped=[key for key in re.findall(r'^\| ([a-z][a-z-]*) \|',rows,re.M) if key!='key']
        if Counter(keys)!=Counter(mapped):fail(side,'prototype module/migration mismatch '+str(set(keys)^set(mapped)))
    # Boundary probes validate the contract itself, not a running backend.
    def accepts(name,data):
        root={'$ref':'#/components/schemas/'+name,'components':spec['components']}
        return Draft202012Validator(root,format_checker=FormatChecker()).is_valid(data)
    probes=[
        ('SubmitInput',{},False),('SubmitInput',{'quoteId':'Q_8001'},True),
        ('SubmitInput',{'quoteId':'Q_8001','userId':'1001'},False),
        ('SubmitInput',{'quoteId':8001},False),
        ('CartChange',{'spuId':'4001','skuId':'5001','count':0},False),
        ('CartChange',{'spuId':'4001','skuId':'5001','count':1.5},False),
        ('CartChange',{'spuId':'4001','skuId':'5001','count':1},True),
        ('PaymentAttemptInput',{'channel':'BALANCE'},False),
        ('PaymentAttemptInput',{'channel':'BALANCE','paymentPassword':'Example#123'},True),
        ('PaymentAttemptInput',{'channel':'ALIPAY','paymentPassword':'Example#123'},False),
        ('PaymentAttemptInput',{'channel':'ALIPAY'},True),
        ('Invoice',{'type':'NONE'},True),('Invoice',{'type':'NONE','title':'X'},False),
        ('Invoice',{'type':'VAT','title':'X'},False),
        ('Invoice',{'type':'ORDINARY','title':'示例','taxNumber':'EXAMPLE123456789'},True),
        ('QuoteInput',{'cartItemIds':['6001'],'addressId':'7001','couponId':'1001','platformCouponId':'1002'},False),
        ('QuoteInput',{'cartItemIds':['6001'],'addressId':'7001','points':-1},False),
        ('QuoteInput',{'cartItemIds':[],'addressId':'7001'},False),
        ('ReadMessages',{'all':True,'ids':['1001']},False),
        ('ReadMessages',{'all':False,'ids':[]},False),
        ('ReadMessages',{'all':True,'ids':[]},True),
        ('VersionInput',{'version':0},False),('VersionInput',{'version':1},True)]
    for i,(name,data,expected) in enumerate(probes):
        if accepts(name,data)!=expected:fail('boundary '+str(i),name+' acceptance mismatch')
    # Example totals must communicate actual arithmetic, not just compatible types.
    for path,methods in spec['paths'].items():
        for op in methods.values():
            data=op['responses']['200']['content']['application/json']['example']['data']
            if op['operationId'] in ['TRD-001','TRD-004']:
                if data['goodsFee']-data['discountFee']-data['pointsFee']+data['freightFee']!=data['payableFee']:fail(op['operationId'],'example fee arithmetic')
                for field in ['goodsFee','discountFee','pointsFee','freightFee','payableFee']:
                    if sum(s[field] for s in data['shops'])!=data[field]:fail(op['operationId'],'example shop total '+field)
    if issues:
        print('\n'.join(issues[:60]));print('FAIL',len(issues),'issues');return 1
    report={'operationCount':len(ids),'schemaCount':len(spec['components']['schemas']),'validatedExamples':checks,'responseExamples':response_examples,'boundaryProbes':len(probes),'mappedManagementModules':35,'sourceMatched':sum(bool(o['sourceEvidence']) for o in inventory),'newRoutes':sum(not o['sourceEvidence'] for o in inventory),'checks':['local refs','unique paths/operationIds','path parameters','role/auth/permissions','registered errors','schema description isolation','JSON Schema 2020-12 request/response/parameter examples','Postman coverage/empty credentials','source file/line existence','human-readable operation/schema/checklist coverage','35 prototype management module mappings','positive/negative schema boundary probes','quote example fee arithmetic'],'result':'PASS','runtimeBackendTested':False}
    (OUT/'contract-validation-v1.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False,indent=2));return 0
if __name__=='__main__':sys.exit(run())
