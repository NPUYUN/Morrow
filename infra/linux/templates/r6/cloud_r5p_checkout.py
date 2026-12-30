"""Cloud TEST same-release business pressure: unique users, distinct items, recover using original keys."""
import os,sys,json,time,threading,math,collections,fcntl,secrets
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import cloud_r5p_users as u, cloud_r5p_goods as goods, cloud_load_trade_recheck as t
from cloud_load_trade_recheck import require,ident,request,ORDER,PAY,PRICE
r=t.ecs.RUNTIME
RELEASE='59f2c8b-d0b844da6f1d'
require(__debug__ and goods.CANDIDATE==RELEASE and goods.BASE==9909125000000
        and goods.N==150 and u.N==150 and goods.shop==9910000000001 and PRICE==19900,'r5_fixture_guard')
import re
def key():return 'cloud-'+secrets.token_hex(16)
def qty_check(db):
 v=t.demo.sql(db,f"""USE mall4cloud_product; SELECT COUNT(*),SUM(a.stock),SUM(a.lock_stock),SUM(a.actual_stock),SUM(v.stock),SUM(v.lock_stock),SUM(v.actual_stock),SUM(a.stock<>4 OR v.stock<>4)
 FROM sku k JOIN sku_stock a ON k.sku_id=a.sku_id JOIN spu_extension v ON v.spu_id=k.spu_id WHERE k.sku_id BETWEEN {goods.BASE+501} AND {goods.BASE+650} AND k.party_code LIKE 'MORROW-R5-%';""")
 return list(map(int,v.split()))

full = [150,600,0,600,600,0,600,0]
GROUPS = {'smoke':(99,1),'a':(0,20),'b':(20,20),'c':(40,50),'d':(100,50)}
STEPS = ('quote','submit','group','attempt','paymentReady','payment','paidCheck',
         'cancel','refundReady','refund','closed')
WRITES = ('quote','submit','attempt','payment','cancel','refund')


def slot(b, index):
    require(0 <= index < 150 and PRICE == 19900, 'outside_budget')
    return dict(n=index+1, index=index, uid=b['userId'], sku=str(goods.BASE+501+index),
                keys={step:key() for step in WRITES}, writes={}, completed=[], due=PRICE, freight=0)


def diag(db):
    sql = """SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_deadlocks';
        SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_timeouts';
        SELECT COALESCE(SUM(SUM_ERRORS),0) FROM performance_schema.events_statements_summary_by_digest
          WHERE DIGEST_TEXT LIKE 'INSERT INTO `sku_stock_lock` %';
        SELECT COALESCE(SUM(SUM_ERRORS),0) FROM performance_schema.events_statements_summary_by_digest
          WHERE DIGEST_TEXT LIKE '%morrow_points_batch%';
        SELECT COALESCE(SUM(SUM_ERRORS),0) FROM performance_schema.events_statements_summary_by_digest
          WHERE DIGEST_TEXT LIKE 'INSERT INTO `user_addr` %';
        SELECT COALESCE(SUM(SUM_ERRORS),0) FROM performance_schema.events_statements_summary_by_digest
          WHERE DIGEST_TEXT LIKE 'INSERT INTO `order_item_commercial_price` %';"""
    names = ('deadlocks','timeouts','insertErrors','pointsErrors','addressErrors','priceErrors')
    values = [int(v) for v in t.demo.sql(db, sql).splitlines()]
    require(len(values)==len(names), 'missing_metrics')
    return dict(zip(names, values))


def difference(a, b):
    return {name:b[name]-a[name] for name in a}


