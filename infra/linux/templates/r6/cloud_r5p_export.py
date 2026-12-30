"""Export only R5 aggregate measurements. Never serialize journals or raw API data."""
import json
import re
import sys
import time
import cloud_r5p_checkout as c
from cloud_r5p_dupes import OFFSET as DUP_OFFSET, N as DUP_COUNT
from cloud_r5p_checkout import t, u, goods, r, require


def read(name):
    p=r/name
    u.private(p)
    return json.loads(p.read_text())


def run(db):
    state=u.read()
    with u.environment() as sql:
        users=u.execute('status',sql,db)
    report=dict(at=time.strftime('%FT%T%z'),mode='TEST',currency='CNY',unit='fen',
                candidate=goods.CANDIDATE,unitPrice=c.PRICE,users=users,addresses={},groups={},queries={},metrics=c.diag(db))
    for i in (1,2,3):
        for mode in ('','repair-'):
            name=f'result-r5-address-{mode}{i}.json'
            if (r/name).is_file():
                report['addresses'][mode+str(i)]=read(name)
    expected=[]
    for label,(offset,n) in c.GROUPS.items():
        name=f'result-trade5-{label}.json'
        if (r/name).is_file():
            report['groups'][label]=read(name)
            expected.extend(range(offset,offset+n))
        name=f'result-readord5-{label}.json'
        if (r/name).is_file():
            report['queries'][label]=read(name)
    if (r/'result-dupe5.json').is_file():
        report['dupes']=read('result-dupe5.json')
        expected.extend(range(DUP_OFFSET,DUP_OFFSET+DUP_COUNT))
    require(0 < len(expected) == len(set(expected)) <= 150, 'no_results_or_overlap')
    scope=[dict(uid=state['rows'][i]['userId'],sku=str(goods.BASE+501+i)) for i in expected]
    report['expected']=len(scope)
    report['ledger']=c.ledger(db,scope)
    report['inventory']=c.qty_check(db)
    report['goods']=read('load5-fixtures.json')['phase']
    ids=','.join(str(int(row['userId'])) for row in state['rows'])
    raw=t.demo.sql(db,f"""SELECT COUNT(*),SUM(status=1),SUM(status=0) FROM mall4cloud_product.spu
            WHERE spu_id BETWEEN {goods.BASE+1} AND {goods.BASE+150}
            AND shop_id={goods.shop} AND review_reason='MORROW-R5-TEST';
        SELECT COUNT(*), SUM(status='COMPLETED'), SUM(status='FAILED')
            FROM mall4cloud_order.checkout_submission WHERE user_id IN ({ids});
        SELECT COUNT(*),SUM(ledger_balance<>0 OR reserved_points<>0 OR available_points<>0)
            FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({ids});
        SELECT stock,lock_stock,actual_stock FROM mall4cloud_product.sku_stock WHERE sku_id=9910000000012;
    """)
    fields=('listings','submissions','allPoints','demoStock')
    report['checks']=dict(zip(fields,[[int(v) if v!='NULL' else 0 for v in line.split()] for line in raw.splitlines()]))
    q=report['checks']
    n=report['expected']
    report['settled']=(report['ledger']['settled'] and report['ledger']['rewardsReversed'] and report['inventory']==c.full
                       and users.get('outstanding',0)==0 and users.get('sessions')==0 and q['allPoints']==[150,0]
                       and q['demoStock']==[4,0,4] and q['submissions']==[n,n,0])
    report['retired']=(users['phase']=='disabled' and report['goods']=='retired' and q['listings']==[150,0,150])
    report['complete']=(n==150 and report['settled'] and 'dupes' in report and set(report['groups'])==set(c.GROUPS))
    report['cleanFirstWaves']=(report['complete'] and all(g.get('ok') for g in report['groups'].values()) and report['dupes'].get('ok') is True)
    # Settlement, first response, and shutdown are deliberately separate outcomes.
    text=json.dumps(report,ensure_ascii=False)
    require(not re.search(r'(?i)"(?:slots|rows|keys|token|accessToken|refreshToken|userId|phone|password|digest|writes|body|addrId|key)"\s*:|cloud-[a-f0-9]{32}',text),
            'private_report_field')
    t.ecs.atomic_private(r/'pressure-r5.json',text)
    print(json.dumps({k:report[k] for k in ('expected','settled','ledger','inventory','checks','retired','complete','cleanFirstWaves')}),flush=True)
    return 0 if report['settled'] else 3


if __name__=='__main__':
    with goods.locked(mounted=False) as db:
        result=run(db)
    raise SystemExit(result)
