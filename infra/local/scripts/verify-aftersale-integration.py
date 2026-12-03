"""Explicit local TEST audit. Retains business records and original request keys for safe resume."""
import argparse, datetime, hashlib, hmac, json, os, pathlib, re, subprocess, sys, time, uuid
from urllib.request import Request, urlopen
from urllib.error import HTTPError

ROOT=pathlib.Path(__file__).resolve().parents[3]
RUNTIME=ROOT/'infra/local/.runtime'
sys.path.insert(0,str(ROOT/'docs/api/tools'))
from probe_http_contract import find_operation,validate_response

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-fixtures',action='store_true');parser.add_argument('--resume',action='store_true')
    parser.add_argument('--browser-ui',action='store_true')
    parser.add_argument('--verify-restored',action='store_true')
    args=parser.parse_args()
    if not args.run_fixtures and not args.verify_restored:parser.error('Explicit --run-fixtures required')
    config={}
    for path in [ROOT/'.env.example',ROOT/'.env']:
        for line in path.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key,value=line.split('=',1);config[key.strip()]=value.strip().strip('"').strip("'")
    state_path=RUNTIME/'aftersale-integration-state.json';report_path=RUNTIME/'aftersale-integration-report.json'
    if state_path.exists() and not args.resume and not args.verify_restored:parser.error('Existing audit retained; use --resume, never create another payment blindly')
    state=json.loads(state_path.read_text(encoding='utf-8')) if state_path.exists() else {'runId':'after_'+uuid.uuid4().hex[:8],'intents':{},'setup':False}
    if state.get('completed') and not args.verify_restored:parser.error('Completed audit retained; inspect its report instead of replaying a finished financial run')
    report={'result':'RUNNING','checks':[],'requests':[],'paymentMode':'TEST','realFunds':False,'auditRecordsRetained':True}
    if state.get('browserReports'):report['browser']=[{'name':name,**child} for name,child in state['browserReports'].items()]
    spec=json.loads((ROOT/'docs/api/openapi-v1.json').read_text(encoding='utf-8'));tokens=[]
    compose=['docker','compose','--env-file',str(ROOT/'.env'),'-f',str(ROOT/'infra/local/docker-compose.yml')]
    def save():state_path.write_text(json.dumps(state,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    def check(name,value):
        report['checks'].append({'name':name,'passed':bool(value)})
        if not value:raise RuntimeError(name)
    def sql(query):
        result=subprocess.run(compose+['exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw -N -B -uroot -e "$1"','sh',query],capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=35)
        if result.returncode:
            code=re.search(r'ERROR ([0-9]+) \(([0-9A-Z]+)\)',result.stderr)
            raise RuntimeError('SQL fixture/read failed '+('/'.join(code.groups()) if code else 'transport')+'; preserve journal')
        return result.stdout.strip()
    def call(method,path,body=None,token=None,key=None,expected=200,op=None,extra=None,raw=None,private_payment=False,expected_code='00000',allow_revoked=False):
        headers={'Content-Type':'application/json','locale':'zh_CN'}
        if token:headers['Authorization']=token
        if key:headers['Idempotency-Key']=key
        if extra:headers.update(extra)
        payload=raw if raw is not None else None if body is None else json.dumps(body,ensure_ascii=False,separators=(',',':')).encode()
        # Private adapter events never pass through the public gateway.
        base='http://127.0.0.1:9113' if private_payment else 'http://127.0.0.1:8000'
        request=Request(base+path,data=payload,headers=headers,method=method)
        try:response=urlopen(request,timeout=40)
        except HTTPError as error:response=error
        with response:status=response.status;envelope=json.load(response)
        report['requests'].append({'method':method,'path':path.split('?')[0],'httpStatus':status,'code':envelope.get('code')})
        if allow_revoked and path=='/mall4cloud_auth/login_out' and status==401 and envelope.get('code') in ['A00004','A00008']:
            check('fixture session already revoked',True);return None
        check(method+' '+path.split('?')[0]+' response',status==expected and (expected!=200 or envelope.get('code')==expected_code))
        if op:check(op+' strict schema',not validate_response(spec,find_operation(spec,op)[2],status,envelope))
        return envelope.get('data')
    def write(name,method,path,body,token,op=None):
        intent=state['intents'].setdefault(name,{'body':body,'key':state['runId']+'_'+name});save()
        return call(method,path,intent['body'],token,intent['key'],op=op)
    def browser(name,phase,identity,password,record_id,path=None,method='POST',**extra):
        capture=RUNTIME/(state['runId']+'-ui-'+name+'.json') if path else None
        completed=state.setdefault('browserCompleted',[])
        if name in completed:return
        if capture and capture.exists():
            saved=json.loads(capture.read_text(encoding='utf-8'))
            check(name+' retained browser path',saved['path']==path and saved['method']==method)
            if name not in state['intents']:
                state['intents'][name]={'body':saved['body'],'key':saved['key']};save()
            # Never submit again from a new browser context after a lost response.
            report.setdefault('browserResumed',[]).append(name)
            return
        env={**os.environ,'MORROW_MANAGEMENT_UI':json.dumps({'phase':phase,'username':identity,'password':password,'id':record_id,'path':path,'method':method,'capture':str(capture) if capture else None,**extra},ensure_ascii=False)}
        result=subprocess.run(['node',str(ROOT/'frontend/morrow-web/scripts/verify-management-browser.mjs')],env=env,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=120)
        if capture and capture.exists():
            saved=json.loads(capture.read_text(encoding='utf-8'))
            check(name+' browser captured intent',saved['path']==path and saved['method']==method)
            state['intents'][name]={'body':saved['body'],'key':saved['key']};save()
        try:child=json.loads(result.stdout.strip().splitlines()[-1])
        except (ValueError,IndexError):raise RuntimeError(name+' browser transport failed; retain original intent')
        report.setdefault('browser',[]).append({'name':name,**child})
        state.setdefault('browserReports',{})[name]=child;save()
        check(name+' real browser',result.returncode==0 and child.get('result')=='PASS')
        completed.append(name);save()
    def login(name,password,role):
        value=call('POST','/mall4cloud_auth/ua/login',{'principal':name,'credentials':password,'sysType':role})
        tokens.append(value['accessToken']);return value['accessToken']
    def poll(name,read,accept):
        deadline=time.monotonic()+75
        while True:
            value=read()
            if accept(value):check(name,True);return value
            if time.monotonic()>deadline:raise RuntimeError(name+' timeout; preserve original intent')
            time.sleep(1)
    sku=config['MORROW_DEMO_SKU_ID'];spu=config['MORROW_DEMO_SPU_ID'];shop=config['MORROW_DEMO_SHOP_ID']
    def inventory():return sql('SELECT actual_stock,stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id='+sku)
    def preservation():
        for label,query in state.get('preservationQueries',{}).items():
            check(label+' unchanged',hashlib.sha256(sql(query).encode()).hexdigest()==state['preservationHashes'][label])
    if args.verify_restored:
        report=json.loads(report_path.read_text(encoding='utf-8'))
        try:
            check('stored adapter remains disabled',config['MORROW_PAYMENT_ADAPTER']=='disabled')
            pids=json.loads((RUNTIME/'backend-pids.json').read_text(encoding='utf-8-sig'))
            check('twelve baseline local runtime profiles',len(pids)==12 and all(v['runtimeProfile']=='local' for v in pids.values()))
            buyer=login(config['MORROW_TEST_PHONE'],config['MORROW_TEST_PASSWORD'],0)
            if state.get('groupId'):
                group=call('GET','/mall4cloud_payment/a/payment/groups/'+state['groupId'],token=buyer)
                check('actual payment channels disabled',bool(group['channels']) and all(not c['enabled'] for c in group['channels']))
            if state.get('carrierPrevious') is not None:
                check('test carrier baseline restored',sql("SELECT COALESCE(MAX(enabled),-1) FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST'")==('0' if state['carrierPrevious']=='-1' else state['carrierPrevious']))
            if state.get('stockRestored'):check('final inventory counters preserved',inventory()==state['stockBefore'])
            preservation()
            report['baselineRestored']=True
        except Exception as error:
            report['result']='FAILED';report['restorationFailure']=type(error).__name__
        finally:
            for token in tokens:
                try:call('POST','/mall4cloud_auth/login_out',{},token,allow_revoked=True)
                except Exception:report['result']='FAILED';report['logoutFailed']=True
            report_path.write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        print(json.dumps({'result':report['result'],'assertions':len(report['checks']),'baselineRestored':report.get('baselineRestored',False)},ensure_ascii=False))
        return 0 if report['result']=='PASS' and report.get('baselineRestored') else 1
    try:
        check('synthetic local account',config['MORROW_TEST_PHONE'].startswith('199') and sku=='9910000000012')
        check('private callback signing configured',len(config.get('MORROW_INSIDE_EVENTS_SECRET',''))>=32)
        if not state['setup']:
            original_ids=sql('SELECT order_id FROM mall4cloud_order.`order` ORDER BY order_id').splitlines()
            queries={'originalAddresses':'SELECT * FROM mall4cloud_user.user_addr ORDER BY addr_id'}
            if original_ids:
                check('original order ids numeric',all(re.fullmatch(r'[0-9]+',value) for value in original_ids))
                queries['originalOrders']='SELECT * FROM mall4cloud_order.`order` WHERE order_id IN('+','.join(original_ids)+') ORDER BY order_id'
            state['preservationQueries']=queries;state['preservationHashes']={label:hashlib.sha256(sql(query).encode()).hexdigest() for label,query in queries.items()};save()
            base=8_500_000_000_000_000+uuid.uuid4().int%1_000_000_000
            state.update(actor=base,uid=base+1,role=base+2,platform=base+3,puid=base+4,prole=base+5,stockBefore=inventory());save()
            name=state['runId'];a=state['actor'];p=state['platform']
            grants="'order:read','order:ship','inventory:read','inventory:adjust','aftersale:read','aftersale:review','aftersale:inspect','shop:read','shop:write','review:read','review:reply','refund:retry'"
            sql("START TRANSACTION; INSERT INTO mall4cloud_multishop.shop_user(shop_user_id,shop_id,nick_name,code,has_account) VALUES("+str(a)+","+shop+",'"+name+"','AFTER-TEST',1);"
                "INSERT INTO mall4cloud_platform.sys_user(sys_user_id,nick_name,avatar,code,has_account) VALUES("+str(p)+",'"+name+"_p','','AFTER-TEST',1);"
                "INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) SELECT "+str(state['uid'])+",'"+name+"',password,'127.0.0.1',1,1,"+str(a)+","+shop+",0 FROM mall4cloud_auth.auth_account WHERE uid="+config['MORROW_DEMO_SHOP_AUTH_UID']+";"
                "INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) SELECT "+str(state['puid'])+",'"+name+"_p',password,'127.0.0.1',1,2,"+str(p)+",NULL,0 FROM mall4cloud_auth.auth_account WHERE uid="+config['MORROW_PLATFORM_AUTH_UID']+";"
                "INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) VALUES("+str(state['role'])+",'"+name+"','isolated audit',"+str(a)+",1,"+shop+"),("+str(state['prole'])+",'"+name+"_p','isolated audit',"+str(p)+",2,NULL);"
                "INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) VALUES("+str(a)+","+str(state['role'])+"),("+str(p)+","+str(state['prole'])+");"
                "INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT "+str(state['role'])+",menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission WHERE biz_type=1 AND permission IN("+grants+");"
                "INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT "+str(state['prole'])+",menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission WHERE biz_type=2 AND permission='review:audit'; COMMIT;")
            state['setup']=True;save()
        merchant=login(state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],1)
        platform=login(state['runId']+'_p',config['MORROW_PLATFORM_PASSWORD'],2)
        buyer=login(config['MORROW_TEST_PHONE'],config['MORROW_TEST_PASSWORD'],0)
        other=login(config['MORROW_DEMO_PHONE'],config['MORROW_DEMO_PASSWORD'],0)
        readonly=login(config['MORROW_PLATFORM_USERNAME'],config['MORROW_PLATFORM_PASSWORD'],2)
        endpoint='/mall4cloud_multishop/m/return-address'
        if not state.get('addressCreated'):
            old=call('GET',endpoint,token=merchant,op='M-SHOP-05');state['previousReturnAddress']=old;save()
            address={'consignee':'测试退货员','mobile':'19900000000','provinceId':'61','cityId':'6101','areaId':'610116','province':'陕西省','city':'西安市','area':'长安区','addr':'校内合成退货接收处','postCode':'710000','isDefault':0,'version':old['version'] if old else 0}
            new=call('PUT',endpoint,address,merchant,op='M-SHOP-06');state['addressCreated']=new;save()
        if args.browser_ui and not state.get('addressUiVerified'):
            browser('address_save','return-address',state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],state['addressCreated']['addrId'],endpoint,method='PUT')
            merchant=login(state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],1)
            current_address=call('GET',endpoint,token=merchant,op='M-SHOP-05')
            check('UI address save confirmed without replaying PUT',current_address['addrId']==state['addressCreated']['addrId'] and current_address['version']>state['addressCreated']['version'] and all(current_address[k]==v for k,v in state['intents']['address_save']['body'].items() if k!='version'))
            state['addressCreated']=current_address;state['addressUiVerified']=True;save()
        def order():return call('GET','/mall4cloud_order/p/myOrder/order_detail?orderId='+state['orderId'],token=buyer,op='ORD-002')
        if not state.get('orderId'):
            if not state.get('quoteId'):
                addresses=call('GET','/mall4cloud_user/user_addr/list',token=buyer)
                quote=call('POST','/mall4cloud_order/a/checkout/buy-now/quote',{'skuId':sku,'count':2,'addressId':addresses[0]['addrId']},buyer)
                state['quoteId']=quote['quoteId'];save()
            trade=write('submit','POST','/mall4cloud_order/a/checkout/submit',{'quoteId':state['quoteId']},buyer)
            state.update(orderId=trade['orders'][0]['orderId'],groupId=trade['paymentGroupId']);save()
        group_path='/mall4cloud_payment/a/payment/groups/'+state['groupId']
        group=call('GET',group_path,token=buyer)
        if group['status']!='SUCCEEDED':
            check('explicit TEST payment only',any(c['enabled'] and c['code']=='ALIPAY' and c['mode']=='TEST' for c in group['channels']))
            attempt=write('pay','POST',group_path+'/attempts',{'channel':'ALIPAY'},buyer);state['attemptId']=attempt['attemptId'];save()
            group=poll('authoritative TEST payment',lambda:call('GET',group_path,token=buyer),lambda x:x['status']=='SUCCEEDED')
        current=poll('paid physical order',order,lambda x:x['status'] in [2,3,5])
        if current['status']==2:
            state.setdefault('carrierPrevious',sql("SELECT COALESCE(MAX(enabled),-1) FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST'"));save()
            sql("INSERT INTO mall4cloud_order.logistics_carrier(carrier_code,name,tracking_pattern,enabled,mode) VALUES('MORROW_LOCAL_TEST','Morrow local test carrier','^MORROWTEST[0-9]{12}$',1,'TEST') ON DUPLICATE KEY UPDATE enabled=1")
            info=call('GET','/mall4cloud_order/m/order/order_info/'+state['orderId'],token=merchant)
            write('ship','POST','/mall4cloud_order/m/order/delivery',{'orderId':state['orderId'],'carrierCode':'MORROW_LOCAL_TEST','trackingNumber':'MORROWTEST'+state['orderId'].zfill(12)[-12:],'version':info['version']},merchant)
        current=order()
        if current['status']==3:write('receipt','PUT','/mall4cloud_order/p/myOrder/receipt/'+state['orderId'],{'version':current['version']},buyer,op='ORD-005')
        current=order();item=current['orderItems'][0];unit=item['paidGoodsFee']//2
        check('two paid units retain exact allocation',item['count']==2 and unit*2==item['paidGoodsFee'] and unit>0)
        if not state.get('stockAfterPayment'):
            state['stockAfterPayment']=inventory();save()
        stock_after_payment=state['stockAfterPayment']
        if state.get('carrierPrevious') is not None:
            sql("UPDATE mall4cloud_order.logistics_carrier SET enabled=1 WHERE carrier_code='MORROW_LOCAL_TEST' AND mode='TEST'")
        for suffix,kind in [('cash','REFUND_ONLY'),('return','RETURN_REFUND')]:
            current=order()
            app=write('apply_'+suffix,'POST','/mall4cloud_order/a/aftersales',{'orderId':state['orderId'],'items':[{'orderItemId':item['orderItemId'],'quantity':1,'refundGoodsFee':unit}],'type':kind,'reasonCode':'OTHER','description':'本机合成售后验收，不代表真实消费','refundFreightFee':0,'evidenceFileIds':[],'version':current['version']},buyer,op='AFTER-001')
            aid=app['aftersaleId'];state[suffix+'AftersaleId']=aid;save()
            path='/mall4cloud_order/m/aftersales/'+aid
            call('GET','/mall4cloud_order/a/aftersales/'+aid,token=other,expected=404)
            if args.browser_ui and 'approve_'+suffix not in state['intents']:
                browser('approve_'+suffix,'approve',state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],aid,path+'/review',returning=kind=='RETURN_REFUND')
                merchant=login(state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],1)
            approved=write('approve_'+suffix,'POST',path+'/review',{'decision':'APPROVE','reason':'合成退款验收','version':app['version']},merchant,op='M-AFTER-03')
            write('approve_'+suffix,'POST',path+'/review',{},merchant,op='M-AFTER-03')
            if kind=='RETURN_REFUND':
                check('approved return retains address snapshot',approved['returnAddress']['addrId']==state['addressCreated']['addrId'])
                returned=write('return_ship','POST','/mall4cloud_order/a/aftersales/'+aid+'/return',{'carrierCode':'MORROW_LOCAL_TEST','trackingNumber':'MORROWTEST'+aid.zfill(12)[-12:],'version':approved['version']},buyer,op='AFTER-005')
                if args.browser_ui and 'inspect' not in state['intents']:
                    browser('inspect','inspect',state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],aid,path+'/inspect',orderItemId=item['orderItemId'])
                    merchant=login(state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],1)
                write('inspect','POST',path+'/inspect',{'received':True,'resellable':True,'receivedQuantities':[{'orderItemId':item['orderItemId'],'quantity':1,'resellableQuantity':1}],'evidenceFileIds':[],'remark':'合成完好退货','version':returned['version']},merchant,op='M-AFTER-04')
            own_path='/mall4cloud_order/a/aftersales/'+aid
            pending=poll('refund id delivered',lambda:call('GET',own_path,token=buyer,op='AFTER-003'),lambda x:bool(x['refundId']))
            refund_path='/mall4cloud_payment/a/refunds/'+pending['refundId']
            refund=call('GET',refund_path,token=buyer,op='AFTER-009')
            check('partial refund amount isolated',refund['amountFee']==unit and refund['amountFee']<group['payableFee'])
            call('GET',refund_path,token=other,expected=404)
            if refund['status']!='SUCCEEDED':
                check('unconfirmed refund retains occupancy',pending['status']=='REFUNDING' and refund['status'] in ['UNKNOWN','PROCESSING','PENDING'])
                event=state['intents'].setdefault('event_'+suffix,{'key':state['runId']+'_event_'+suffix,'body':{'eventId':state['runId']+'_event_'+suffix,'refundId':refund['refundId'],'providerRefundId':refund['refundId'],'status':'SUCCEEDED','amountFee':unit,'currency':'CNY','occurredAt':datetime.datetime.now(datetime.timezone.utc).isoformat()}});save()
                raw=json.dumps(event['body'],separators=(',',':')).encode()
                call('POST','/mall4cloud_payment/inside/events/refund',raw=raw,expected=404)
                call('POST','/inside/events/refund',raw=raw,private_payment=True,expected=401,expected_code='SIGNATURE_INVALID')
                def signed():
                    timestamp=str(int(time.time()));nonce=uuid.uuid4().hex;path='/mall4cloud_payment/inside/events/refund'
                    canonical='POST\n'+path+'\n'+timestamp+'\n'+nonce+'\n'+hashlib.sha256(raw).hexdigest()
                    signature=hmac.new(config['MORROW_INSIDE_EVENTS_SECRET'].encode(),canonical.encode(),hashlib.sha256).hexdigest()
                    return call('POST','/inside/events/refund',key=event['key'],raw=raw,private_payment=True,extra={'X-Inside-Timestamp':timestamp,'X-Inside-Nonce':nonce,'X-Inside-Signature':signature})
                signed();signed()
            finished=poll('trusted result completes aftersale',lambda:call('GET',own_path,token=buyer,op='AFTER-003'),lambda x:x['status']=='COMPLETED')
            check('same refund id retained',finished['refundId']==refund['refundId'])
            if args.browser_ui:
                browser('consumer_'+suffix,'consumer-refund',config['MORROW_TEST_PHONE'],config['MORROW_TEST_PASSWORD'],aid,amountFee=unit)
                buyer=login(config['MORROW_TEST_PHONE'],config['MORROW_TEST_PASSWORD'],0)
            if kind=='REFUND_ONLY' and not state.get('returnAftersaleId'):check('shipped refund-only does not restock',inventory()==stock_after_payment)
        if not state.get('stockRestored'):poll('one resellable unit restocked',inventory,lambda x:int(x.split('\t')[0])==int(state['stockBefore'].split('\t')[0])-1)
        # Publish/reply only through the same consumer-review record, then hide the synthetic content again.
        review=write('review','POST','/mall4cloud_product/a/reviews',{'orderItemId':item['orderItemId'],'rating':5,'content':'合成测试评价，仅验证审核和回复链路','imageFileIds':[],'anonymous':True},buyer)
        rid=review['reviewId'];state['reviewId']=rid;save()
        public=lambda:call('GET','/mall4cloud_product/ua/spu/'+spu+'/reviews?pageNum=1&pageSize=100')['list']
        if 'append' not in state['intents']:
            if not state.get('reviewApproved'):check('pending review hidden',all(r['reviewId']!=rid for r in public()))
            call('GET','/mall4cloud_product/p/reviews/'+rid,token=readonly,expected=403)
            if args.browser_ui and 'review_approve' not in state['intents']:
                browser('review_approve','audit',state['runId']+'_p',config['MORROW_PLATFORM_PASSWORD'],rid,'/mall4cloud_product/p/reviews/'+rid+'/review')
                platform=login(state['runId']+'_p',config['MORROW_PLATFORM_PASSWORD'],2)
            approved=write('review_approve','POST','/mall4cloud_product/p/reviews/'+rid+'/review',{'decision':'APPROVE','reason':'合成测试','version':review['version']},platform,op='P-REVIEW-03');state['reviewApproved']=True;save()
            check('approval does not fabricate reward grant',not approved['rewardGranted'])
            # M-REV-03 currently ignores Idempotency-Key: read before deciding on a single CAS write.
            reply_path='/mall4cloud_product/m/reviews/'+rid
            if args.browser_ui and 'reply' not in state['intents']:
                browser('reply','reply',state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],rid,reply_path+'/reply')
                merchant=login(state['runId'],config['MORROW_DEMO_SHOP_PASSWORD'],1)
            reply=call('GET',reply_path,token=merchant,op='M-REV-02')
            if reply['merchantReply']!='合成测试回复':
                if 'reply' in state['intents']:raise RuntimeError('Reply outcome unconfirmed; read retained intent, never blindly replay')
                state['intents']['reply']={'body':{'reply':'合成测试回复','version':reply['version']},'key':None};save()
                reply=call('POST',reply_path+'/reply',state['intents']['reply']['body'],merchant,op='M-REV-03')
            check('merchant reply matches original CAS content',reply['merchantReply']=='合成测试回复')
            check('same public review carries merchant reply',any(r['reviewId']==rid and r['merchantReply']=='合成测试回复' for r in public()))
        else:
            reply={'version':state['intents']['append']['body']['version']}
        appended=write('append','POST','/mall4cloud_product/a/reviews/'+rid+'/append',{'content':'合成追评，恢复待审隐藏状态','imageFileIds':[],'version':reply['version']},buyer)
        check('append is private pending without second append',appended['status']=='PENDING' and not appended['canAppend'] and all(r['reviewId']!=rid for r in public()))
        if not state.get('stockRestored'):
            rows=call('GET','/mall4cloud_product/m/inventory/page?pageNum=1&pageSize=100&spuId='+spu,token=merchant)['list'];row=next(x for x in rows if x['skuId']==sku)
            write('restore_stock','POST','/mall4cloud_product/m/inventory/adjustments',{'skuId':sku,'delta':1,'kind':'REPLENISH','reason':'回补本轮未退货的一件合成库存','version':row['version']},merchant)
            check('original inventory amounts restored',inventory()==state['stockBefore']);state['stockRestored']=True;save()
        preservation()
        report['result']='PASS'
    except Exception as error:
        report['result']='FAILED';report['failure']=str(error) if isinstance(error,RuntimeError) else type(error).__name__
    finally:
        if report['result']=='PASS' and state.get('addressCreated') and not state.get('addressRestored'):
            try:
                current=call('GET',endpoint,token=merchant,op='M-SHOP-05')
                check('return address still owned by this fixture before restoration',current==state['addressCreated'])
                old=state['previousReturnAddress']
                if old:
                    fields=['consignee','mobile','provinceId','cityId','areaId','province','city','area','addr','postCode','isDefault']
                    restored=call('PUT',endpoint,{**{k:old[k] for k in fields},'version':current['version']},merchant,op='M-SHOP-06')
                    check('original return address content restored',all(restored[k]==old[k] for k in fields))
                else:
                    # No public delete exists. Remove only this exact synthetic singleton after completed refunds.
                    check('no unsettled synthetic aftersales before address cleanup',sql('SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE order_id='+state['orderId']+" AND status NOT IN ('COMPLETED','CLOSED','REJECTED')")=='0')
                    removed=sql('DELETE FROM mall4cloud_multishop.shop_return_address WHERE addr_id='+current['addrId']+' AND shop_id='+shop+' AND version='+str(current['version'])+" AND consignee='测试退货员' AND mobile='19900000000' AND addr='校内合成退货接收处'; SELECT ROW_COUNT();")
                    check('only this synthetic return address removed',removed=='1' and call('GET',endpoint,token=merchant,op='M-SHOP-05') is None)
                state['addressRestored']=True;save()
            except Exception as error:report['result']='FAILED';report['addressRestoreFailed']=type(error).__name__
        if state.get('carrierPrevious') is not None:
            try:sql("UPDATE mall4cloud_order.logistics_carrier SET enabled="+('0' if state['carrierPrevious']=='-1' else state['carrierPrevious'])+" WHERE carrier_code='MORROW_LOCAL_TEST' AND mode='TEST'")
            except Exception:report['result']='FAILED';report['carrierRestoreFailed']=True
        for token in tokens:
            try:call('POST','/mall4cloud_auth/login_out',{},token,allow_revoked=True)
            except Exception:report['result']='FAILED';report['logoutFailed']=True
        if report['result']=='PASS':
            try:
                undo=sql('SELECT (SELECT COUNT(*) FROM mall4cloud_order.undo_log)+(SELECT COUNT(*) FROM mall4cloud_product.undo_log)+(SELECT COUNT(*) FROM mall4cloud_payment.undo_log)')
                check('no outstanding undo before isolated identity cleanup',undo=='0')
                actor_ids=str(state['actor'])+','+str(state['platform']);role_ids=str(state['role'])+','+str(state['prole'])
                check('fixture identity markers match',sql("SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN("+str(state['uid'])+','+str(state['puid'])+") AND username IN('"+state['runId']+"','"+state['runId']+"_p')")=='2')
                sql('START TRANSACTION; DELETE FROM mall4cloud_rbac.user_role WHERE user_id IN('+actor_ids+') AND role_id IN('+role_ids+'); DELETE FROM mall4cloud_rbac.role_menu WHERE role_id IN('+role_ids+'); DELETE FROM mall4cloud_rbac.role WHERE role_id IN('+role_ids+'); DELETE FROM mall4cloud_rbac.user_permission_version WHERE user_id IN('+actor_ids+'); DELETE FROM mall4cloud_auth.auth_account WHERE uid IN('+str(state['uid'])+','+str(state['puid'])+'); DELETE FROM mall4cloud_multishop.shop_user WHERE shop_user_id='+str(state['actor'])+" AND nick_name='"+state['runId']+"'; DELETE FROM mall4cloud_platform.sys_user WHERE sys_user_id="+str(state['platform'])+" AND nick_name='"+state['runId']+"_p'; COMMIT;")
                report['isolatedIdentitiesCleaned']=True;state['completed']=True
            except Exception:report['result']='FAILED';report['identityCleanupPending']=True
        save();report_path.write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'result':report['result'],'assertions':len(report['checks']),'failure':report.get('failure'),'state':str(state_path)},ensure_ascii=False))
    return 0 if report['result']=='PASS' else 1

if __name__=='__main__':raise SystemExit(main())