def controlled(b,s,step):
 sku=s['sku']
 actor=t.Batch({'MORROW_DEMO_SKU_ID':sku},b['token'],dict(slots=[s]),lambda:None)
 def post(label,path,body):
  return request(b['token'],path,body,s['keys'][label])
 def intent(label,path,body):
  write=dict(path=path,body=body,key=s['keys'][label])
  require(s['writes'].setdefault(label,write)==write,'changed_intent')
 def control(label,path):
  row=actor.get(path)
  actor.check_control(s,label,row)
  require(row['status'] in ('PENDING','PROCESSING'),'unexpected_provider_state')
  intent(label,path,dict(outcome='SUCCEEDED',version=int(row['version'])))
 if step=='quote':
  q=post('quote',ORDER+'a/checkout/buy-now/quote',dict(skuId=sku,count=1,addressId=b['addrId'],points=0))
  shop,=q['shops']
  item,=shop['items']
  require(str(shop['shopId'])==str(goods.shop) and str(item['skuId'])==sku and item['count']==1 and item['availableStock']==4 and
   item['unitPriceFee']==item['itemTotalFee']==q['goodsFee']==q['payableFee']==PRICE and q['pointsFee']==q['discountFee']==q['freightFee']==0,'price_or_stock')
  actor.bind(s,'quote',q['quoteId'])
  intent('submit',ORDER+'a/checkout/submit',dict(quoteId=s['quote']))
 elif step=='submit':
  x=actor.post(s,'submit')
  order,=x['orders']
  require(x['status']=='PENDING' and int(order['payableFee'])==int(x['payableFee'])==PRICE and str(order['shopId'])==str(goods.shop),'wrong_trade')
  actor.bind(s,'order',order['orderId']);actor.bind(s,'trade',x['tradeId']);actor.bind(s,'group',x['paymentGroupId'])
 elif step=='group':
  path=PAY+'groups/'+s['group']
  g=actor.get(path)
  require(g['paymentGroupId']==s['group'] and g['orderIds']==[s['order']] and g['tradeId']==s['trade'] and g['currency']=='CNY'
   and int(g['payableFee'])==PRICE and g['status'] in ('PENDING','PROCESSING') and
   any(c['code']=='ALIPAY' and c['mode']=='TEST' and c['enabled'] is True for c in g['channels']),'not_TEST')
  intent('attempt',path+'/attempts',dict(channel='ALIPAY'))
 elif step=='attempt':
  x=actor.post(s,step)
  require(x['mode']=='TEST' and x['channel']=='ALIPAY' and x['paymentGroupId']==s['group'],'test_attempt')
  actor.bind(s,'attempt',x['attemptId'])
 elif step=='paymentReady':
  control('payment',PAY+'attempts/'+s['attempt']+'/test-result')
 elif step in t.STEPS:
  x=actor.post(s,step)
  actor.check_reply(s,step,x)
 elif step=='paidCheck':
  body=actor.reconcile(s,'payment')
  intent('cancel',ORDER+'a/orders/'+s['order']+'/cancel-paid',body)
 elif step=='refundReady':
  if 'refund' not in s:
   row=actor.post(s,'cancel')
   actor.check_reply(s,'cancel',row)
   require('refund' in s,'waiting_refund')
  actor.refund(s)
  control('refund',PAY+'test-refunds/'+s['refund'])
 elif step=='closed':
  s['result']=actor.reconcile(s,'refund')
 else:raise AssertionError()
 s['completed'].append(step)



