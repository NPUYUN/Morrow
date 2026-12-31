"""One TEST shared-SKU reservation wave. Preserve keys and all failures. No demo stock mutation."""
import sys,os,json,time,math,re,threading,collections
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
sys.path[:0]=['/srv/morrow/runtime','infra/linux']
import cloud_r7_users as u,cloud_r7_goods as g,cloud_r7_racegoods as fixture,cloud_r7_checkout as c
from cloud_r7_checkout import t
r=Path('/srv/morrow/runtime')
FILE=r/'r7-shared-stock.journal'
REPORT=r/'result-r7-shared-stock.json'
N=50
OFFSET=0
SKU=str(fixture.BASE+501)
SPU=str(fixture.BASE+1)
def require(x,m):t.require(x,m)
def save(s):t.ecs.atomic_private(FILE,json.dumps(s))
def raw(token,path,body=None,key=None,method=None):
 headers={'locale':'zh_CN','Content-Type':'application/json','Authorization':token}
 if key:headers['Idempotency-Key']=key
 status,blob=t.demo.request(5180,'/api/'+path,method or ('GET' if body is None else 'POST'),headers,None if body is None else json.dumps(body).encode())
 try:
  v=json.loads(blob);code=v.get('code')
  require(isinstance(code,str) and re.fullmatch('[A-Z0-9_]{1,64}',code),'invalid_response_code')
  return status,code,v.get('data')
 except (ValueError,TypeError):return status,'INVALID_JSON',None
def ok(token,path,body=None,key=None,method=None):
 h,code,data=raw(token,path,body,key,method)
 require(h==200 and code=='00000','HTTP_'+str(h)+'_'+code)
 return data
def inventory(db):
 rows=t.demo.sql(db,f"""SELECT a.stock,a.lock_stock,a.actual_stock,v.stock,v.lock_stock,v.actual_stock
 FROM mall4cloud_product.sku_stock a JOIN mall4cloud_product.sku k ON k.sku_id=a.sku_id
 JOIN mall4cloud_product.spu_extension v ON v.spu_id=k.spu_id
 JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id
 WHERE a.sku_id={SKU} AND k.spu_id={SPU} AND p.shop_id={g.shop}
 AND p.review_reason='MORROW-R7-RACE-TEST' AND k.party_code='MORROW-R7-RACE-001';""")
 require(len(rows.splitlines())==1,'fixture_changed')
 return list(map(int,rows.split()))
def counts(db,slots):
 ids=','.join(str(int(s['uid'])) for s in slots)
 queries=f"""START TRANSACTION READ ONLY;
 SELECT COUNT(*),SUM(o.status=6),SUM(o.is_payed=0),SUM(i.count=1),SUM(o.total=19900)
 FROM mall4cloud_order.order o JOIN mall4cloud_order.order_item i ON o.order_id=i.order_id
 WHERE o.user_id IN ({ids}) AND i.sku_id={SKU};
 SELECT COUNT(*),SUM(status='COMPLETED'),SUM(status='FAILED'),SUM(status NOT IN ('COMPLETED','FAILED'))
 FROM mall4cloud_order.checkout_submission WHERE user_id IN ({ids});
 SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({ids});
 SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE user_id IN ({ids});
 SELECT COUNT(*) FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({ids}) AND (ledger_balance<>0 OR reserved_points<>0 OR available_points<>0);
 SELECT COUNT(*) FROM mall4cloud_product.sku_stock_lock WHERE sku_id={SKU} AND status IN (0,1);
 SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_deadlocks';
 SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_timeouts';
 SELECT COUNT(*) FROM performance_schema.metadata_locks WHERE OBJECT_TYPE='USER LEVEL LOCK' AND (OBJECT_NAME LIKE 'morrow.cancel.user:%' OR OBJECT_NAME LIKE 'morrow.stock.resv:%');
 COMMIT;"""
 rows=t.demo.sql(db,queries).splitlines()
 return {k:[int(v) if v!='NULL' else 0 for v in line.split()] for k,line in zip(['orders','submissions','payments','aftersales','points','activeStockLocks','deadlocks','timeouts','mutex'],rows)}
