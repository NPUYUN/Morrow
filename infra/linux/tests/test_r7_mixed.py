"""Offline driver gates only. Does not import cloud runtime or contact a database."""
import importlib.util
import json
from pathlib import Path
import tempfile
import time
from types import SimpleNamespace
import unittest

SCRIPT=Path(__file__).resolve().parents[1]/'run_r7_mixed.py'


def module():
    spec=importlib.util.spec_from_file_location('r7_mixed_offline',SCRIPT)
    result=importlib.util.module_from_spec(spec);spec.loader.exec_module(result)
    return result


class MixedDriverGates(unittest.TestCase):
    def fixture(self,m,folder,rejected='HTTP_409_VERSION_CONFLICT_no_retry',deadlocks=0):
        class Failure(Exception):pass
        class Actor:
            def __init__(self,*args):pass
            def check_reply(self,*args):pass
        def request(token,path,body,key):
            time.sleep(.03)
            if path.endswith('/cancel-paid'):
                raise Failure(rejected)
            return dict(orderId=body['orderId'],shopId='9910000000001',status='PENDING_REVIEW',
                        refundGoodsFee=19900,refundFreightFee=0,aftersaleId=str(int(body['orderId'])+10000))
        m.ROOT=Path(folder)
        m.T=SimpleNamespace(Failure=Failure,ident=str,PRICE=19900,Batch=Actor,request=request,
            ecs=SimpleNamespace(atomic_private=lambda p,s:p.write_text(s,encoding='utf8')))
        m.G=SimpleNamespace(shop=9910000000001)
        before=dict(deadlocks=0,timeouts=0,insertErrors=0,pointsErrors=0,addressErrors=0,priceErrors=0)
        m.C=SimpleNamespace(diag=lambda db:dict(before,deadlocks=deadlocks),
            difference=lambda a,b:{k:b[k]-v for k,v in a.items()})
        slots=[]
        buyers=[]
        for i in range(m.COUNT):
            n=m.OFFSET+i
            key='cloud-'+f'{n:032x}'
            slots.append(dict(index=n,n=n+1,sku=str(m.BASE+501+n),uid=str(3000+n),order=str(4000+n),
                keys={'cancel':key},applyKey=key,reviewKey=key,
                writes={'cancel':dict(path='orders/'+str(4000+n)+'/cancel-paid',body={},key=key)},
                mixedWrites={'application':dict(path='aftersales',body={'orderId':str(4000+n)},key=key)}))
            buyers.append(dict(token='synthetic-token'))
        state=dict(schema=m.SCHEMA,release=m.RELEASE,offset=m.OFFSET,n=m.COUNT,slots=slots,
                   status='READY',phase='prepare',waves=[],errors=[],metricsBefore=before)
        return state,buyers

    def test_mixed_race_requires_one_valid_winner_and_actual_overlap(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder)
            m.race(state,buyers,None)
            self.assertEqual('RACED',state['status'])
            self.assertTrue(state['raceOk'])
            self.assertEqual(10,state['waves'][0]['overlap'])
            self.assertEqual(10,state['waves'][0]['peakOrders'])
            self.assertEqual({'application':10},state['waves'][0]['winners'])
            result=json.loads((Path(folder)/m.RESULT_NAME).read_text())
            self.assertNotIn('slots',result)
            self.assertNotIn('synthetic-token',json.dumps(result))
            self.assertFalse(result['ok']) # a race is not final settlement
            with self.assertRaisesRegex(RuntimeError,'RACE_ALREADY_RUN'):
                m.race(state,buyers,None)

    def test_system_failure_is_not_treated_as_valid_business_rejection(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder,rejected='HTTP_500_SERVICE_UNAVAILABLE_retry')
            m.race(state,buyers,None)
            self.assertEqual('HOLD',state['status'])
            self.assertFalse(state['raceOk'])
            self.assertEqual(20,len(state['waves'][0]['ms']))
            self.assertTrue((Path(folder)/m.JOURNAL_NAME).is_file())

    def test_database_deadlock_prevents_a_clean_race_verdict(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder,deadlocks=1)
            m.race(state,buyers,None)
            self.assertEqual('HOLD',state['status'])
            self.assertFalse(state['raceOk'])
            self.assertEqual(1,state['delta']['deadlocks'])

    def test_explicit_resume_keeps_same_original_pending_operation(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder)
            slot=state['slots'][0]
            m.pending(state,slot,'submit',False)
            with self.assertRaisesRegex(RuntimeError,'INSPECT_PRIOR_PENDING_INTENT'):
                m.pending(state,slot,'submit',False)
            with self.assertRaisesRegex(RuntimeError,'INSPECT_PRIOR_PENDING_INTENT'):
                m.pending(state,slot,'refund',True)
            m.pending(state,slot,'submit',True)
            self.assertEqual({'n':slot['n'],'step':'submit'},state['pending'])

    def test_only_known_rejections_are_allowed(self):
        m=module()
        self.assertTrue(m.rejection('HTTP_409_REFUND_QUANTITY_EXCEEDED_no_retry'))
        self.assertFalse(m.rejection('HTTP_429_RATE_LIMITED_retry'))
        self.assertFalse(m.rejection('HTTP_500_VERSION_CONFLICT_retry'))
        self.assertFalse(m.rejection('TimeoutError'))

if __name__=='__main__':unittest.main()