def ledger(db, slots):
    ids = [int(s['uid']) for s in slots]
    skus = [int(s['sku']) for s in slots]
    n = len(slots)
    require(0 < n <= 150 and n == len(set(ids)) == len(set(skus))
            and all(goods.BASE+501 <= x <= goods.BASE+650 for x in skus), 'bad_scope')
    users = ','.join(map(str, ids))
    products = ','.join(map(str, skus))
    pairs = ','.join(f'({x},{y})' for x,y in zip(ids,skus))
    sql = f"""USE mall4cloud_order;
      SELECT COUNT(*), COUNT(DISTINCT o.order_id), COUNT(DISTINCT o.user_id), COUNT(DISTINCT i.sku_id),
             SUM(o.status=6 AND o.total={PRICE} AND (o.user_id,i.sku_id) IN ({pairs})),SUM(o.total)
        FROM \x60order\x60 o JOIN order_item i ON i.order_id=o.order_id
        WHERE o.user_id IN ({users}) OR i.sku_id IN ({products});
      SELECT COUNT(*), COUNT(DISTINCT user_id), SUM(status='COMPLETED')
        FROM checkout_submission WHERE user_id IN ({users});
      SELECT COUNT(*), COUNT(DISTINCT user_id), COUNT(DISTINCT payment_group_id),
             SUM(status='SUCCEEDED' AND mode='TEST' AND paid_fee={PRICE}),SUM(paid_fee)
        FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
      SELECT COUNT(*), COUNT(DISTINCT a.user_id), COUNT(DISTINCT f.attempt_id),
             SUM(f.status='SUCCEEDED' AND f.amount_fee=a.paid_fee),SUM(f.amount_fee)
        FROM mall4cloud_payment.morrow_test_refund f
        JOIN mall4cloud_payment.checkout_payment_attempt a ON f.attempt_id=a.attempt_id
        WHERE a.user_id IN ({users});
      SELECT COUNT(*),COUNT(DISTINCT order_id),SUM(status='SUCCEEDED' AND quantity=1
             AND refund_goods_fee={PRICE}),SUM(refund_goods_fee)
        FROM order_item_refund_ledger WHERE user_id IN ({users});
      SELECT COUNT(*),COUNT(DISTINCT refund_id),SUM(status='SENT')
        FROM order_marketing_refund_outbox WHERE user_id IN ({users});
      SELECT COUNT(*),SUM(ledger_balance<>0 OR reserved_points<>0 OR available_points<>0)
        FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({users});
      SELECT COUNT(*),SUM(status='SUCCEEDED'),SUM(reversed_reward_points)
        FROM mall4cloud_user.morrow_points_refund_operation WHERE user_id IN ({users});
      SELECT SUM(entry_type='PURCHASE_REWARD'),SUM(delta),SUM(IF(entry_type='PURCHASE_REWARD',delta,0))
        FROM mall4cloud_user.morrow_points_ledger WHERE user_id IN ({users});
      SELECT COUNT(*),COUNT(DISTINCT i.order_item_id),COUNT(DISTINCT p.quote_id),
             COUNT(h.order_item_id),
             SUM(p.user_id=i.user_id AND p.order_id=i.order_id AND (i.user_id,i.sku_id) IN ({pairs})
                 AND BINARY p.quote_id=BINARY s.quote_id AND BINARY h.quote_id=BINARY p.quote_id
                 AND p.price_json=h.price_json AND p.price_json->>'$.skuId'=CAST(i.sku_id AS CHAR)
                 AND p.price_json->>'$.shopId'='{goods.shop}' AND p.price_json->>'$.effectivePriceFee'='{PRICE}')
        FROM order_item i
        LEFT JOIN order_item_commercial_price p ON p.order_item_id=i.order_item_id
        LEFT JOIN order_item_commercial_price_history h ON h.order_item_id=i.order_item_id
        LEFT JOIN checkout_submission s ON s.user_id=i.user_id AND s.status='COMPLETED'
        WHERE i.user_id IN ({users}) OR i.sku_id IN ({products});
      SELECT COUNT(*),COUNT(DISTINCT a.user_id),COUNT(DISTINCT a.order_id),COUNT(DISTINCT a.refund_id),
             SUM(a.status='COMPLETED' AND p.status='SUCCEEDED' AND p.mode='TEST' AND p.currency='CNY'
                 AND p.channel='ALIPAY' AND p.amount_fee={PRICE} AND a.refund_goods_fee={PRICE}
                 AND a.refund_freight_fee=0 AND x.status='SENT' AND x.global_xid IS NULL
                 AND BINARY p.authorization_id=BINARY a.refund_authorization_id AND f.status='SUCCEEDED'
                 AND f.amount_fee=p.amount_fee AND BINARY f.attempt_id=BINARY p.attempt_id)
        FROM order_aftersale a
        LEFT JOIN order_aftersale_refund_outbox x ON x.authorization_id=a.refund_authorization_id
        LEFT JOIN mall4cloud_payment.checkout_aftersale_refund p ON BINARY p.refund_id=BINARY a.refund_id
           AND p.user_id=a.user_id AND p.order_id=a.order_id
        LEFT JOIN mall4cloud_payment.morrow_test_refund f ON BINARY f.refund_id=BINARY a.refund_id
        WHERE a.user_id IN ({users});
      SELECT COUNT(*),COUNT(DISTINCT user_id),COUNT(DISTINCT order_id),SUM(amount_fee)
        FROM mall4cloud_payment.checkout_aftersale_refund WHERE user_id IN ({users});"""
    names = ('orders','submissions','payments','refunds','lines','marketing','points','compensation','rewards','prices','afterSales','cashRefunds')
    rows = [[int(v) if v!='NULL' else 0 for v in line.split()]
            for line in t.demo.sql(db,sql).splitlines()]
    require(len(rows)==len(names), 'ledger_shape')
    checks = dict(zip(names,rows))
    amount = n*PRICE
    checks['settled'] = (rows[0]==[n,n,n,n,n,amount] and rows[1]==[n,n,n]
                         and rows[2]==rows[3]==[n,n,n,n,amount] and rows[4]==[n,n,n,amount]
                         and rows[5]==[n,n,n] and rows[6]==[n,0] and rows[9]==[n]*5
                         and rows[10]==[n]*5 and rows[11]==[n,n,n,amount])
    checks['rewardsReversed'] = (rows[7][:2]==[n,n] and rows[8][:2]==[n,0]
                                and rows[7][2]==rows[8][2]>0)
    return checks



