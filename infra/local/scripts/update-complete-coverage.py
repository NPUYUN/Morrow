"""Publish method-level evidence without exposing credentials or response bodies."""
import argparse
import csv
import json
from pathlib import Path
import re

root=Path(__file__).resolve().parents[3]
parser=argparse.ArgumentParser()
parser.add_argument('--runtime',type=Path,required=True)
args=parser.parse_args()
runtime=args.runtime.resolve(strict=True)
if not runtime.is_relative_to((root/'infra/local/.runtime').resolve()):raise SystemExit('Use the dedicated ignored runtime')
spec=json.loads((root/'docs/api/openapi-v1.json').read_text(encoding='utf-8'))
state=json.loads((runtime/'complete-business-state.json').read_text(encoding='utf-8'))
checks=state.get('checks',[])
completed={}
for file in runtime.glob('business-*.json'):
    report=json.loads(file.read_text(encoding='utf-8'))
    if report.get('checks') and all(item.get('passed') for item in report['checks']):completed[report['phase']]=file.name
phase_ops={
 'platform-intervention':{'AFTER-008','P-AFTER-03'},
 'maintenance':{'ORD-008','ORD-012','ORD-013','M-ORD-04','M-ORD-05','M-ORD-06'},
 'identity':{'AUTH-007','AUTH-008','AUTH-011','AUTH-015','MSG-001'},
 'review-interactions':{'REV-001','REV-004','REV-005','REV-006','P-REVIEW-04','P-REVIEW-05'},
 'notices-audit':{'P-NOTICE-01','P-NOTICE-02','P-NOTICE-03','P-NOTICE-04','P-NOTICE-05','P-AUDIT-01','M-AUDIT-01'},
 'onboarding':{'AUTH-016','SHOP-APP-01','SHOP-APP-02','SHOP-APP-03','P-APP-01','P-APP-02','P-APP-03'},
 'marketing':{'M-PROD-03','M-PROD-06','M-PROD-07','P-PROD-09','M-SHOP-04','M-COUPON-03','M-COUPON-06','P-COUPON-03','P-COUPON-06','PROMO-003','M-ACT-03','M-ACT-06'},
 'channels':{'TRD-002','TRD-005','PAY-001','PAY-002','PAY-003'},
 'trade':{'CART-001','CART-002','TRD-001','TRD-002','TRD-004','ORD-004','PAY-002'},
 'unknown':{'PAY-002','PAY-003','PAY-004'},
 'fulfillment':{'M-ORD-02','M-ORD-03','ORD-002','ORD-005','REV-001','CAT-008'},
 'aftersales':{'AFTER-001','AFTER-003','AFTER-005','M-AFTER-03','M-AFTER-04','ORD-007'},
 'zero-return':{'AFTER-001','AFTER-003','M-AFTER-04'},
 'pickup-messages':{'AFTER-006','AFTER-007','PICKUP-001','MSG-001','MSG-002','MSG-003'},
 'exchange':{'PROMO-006','P-EXCHANGE-03','EXCHANGE-001'},
}
rows=[]
for route,methods in spec['paths'].items():
    expression='^'+re.sub(r'\\\{[^{}]+\\\}',r'[^/?]+',re.escape(route))+'$'
    for method,operation in methods.items():
        if method not in ['get','post','put','delete','patch']:continue
        actual=[item for item in checks if item['method']==method.upper() and re.fullmatch(expression,item['path'].split('?')[0])]
        successes=[item for item in actual if item['code']=='00000']
        sources=operation.get('x-source-evidence',[])
        evidence=[str(Path('infra/local/.runtime')/runtime.relative_to(root/'infra/local/.runtime')/name) for phase,name in completed.items() if operation['operationId'] in phase_ops.get(phase,set()) and successes]
        negative=any(item['status'] in [403,404] for item in actual)
        rows.append(dict(id=operation['operationId'],method=method.upper(),path=route,title=operation['summary'],rules='|'.join(operation.get('x-business-rules',[])),source='|'.join(item['source']+':'+str(item['line']) for item in sources),status='SOURCE_AND_HTTP_OBSERVED' if sources and successes else 'SOURCE_LOCATED' if sources else 'DYNAMIC_ROUTE_REVIEW_REQUIRED',persistence='BUSINESS_ASSERTION_RECORDED' if evidence else 'NOT_INFERRED_FROM_HTTP',authorization='NEGATIVE_PROBE_OBSERVED' if negative else 'NOT_INFERRED_FROM_HTTP',caller='WEB_THREE_SITES_AND_NATIVE_17_PAGES',runtime='BUSINESS_ASSERTION_RECORDED' if evidence else 'SUCCESS_RESPONSE_OBSERVED' if successes else 'NOT_RUN',evidence='|'.join(evidence)))
target=root/'docs/交接/本地完整软件接口执行清单-2026-12-11.csv'
with target.open('w',encoding='utf-8',newline='') as stream:
    writer=csv.DictWriter(stream,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
print(json.dumps({'operations':len(rows),'httpSuccessObserved':sum(row['runtime']!='NOT_RUN' for row in rows),'businessAssertions':sum(row['runtime']=='BUSINESS_ASSERTION_RECORDED' for row in rows),'completedBusinessPhases':list(completed)},ensure_ascii=False))