def publish(state,db):
 report={k:v for k,v in state.items() if k not in ['slots','pending','writes']}
 report['inventory']=inventory(db)
 report['audit']=counts(db,state['slots'])
 report['completedOrders']=sum(s.get('closed') is True for s in state['slots'])
 if 'wave' in report:
  report['firstSuccesses']=report['wave']['codes'].get('200_00000',0)
 report['ok']=(state.get('raceOK') is True and report['completedOrders']==1 and report['inventory']==[1,0,1,1,0,1]
 and report['audit']['orders']==[1,1,1,1,1] and report['audit']['submissions']==[50,1,49,0]
 and all(report['audit'][k]==[0] for k in ['payments','aftersales','points','activeStockLocks','mutex'])
 and report['audit']['deadlocks']==[state['before']['deadlocks']] and report['audit']['timeouts']==[state['before']['timeouts']])
 report['status']='PASS' if report['ok'] else 'HOLD'
 t.ecs.atomic_private(REPORT,json.dumps(report))
 return report
def prepare_and_race(state,buyers,db):
 require(state is None,'existing_intent_requires_recovery')
 slots=[dict(uid=b['userId'],sku=SKU,address=b['addrId'],index=OFFSET+i,key=c.key(),cancelKey=c.key()) for i,b in enumerate(buyers)]
 require(inventory(db)==[1,0,1,1,0,1],'stock_not_fresh')
 audit=counts(db,slots)
 require(audit['orders'][0]==audit['submissions'][0]==audit['payments'][0]==0,'scope_already_used')
 state=dict(release=c.RELEASE,scope='R7 last-unit shared SKU',requested=N,startedUtc=time.strftime('%FT%TZ',time.gmtime()),slots=slots,before=c.diag(db))
 save(state)
 # Quote keys must be retained before sending.
 for s in slots:s['quoteKey']=c.key()
 save(state)
 def stable_quote(i):
  s,b=slots[i],buyers[i]
  q=ok(b['token'],t.ORDER+'a/checkout/buy-now/quote',dict(skuId=SKU,count=1,addressId=s['address'],points=0),s['quoteKey'])
  shop,=q['shops'];line,=shop['items']
  require(str(shop['shopId'])==str(g.shop) and str(line['skuId'])==SKU and line['availableStock']==1
   and q['goodsFee']==q['payableFee']==19900 and q['freightFee']==q['pointsFee']==q['discountFee']==0,'quote_mismatch')
  return q['quoteId']
 with ThreadPoolExecutor(max_workers=N) as pool:quotes=list(pool.map(stable_quote,range(N)))
 for s,q in zip(slots,quotes):s['quote']=q;s['body']=dict(quoteId=q)
 require(len(set(quotes))==N and inventory(db)==[1,0,1,1,0,1],'quote_scope')
 state['phase']='prepared';save(state)
 gate=threading.Barrier(N,timeout=20)
 state['phase']='submit_in_flight';save(state)
 def submit(i):
  s,b=slots[i],buyers[i];gate.wait();start=time.perf_counter()
  try:status,code,data=raw(b['token'],t.ORDER+'a/checkout/submit',s['body'],s['key'])
  except Exception as ex:status,code,data=0,type(ex).__name__,None
  return start,time.perf_counter(),status,code,data
 with ThreadPoolExecutor(max_workers=N) as pool:rows=list(pool.map(submit,range(N)))
 for s,(start,end,h,code,data) in zip(slots,rows):
  s.update(firstHTTP=h,firstCode=code,response=data)
  if h==200 and code=='00000':
   order,=data['orders'];s.update(order=str(order['orderId']),group=data['paymentGroupId'],trade=str(data['tradeId']))
 samples=sorted((b-a)*1000 for a,b,*_ in rows)
 state['wave']=dict(requests=N,peak=max(sum(a<=stamp<b for a,b,*_ in rows) for stamp,*_ in rows),p50=round(samples[24],2),p95=round(samples[47],2),p99=round(samples[-1],2),codes=dict(collections.Counter(str(h)+'_'+code for _,_,h,code,_ in rows)))
 state['stockAfterSubmit']=inventory(db)
 state['after']=c.diag(db)
 state['delta']=c.difference(state['before'],state['after'])
 successes=sum(s.get('order') is not None for s in slots)
 state['raceOK']=(successes==1 and all((s['firstHTTP']==200 and s['firstCode']=='00000') or (s['firstHTTP']==409 and s['firstCode'] in ['OUT_OF_STOCK','QUOTE_EXPIRED','QUOTE_UNAVAILABLE','PRODUCT_UNAVAILABLE']) for s in slots)
 and not any(state['delta'].values()) and state['stockAfterSubmit']==[0,1,1,0,1,1])
 state['phase']='race_done';save(state);publish(state,db)
 return state