class CancelTiming:
    """D only. Read committed snapshots without replaying any write during the 8s wait."""
    def __init__(self,db,slots):
        self.db=db
        self.scope={(int(s['order']),int(s['uid'])):i for i,s in enumerate(slots)}
        require(len(self.scope)==len(slots)==50,'wrong_probe_scope')
        ids=','.join(str(k[0]) for k in self.scope)
        self.sql=f"""START TRANSACTION READ ONLY;
          SELECT a.order_id,a.user_id,
             IF(x.status IN ('PENDING','PROCESSING','UNKNOWN','SENT') AND x.global_xid IS NULL,1,0),
             IF(p.refund_id IS NOT NULL,1,0),
             IF(a.refund_id IS NOT NULL AND BINARY a.refund_id=BINARY p.refund_id,1,0)
          FROM mall4cloud_order.order_aftersale a
          LEFT JOIN mall4cloud_order.order_aftersale_refund_outbox x ON a.refund_authorization_id=x.authorization_id
          LEFT JOIN mall4cloud_payment.checkout_aftersale_refund p ON p.user_id=a.user_id AND p.order_id=a.order_id
             AND BINARY p.authorization_id=BINARY a.refund_authorization_id AND p.mode='TEST'
             AND p.currency='CNY' AND p.amount_fee={PRICE} AND p.channel='ALIPAY'
          WHERE a.order_id IN ({ids}) AND a.shop_id={goods.shop};
          COMMIT;"""
        self.samples=[]
        self.stages=['gateOpen','paymentRow','orderReference']
        self.first=[{} for _ in slots]
        self.stopping=threading.Event()
        self.failure=None
        self.thread=threading.Thread(target=self.poll,daemon=True)
    def snapshot(self):
        t0=time.perf_counter()
        result=t.demo.sql(self.db,self.sql)
        now=time.perf_counter()
        taken=set()
        counts=collections.Counter()
        for line in result.splitlines():
            order,uid,gate,pay,ref=map(int,line.split())
            require((order,uid) in self.scope and order not in taken,'unexpected_refund_row')
            taken.add(order)
            idx=self.scope[order,uid]
            for name,flag in zip(self.stages,(gate,pay,ref)):
                if flag:
                    self.first[idx].setdefault(name,now)
                    counts[name]+=1
        self.samples.append((t0,now,dict(counts)))
    def poll(self):
        try:
            # A bounded, read-only sample over this group's 50 order IDs. No HTTP polling here.
            for _ in range(90):
                if self.stopping.wait(.30):break
                self.snapshot()
                if self.samples[-1][2].get('orderReference',0)==50:break
        except Exception as ex:
            self.failure=type(ex).__name__
    def finish(self,events):
        origin=min(a for a,b,e in events)
        last=max(b for a,b,e in events)
        checkpoint=last+8
        time.sleep(max(0,checkpoint-time.perf_counter()))
        self.stopping.set()
        self.thread.join()
        try:self.snapshot()
        except Exception as ex:self.failure=type(ex).__name__
        def ms(d):return round(1000*d,2)
        def timing(v):
            v=sorted(v)
            return dict(count=len(v),p50=v[math.ceil(.50*len(v))-1],p95=v[math.ceil(.95*len(v))-1],
                        p99=v[math.ceil(.99*len(v))-1],max=v[-1]) if v else dict(count=0)
        # Each code is a sanitized service status. Do not export any service or account identifiers.
        series=[]
        for i,(start,end,status) in enumerate(events):
            row=dict(ordinal=i+1,status=status,startedMs=ms(start-origin))
            if status=='ok':
                row['acceptedMs']=ms(end-origin)
                for name,when in self.first[i].items():
                    row[name+'Ms']=ms(when-origin)
                    row[name+'DelayMs']=ms(max(0,when-end))
            series.append(row)
        summary={name:timing([row[name+'DelayMs'] for row in series if name+'DelayMs' in row]) for name in self.stages}
        point=self.samples[-1] if self.samples and self.samples[-1][0]>=checkpoint else None
        return dict(source='read_only_mysql_observation_not_http',samplingPauseMs=300,
                    samples=len(self.samples),maxSampleMs=max((ms(b-a) for a,b,_ in self.samples),default=None),
                    checkpointStartAfterLastResponseMs=ms(point[0]-last) if point else None,
                    checkpointEndAfterLastResponseMs=ms(point[1]-last) if point else None,
                    at8s={k:point[2].get(k,0) for k in self.stages} if point else None,
                    accepted=sum(s['status']=='ok' for s in series),delayMs=summary,
                    unobserved=50-summary['orderReference']['count'],error=self.failure,series=series)


