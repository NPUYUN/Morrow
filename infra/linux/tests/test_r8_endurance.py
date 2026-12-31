"""Offline driver invariants. No cloud runtime, network or real database."""
import importlib.util
import json
from pathlib import Path
import sqlite3
import tempfile
from types import SimpleNamespace
import unittest


def module():
    path=Path(__file__).resolve().parents[1]/'run_r8_endurance.py'
    spec=importlib.util.spec_from_file_location('endurance_offline',path)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value)
    return value


class EnduranceGates(unittest.TestCase):
    def fixture(self,m,folder,request=lambda *args:{}):
        class Failure(Exception):pass
        m.ROOT=Path(folder)
        m.T=SimpleNamespace(Failure=Failure,PRICE=19900,ORDER='order/',PAY='pay/',request=request,
                            ecs=SimpleNamespace(atomic_private=lambda p,s:p.write_text(s,encoding='utf8')))
        m.G=SimpleNamespace(shop=9910000000001)
        cfg=m.configuration('pilot',1,0)
        state=dict(schema=m.SCHEMA,release=m.RELEASE,config=cfg,clients=[dict(index=49,uid='1001',address='2001',sku=str(m.BASE+550))],
                   cycles=[],status='RUNNING',startedUtc='2026-12-31T00:00:00Z',errors=[],observations=[],resources=[],metricsBefore={'deadlocks':0})
        slot=dict(n=50,index=49,uid='1001',address='2001',sku=str(m.BASE+550),cycle=1,file=m.filename('pilot',49,1),
                  writes={},completed=[],keys={name:'cloud-'+f'{i:032x}' for i,name in enumerate(['quote','submit','attempt','payment','cancel','refund'])})
        return state,slot

    def test_configuration_has_disjoint_pilot_and_bounded_endurance(self):
        m=module()
        self.assertEqual(49,m.configuration('pilot',1,0)['offset'])
        self.assertEqual(50,m.configuration('endurance',20,600)['offset'])
        self.assertEqual(30,m.configuration('endurance',20,600)['maxCyclesPerClient'])
        for args in [('pilot',20,600),('endurance',1,600),('endurance',20,35),('endurance',True,600)]:
            with self.assertRaises(RuntimeError):m.configuration(*args)

    def test_cycle_paths_cannot_select_other_groups_or_escape_runtime(self):
        m=module()
        self.assertEqual('r8-endurance-endurance-069-030.journal',m.filename('endurance',69,30))
        for args in [('pilot',50,1),('endurance',49,1),('endurance',70,1),('endurance',50,61),('../escape',50,1)]:
            with self.assertRaises(RuntimeError):m.filename(*args)

    def test_write_is_durable_before_network_and_unknown_does_not_retry(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            calls=[]
            def request(token,path,body,key):
                persisted=json.loads((Path(folder)/slot['file']).read_text())
                self.assertEqual('PENDING',persisted['writes']['submit']['state'])
                self.assertEqual(body,persisted['writes']['submit']['body'])
                self.assertEqual(key,persisted['writes']['submit']['key'])
                calls.append((path,body,key));raise TimeoutError('uncertain')
            state,slot=self.fixture(m,folder,request)
            with self.assertRaises(TimeoutError):m.post(state,slot,{'token':'never-public'},'submit','order/submit',{'quoteId':'original'},lambda r:None)
            with self.assertRaisesRegex(RuntimeError,'EXPLICIT_RECOVERY'):
                m.post(state,slot,{'token':'never-public'},'submit','order/submit',{'quoteId':'original'},lambda r:None)
            self.assertEqual(1,len(calls))
            m.T.request=lambda token,path,body,key:(calls.append((path,body,key)) or {'accepted':True})
            m.post(state,slot,{'token':'never-public'},'submit','order/submit',{'quoteId':'original'},lambda r:self.assertTrue(r['accepted']),True)
            self.assertEqual(calls[0],calls[1])
            m.post(state,slot,{'token':'never-public'},'submit','order/submit',{'quoteId':'original'},lambda r:None)
            self.assertEqual(2,len(calls))

    def test_unknown_quote_is_not_silently_recreated_even_by_recover(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            m.intent(state,slot,'quote','quote',{'skuId':slot['sku']})
            with self.assertRaisesRegex(RuntimeError,'UNKNOWN_QUOTE'):
                m.post(state,slot,{},'quote','quote',{'skuId':slot['sku']},lambda r:None,True)

    def test_key_and_payload_never_change_after_an_intent(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            m.intent(state,slot,'submit','submit',{'quoteId':'one'})
            with self.assertRaisesRegex(RuntimeError,'IMMUTABLE_INTENT'):
                m.intent(state,slot,'submit','submit',{'quoteId':'two'})
            slot['writes']['submit']['key']='cloud-'+'f'*32
            with self.assertRaisesRegex(RuntimeError,'INTENT_KEY_CHANGED'):m.save_slot(state,slot)

    def test_resource_gate_needs_sustained_cpu_but_memory_is_immediate(self):
        m=module()
        sample=dict(cpu=94,memoryMiB=4096)
        self.assertIsNone(m.resource_reason([sample]*9))
        self.assertEqual('SUSTAINED_CPU_OVER_93',m.resource_reason([sample]*10))
        self.assertIsNone(m.resource_reason([sample]*9+[dict(cpu=92,memoryMiB=4096)]))
        self.assertEqual('LOW_AVAILABLE_MEMORY',m.resource_reason([dict(cpu=5,memoryMiB=2047)]))

    def test_cycle_audit_does_not_mask_a_missing_zero_balance_account(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            slot.update(order='3001',group='group-1',attempt='attempt-1',refund='refund-1')
            rows=[[1,1]]*5+[[1,1,199,0],[1,0,0,0],[1,4,0,4]]
            m.T.demo=SimpleNamespace(sql=lambda db,q:'\n'.join('\t'.join(map(str,row)) for row in rows))
            self.assertTrue(m.cycle_audit(None,slot))
            rows[6]=[0,0,0,0]
            self.assertFalse(m.cycle_audit(None,slot))

    def test_multiple_cycles_per_user_are_audited_without_join_multiplication(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,_=self.fixture(m,folder)
            state['config']=m.configuration('endurance',5,600)
            state['clients']=[dict(index=i,uid=str(1000+i),address=str(2000+i),sku=str(m.BASE+501+i)) for i in range(50,55)]
            slots=[]
            for j in range(2):
                for client in state['clients']:
                    serial=len(slots)+1
                    slots.append(dict(client,closed=True,order=str(3000+serial),quote='q'+str(serial),group='g'+str(serial),attempt='a'+str(serial),refund='r'+str(serial)))
            m.all_slots=lambda state:slots
            n=10;fee=n*19900
            rows=[[n,n,n,fee],[n,n,0],[n,n,n,fee],[n,n,n,fee],[n,n,fee],[n,n],[n,n],[n,n,n*199,0],
                  [5,0,0,0],[n,0,n*199],[5,20,0,20],[0],[n]*5,[n,n,n]]
            m.T.demo=SimpleNamespace(sql=lambda db,q:'\n'.join('\t'.join(map(str,row)) for row in rows))
            self.assertTrue(m.ledger(state,None)['ok'])
            slots[-1]['refund']=slots[0]['refund']
            self.assertFalse(m.ledger(state,None)['ok'])

    def stock_semantics_fixture(self,m,folder):
        state,_=self.fixture(m,folder)
        state['cycles']=[dict(file=m.filename('pilot',49,1),index=49,cycle=1,status='CLOSED')]
        slot=dict(state['clients'][0],closed=True,order='3001',quote='q1',group='g1',attempt='a1',refund='r1')
        m.all_slots=lambda value:[slot]
        database=sqlite3.connect(':memory:')
        database.execute("ATTACH DATABASE ':memory:' AS mall4cloud_product")
        database.execute('CREATE TABLE mall4cloud_product.sku_stock_lock(order_id INTEGER,sku_id INTEGER,status INTEGER,count INTEGER)')
        database.execute('INSERT INTO mall4cloud_product.sku_stock_lock VALUES(?,?,?,?)',(3001,int(slot['sku']),1,1))
        def query(db,sql):
            # Run the actual ledger's stock SQL against rows bearing the real
            # mapper fields. Other service tables are fixed financial fixtures.
            statements=[s.strip() for s in sql.split(';') if 'FROM mall4cloud_product.sku_stock_lock' in s]
            self.assertEqual(2,len(statements))
            pending=list(database.execute(statements[0]).fetchone())
            history=list(database.execute(statements[1]).fetchone())
            rows=[[1,1,1,19900],[1,1,0],[1,1,1,19900],[1,1,1,19900],[1,1,19900],
                  [1,1],[1,1],[1,1,199,0],[1,0,0,0],[1,0,199],[1,4,0,4],pending,history,[1,1,1]]
            return '\n'.join('\t'.join(str(v) if v is not None else 'NULL' for v in row) for row in rows)
        m.T.demo=SimpleNamespace(sql=query)
        return state,database

    def test_consumed_stock_history_survives_refund_and_is_not_pending(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,database=self.stock_semantics_fixture(m,folder)
            try:
                report=m.ledger(state,None)
                self.assertTrue(report['ok'])
                self.assertEqual([0],report['activeStockLocks'])
                self.assertEqual([1,1,1,1,1],report['stockHistory'])
                # A real outstanding reservation is status 0 with positive count.
                database.execute('UPDATE mall4cloud_product.sku_stock_lock SET status=0')
                report=m.ledger(state,None)
                self.assertEqual([1],report['activeStockLocks'])
                self.assertFalse(report['checks']['activeStockLocks'])
                self.assertFalse(report['ok'])
                # count=0 is not pending, although it cannot replace the required
                # positive CONSUMED history of a completed financial cycle.
                database.execute('UPDATE mall4cloud_product.sku_stock_lock SET count=0')
                report=m.ledger(state,None)
                self.assertEqual([0],report['activeStockLocks'])
                self.assertFalse(report['checks']['stockHistory'])
                self.assertFalse(report['ok'])
            finally:database.close()

    def test_missing_duplicate_or_wrong_quantity_consumed_history_is_rejected(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,database=self.stock_semantics_fixture(m,folder)
            try:
                database.execute('UPDATE mall4cloud_product.sku_stock_lock SET count=2')
                self.assertFalse(m.ledger(state,None)['checks']['stockHistory'])
                database.execute('UPDATE mall4cloud_product.sku_stock_lock SET count=1')
                database.execute('INSERT INTO mall4cloud_product.sku_stock_lock SELECT * FROM mall4cloud_product.sku_stock_lock')
                report=m.ledger(state,None)
                self.assertEqual([0],report['activeStockLocks'])
                self.assertEqual([2,1,2,2,2],report['stockHistory'])
                self.assertFalse(report['ok'])
                database.execute('DELETE FROM mall4cloud_product.sku_stock_lock')
                self.assertFalse(m.ledger(state,None)['checks']['stockHistory'])
            finally:database.close()

    def test_public_output_has_metrics_but_never_client_keys_or_requests(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            state['cycles']=[dict(file=slot['file'],index=49,cycle=1,status='OPEN')]
            state['clients'][0]['token']='never-public'
            state['observations']=[dict(step='submit',ms=12,code='OK'),dict(step='submit',ms=30,code='TimeoutError')]
            result=m.public(state)
            self.assertEqual(1,result['operations']['submit']['passed'])
            self.assertEqual(30,result['operations']['submit']['p95Ms'])
            self.assertEqual(1,result['openCycles'])
            self.assertNotIn('never-public',json.dumps(result))
            self.assertNotIn('1001',json.dumps(result))
            self.assertFalse(result['ok'])

    def test_changed_fixture_cannot_be_saved_as_this_test(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            state['clients'][0]['sku']=str(m.BASE+501)
            with self.assertRaisesRegex(RuntimeError,'CLIENT_SCOPE_CHANGED'):m.save(state)

    def test_full_cycle_sends_each_financial_operation_once_and_can_be_read_again(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,slot=self.fixture(m,folder)
            calls=[]
            class Actor:
                def __init__(self,*args):pass
                def bind(self,s,k,v):s[k]=str(v)
                def check_control(self,s,name,r):
                    assert r['mode']=='TEST' and r['amountFee']==19900
                def check_reply(self,s,name,r):
                    if name=='cancel':assert r['orderId']=='3001'
                    else:assert r['status']=='SUCCEEDED' and r['version']==2
                def reconcile(self,s,name):
                    return {'version':2,'reason':'TEST'} if name=='payment' else {'closed':True}
                def refund(self,s):return None
            def request(token,path,body=None,key=None):
                if body is not None:
                    self.assertTrue(key.startswith('cloud-'));calls.append(path)
                if path.endswith('/quote'):
                    return dict(shops=[dict(shopId=str(m.G.shop),items=[dict(skuId=slot['sku'],count=1,availableStock=4,unitPriceFee=19900,itemTotalFee=19900)])],
                                goodsFee=19900,payableFee=19900,pointsFee=0,discountFee=0,freightFee=0,quoteId='quote-1')
                if path.endswith('/submit'):return dict(orders=[dict(orderId='3001',shopId=str(m.G.shop),payableFee=19900)],status='PENDING',payableFee=19900,tradeId='trade-1',paymentGroupId='group-1')
                if path=='pay/groups/group-1':return dict(paymentGroupId='group-1',orderIds=['3001'],tradeId='trade-1',currency='CNY',payableFee=19900,status='PENDING',channels=[dict(code='ALIPAY',mode='TEST',enabled=True)])
                if path.endswith('/attempts'):return dict(mode='TEST',channel='ALIPAY',paymentGroupId='group-1',attemptId='attempt-1')
                if path.endswith('/cancel-paid'):return dict(orderId='3001')
                return dict(mode='TEST',amountFee=19900,status='SUCCEEDED' if body else 'PENDING',version=2 if body else 1)
            m.T.request=request;m.T.Batch=Actor;m.T.poll=lambda read,done,code:read()
            m.refund_reference=lambda db,s:'refund-1';m.cycle_audit=lambda db,s:True
            m.cycle(state,slot,{'token':'test'},None)
            self.assertTrue(slot['closed']);self.assertEqual(6,len(calls));self.assertEqual(len(calls),len(set(calls)))
            m.cycle(state,slot,{'token':'test'},None,True)
            self.assertEqual(6,len(calls))


if __name__=='__main__':unittest.main()