def recover(state,buyers,db):
 require(state and state['requested']==N and len(state['slots'])==N and state['release']==c.RELEASE,'missing_original_intent')
 for i,(s,b) in enumerate(zip(state['slots'],buyers)):
  require(s['uid']==b['userId'] and s['sku']==SKU and s['address']==b['addrId'],'ownership_changed')
  if 'key' not in s or 'quote' not in s:continue
  code,status,data=raw(b['token'],t.ORDER+'a/checkout/submissions/'+s['key'])
  if code==404 and status=='NOT_FOUND':require(not s.get('order'),'missing_original_order');continue
  require(code==200 and status=='00000','submission_query_failed')
  if data['status']=='FAILED':require(not s.get('order'),'contradictory_submission');continue
  require(data['status']=='COMPLETED','unresolved_submission')
  tr=data['result'];order,=tr['orders']
  require(tr['payableFee']==19900 and str(order['shopId'])==str(g.shop),'wrong_submission')
  oid=str(order['orderId']);require(s.get('order',oid)==oid,'order_changed');s['order']=oid
  detail=ok(b['token'],t.ORDER+'p/myOrder/order_detail?orderId='+oid)
  require(detail['isPayed']==0 and detail['total']==19900 and detail['status'] in [1,6],'unexpected_paid_order')
  group=s.get('group',tr['paymentGroupId'])
  require(re.fullmatch('[a-zA-Z0-9_-]{1,128}',group),'invalid_group')
  bound=t.demo.sql(db,f"SELECT COUNT(*) FROM mall4cloud_order.checkout_payment_group_order pgo JOIN mall4cloud_order.checkout_payment_group pg ON pg.payment_group_id=pgo.payment_group_id WHERE pgo.order_id={int(oid)} AND pg.user_id={int(s['uid'])} AND pg.payment_group_id='{group}';")
  require(bound=='1','payment_group_not_owned')
  if detail['status']==1:
   if 'cancelBody' not in s:s['cancelBody']=dict(version=detail['version'],reason='Morrow R7 last-unit TEST cleanup');save(state)
   require(not s.get('cancelSent'),'cancel_result_unknown_query_first')
   s['cancelSent']=True;save(state)
   reply=ok(b['token'],t.ORDER+'p/myOrder/cancel/'+oid,s['cancelBody'],s['cancelKey'],'PUT')
   require(str(reply['orderId'])==oid and reply['status']==6 and not reply.get('refundId'),'cancel_mismatch')
  for _ in range(30):
   detail=ok(b['token'],t.ORDER+'p/myOrder/order_detail?orderId='+oid)
   if detail['status']==6:break
   time.sleep(1)
  require(detail['status']==6,'closure_pending');s['closed']=True;save(state)
 for _ in range(80):
  if inventory(db)==[1,0,1,1,0,1]:break
  time.sleep(1)
 state['phase']='reconciled';state['endedUtc']=time.strftime('%FT%TZ',time.gmtime());save(state)
 return publish(state,db)
def main():
 os.umask(0o077);require(sys.argv[1:] in [['race'],['recover'],['status']],'wrong_action')
 action=sys.argv[1]
 with g.locked() as db:
  state=json.loads(FILE.read_text()) if FILE.exists() else None
  if action=='status':
   require(state,'no_journal');print(json.dumps(publish(state,db)));return 0
  with u.sessions(N,offset=OFFSET) as buyers:
   if action=='race':state=prepare_and_race(state,buyers,db)
   require(state,'no_original_journal')
   report=recover(state,buyers,db)
  report=publish(state,db);report['sessionOperations']=u.summary();t.ecs.atomic_private(REPORT,json.dumps(report))
  print(json.dumps(report),flush=True)
  return 0 if report['ok'] else 3
if __name__=='__main__':
 try:raise SystemExit(main())
 except Exception as e:
  print(json.dumps(dict(status='HOLD',error=t.error(e) if isinstance(e,t.Failure) else type(e).__name__)),flush=True)
  raise SystemExit(3)