def run(db,label,buyers):
 offset,n=GROUPS[label]
 path=r/f'trade5-{label}.journal'
 out=r/f'result-trade5-{label}.json'
 require(n==len(buyers),'wrong_group')
 u.private(goods.JOURNAL)
 require(json.loads(goods.JOURNAL.read_text())==dict(base=goods.BASE,n=150,shop=goods.shop,phase='active'),'inactive_fixture')
 if os.path.lexists(out):u.private(out)
 if os.path.lexists(path):
  u.private(path)
  state=json.loads(path.read_text())
  if label=='a' and state['candidate']=='59f2c8b-96d733067cdc':
   require(state.get('unresolved')=='refundReady' and sum('closed' in slot['completed'] for slot in state['slots'])==19 and (r/'r5-first-failure.json').is_file(),'wrong_resume_state')
   state['originalCandidate']=state['candidate']
   state['candidate']=RELEASE
   state['recoveryOnly']=True
  require(state['candidate']==RELEASE and state['label']==label and state['n']==len(state['slots'])==n,'wrong_run')
 else:
  require(not os.path.lexists(out) and qty_check(db)==full,'existing_run_or_inventory')
  state=dict(candidate=RELEASE,label=label,n=n,started=time.strftime('%FT%T%z'),before=diag(db),waves=[],
             slots=[slot(b,offset+i) for i,b in enumerate(buyers)])
  ids=','.join(str(int(s['uid'])) for s in state['slots'])
  require(t.demo.sql(db, f"SELECT COUNT(*) FROM mall4cloud_order.checkout_submission WHERE user_id IN ({ids});")=='0',
          'previous_submissions')
 slots=state['slots']
 for i,(s,b) in enumerate(zip(slots,buyers)):
  require(s['uid']==b['userId'] and s['index']==offset+i and int(s['sku'])==goods.BASE+501+offset+i
          and s['due']==PRICE==19900 and s['freight']==0 and set(s['keys'])==set(WRITES)
          and all(re.fullmatch(r'cloud-[a-f0-9]{32}',v) for v in s['keys'].values())
          and all(k in WRITES and w['key']==s['keys'][k] for k,w in s['writes'].items()),
          'changed_fixture_or_key')
 if 'ended' in state:
  print('previousRun',label,state['ok'],flush=True)
  return 0 if state['ok'] else 3
 for w in state['waves']:
  if w.pop('pending',False):
   w.update(interrupted=True,codes={'unknown':w['count']})
 def save():
  t.ecs.atomic_private(path,json.dumps(state))
  t.ecs.atomic_private(out,json.dumps({k:v for k,v in state.items() if k!='slots'}))
 save()
 measured=False
 accepted={}
 def wave(idx,step,retry=0):
  nonlocal measured
  entry=dict(step=step,attempt=retry+1,count=len(idx),pending=True)
  state['waves'].append(entry)
  save()
  gate=threading.Barrier(len(idx),timeout=20)
  def go(i):
   gate.wait()
   start=time.perf_counter()
   try:controlled(buyers[i],slots[i],step);code='ok'
   except Exception as ex:code=t.error(ex)
   return start,time.perf_counter(),code
  probe=None
  if label=='d' and step=='cancel' and retry==0:
   require(list(idx)==list(range(50)),'partial_first_cancel')
   probe=CancelTiming(db,slots)
   probe.thread.start()
  with ThreadPoolExecutor(max_workers=len(idx)) as pool:rows=list(pool.map(go,idx))
  m=sorted(round((b-a)*1000,2) for a,b,_ in rows)
  w=dict(step=step,attempt=retry+1,count=len(idx),peak=max(sum(a<=v<b for a,b,c in rows) for v,_,_ in rows),p50=m[math.ceil(.5*len(idx))-1],p95=m[math.ceil(.95*len(idx))-1],p99=m[math.ceil(.99*len(idx))-1],max=m[-1],totalMs=round(1000*(max(b for a,b,c in rows)-min(a for a,b,c in rows)),2),codes=dict(collections.Counter(c for a,b,c in rows)))
  if step!='refundReady' and (w['count']!=1 or 'ok' not in w['codes']):print(n,json.dumps(w),flush=True)
  if label=='d' and step in ('refundReady','refund','closed') and state.get('cancelProbe'):
   # These timestamps include the script's controlled pauses. They are not provider SLA measurements.
   for i,(_,done,code) in zip(idx,rows):
    row=state['cancelProbe']['series'][i]
    if 'acceptedMs' in row and code=='ok' and measured:
     row[step+'AfterAcceptanceMs']=round((done-accepted[i])*1000,2)
  if step=='refundReady':
   w['referenceKnown']=sum('refund' in slots[i] for i in idx)
  entry.update(w,pending=False)
  save()
  if probe:
   timing=probe.finish(rows)
   state['cancelProbe']=timing
   accepted.update({i:end for i,(_,end,code) in enumerate(rows) if code=="ok"})
   measured=True
   save()
   print('D probe',json.dumps({k:v for k,v in timing.items() if k!='series'}),flush=True)
 for step in STEPS:
  if not any(step not in s['completed'] for s in slots):
   if step=='submit' and 'stockAtsubmit' not in state and not any('payment' in s['completed'] for s in slots):
    state['stockAtsubmit']=qty_check(db);save()
   continue
  resumed=any(w['step']==step for w in state['waves'])
  if step=='cancel':time.sleep(10)
  if step=='refundReady' and not measured:time.sleep(8)
  for retry in range(int(resumed),28 if step=='refundReady' else 7):
   indices=[i for i,s in enumerate(slots) if step not in s['completed']]
   if not indices:break
   if retry:time.sleep(min(6,1+retry))
   width=10 if retry else (min(n,30) if step in ('paidCheck','closed','refundReady','paymentReady') else n)
   if step=='refundReady':width=min(width,12)
   if retry and step in ('submit','cancel'):width=1
   if step=='cancel' and label!='d':width=min(width,5)
   for start in range(0,len(indices),width):
    if step=='submit' and retry==0:state['pre']=diag(db)
    wave(indices[start:start+width],step,retry)
    if step=='submit' and retry==0:
     state['post']=diag(db)
     state['submitDelta']=difference(state['pre'],state['post'])
     save()
  if not all(step in s['completed'] for s in slots):
   state.update(unresolved=step,ok=False)
   save()
   print('HOLD',label,step,flush=True)
   return 2
  state.pop('unresolved',None)
  for field in ('quote','order','group','trade','attempt','refund'):
   present=[s[field] for s in slots if field in s]
   require(len(set(present))==len(present),'repeated_'+field)
  print('complete',step,n,flush=True)
  if step in ['submit','payment','refund']:
   state['stockAt'+step]=qty_check(db);save()
  time.sleep(.6)
 for _ in range(30):
  state['stockAfter']=qty_check(db)
  state['ledger']=ledger(db,slots)
  if state['stockAfter']==full and state['ledger']['settled'] and state['ledger']['rewardsReversed']:break
  time.sleep(1)
 state.update(ended=time.strftime('%FT%T%z'),closed=sum('result' in s for s in slots),paidFee=sum(s['result']['paidFee'] for s in slots),refundedFee=sum(s['result']['refundedFee'] for s in slots),marketing=dict(collections.Counter(s['result']['marketing'] for s in slots)))
 state['delta']=difference(state['before'],diag(db))
 first = [w for w in state['waves'] if w['attempt']==1 and w['step'] in WRITES]
 state['first'] = {step:dict(requests=sum(w['count'] for w in first if w['step']==step),
                             ok=sum(w['codes'].get('ok',0) for w in first if w['step']==step),
                             peak=max((w.get('peak',0) for w in first if w['step']==step),default=0))
                   for step in WRITES}
 state['retries'] = {step:sum(w['count'] for w in state['waves'] if w['step']==step and w['attempt']>1)
                     for step in WRITES}
 lookups=[w for w in state['waves'] if w['step']=='refundReady' and w['attempt']==1]
 state['firstRefundLookup']=dict(checked=sum(w['count'] for w in lookups),
          referenceKnown=sum(w.get('referenceKnown',0) for w in lookups),
          controlReady=sum(w['codes'].get('ok',0) for w in lookups),
          waiting=sum(w['codes'].get('waiting_refund',0) for w in lookups))
 state['ledgerOK'] = (state['stockAfter']==full and state.get('stockAtsubmit')==
                      [150,600-n,n,600,600-n,n,600,n] and state['ledger']['settled']
                      and state['paidFee']==state['refundedFee']==n*PRICE and state['closed']==n)
 state['ok'] = (state['ledgerOK'] and state['ledger']['rewardsReversed']
                and all(x['ok']==x['requests']==n for x in state['first'].values())
                and state['first']['submit']['peak']==n
                and (label!='d' or (state['first']['cancel']['peak']==n
                    and state.get('cancelProbe',{}).get('at8s') is not None and not state['cancelProbe']['error']))
                and not any(state['delta'].values()) and 'submitDelta' in state
                and not any(state['submitDelta'].values()))
 save()
 print(json.dumps({k:state[k] for k in ('label','ok','ledgerOK','ledger','first','retries',
                                         'delta','firstRefundLookup','closed','paidFee','refundedFee')}),flush=True)
 return 0 if state['ok'] else 3


if __name__=='__main__':
 label, = sys.argv[1:]
 offset,n = GROUPS[label]
 with goods.locked() as db:
  with u.sessions(n,offset=offset) as buyers:
   result=run(db,label,buyers)
 raise SystemExit(result)
