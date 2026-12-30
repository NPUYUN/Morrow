"""Read-only order checks for an already settled R5 checkout group, with synthetic sessions."""
import sys
import os
import cloud_r5p_checkout as c
import json,threading,math,time,collections,fcntl
from concurrent.futures import ThreadPoolExecutor
from cloud_r5p_checkout import u,r,goods,t,PRICE,PAY
def one(x,who,op):
 assert str(who['userId'])==x['uid']
 api=t.Batch({'MORROW_DEMO_SKU_ID':x['sku']},who['token'],dict(slots=[x]),lambda:None)
 if op=='detail':
  a=api.detail(x)
  assert a['status']==6 and a['isPayed']==1 and a['orderItems'][0]['refundedFee']==PRICE and a['actualTotal']==PRICE
 elif op=='refund':
  a=api.refund(x)
  assert a['status']=='SUCCEEDED' and a['marketingCompensationStatus'] in ('COMPLETED','NOT_REQUIRED')
 elif op=='attempt':
  a=api.get(PAY+'attempts/'+x['attempt'])
  assert a['mode']=='TEST' and a['status']=='SUCCEEDED' and a['paymentGroupId']==x['group'] and a['paidFee']==PRICE and a['attemptId']==x['attempt']
 elif op=='product':
  a=api.get('mall4cloud_product/ua/spu/prod_info?spuId='+str(int(x['sku'])-500))
  item,=a['skus']
  assert str(item['skuId'])==x['sku'] and item['stock']==4 and item['priceFee']==PRICE and a['saleStatus']=='ON_SALE'
 else:raise ValueError()


def run(label):
    offset,n = c.GROUPS[label]
    path=r/f'trade5-{label}.journal'
    u.private(path)
    a=json.loads(path.read_text())
    t.require(a.get('closed')==a['n']==n and a['label']==label and a['ledger']['settled'],
              'incomplete_checkout')
    slots=a['slots']
    t.require(len(slots)==len({s['order'] for s in slots})==n, 'wrong_order_count')
    out=r/f'result-readord5-{label}.json'
    t.require(not os.path.lexists(out), 'previous_read_check')
    results=[]
    with u.sessions(n,offset=offset) as users:
        t.require(all(s['uid']==b['userId'] and int(s['sku'])==goods.BASE+501+offset+i
                      for i,(s,b) in enumerate(zip(slots,users))), 'wrong_group')
        for op in ['product','detail','attempt','refund']:
            gate=threading.Barrier(n,timeout=15)
            def worker(i):
                gate.wait()
                t0=time.perf_counter()
                try:
                    one(slots[i],users[i],op)
                    code='ok'
                except Exception as ex:
                    code=t.error(ex)
                return t0,time.perf_counter(),code
            with ThreadPoolExecutor(max_workers=n) as pool:
                rows=list(pool.map(worker,range(n)))
            ms=sorted(round(1000*(b-a),2) for a,b,_ in rows)
            w=dict(step=op,count=n,peak=max(sum(a<=v<b for a,b,c in rows) for v,_,_ in rows),
                   codes=dict(collections.Counter(code for _,_,code in rows)),
                   p95=ms[math.ceil(n*.95)-1],p99=ms[math.ceil(n*.99)-1],max=ms[-1])
            results.append(w)
            t.ecs.atomic_private(out,json.dumps(results))
            print(json.dumps(w),flush=True)
            time.sleep(1)
    return 0 if all(w['codes']=={'ok':n} for w in results) else 3


if __name__=='__main__':
    label, = sys.argv[1:]
    with goods.locked():
        result=run(label)
    raise SystemExit(result)
