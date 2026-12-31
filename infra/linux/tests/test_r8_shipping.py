"""Offline state-machine tests; never import the cloud runtime or access a DB."""
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import time
from types import SimpleNamespace
import unittest

SCRIPT=Path(__file__).resolve().parents[1]/'run_r8_shipping.py'
sys.path.insert(0,str(SCRIPT.parent))


def module():
    spec=importlib.util.spec_from_file_location('r8_shipping_offline',SCRIPT)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value);return value


class ShippingDriverGates(unittest.TestCase):
    def fixture(self,m,folder,rejected='HTTP_409_ORDER_STATE_CONFLICT_no_retry',deadlocks=0):
        class Failure(Exception):pass
        class Actor:
            def __init__(self,*args):pass
            def check_reply(self,*args):pass
        def request(token,path,body,key):
            time.sleep(.02)
            if path.endswith('/cancel-paid'):raise Failure(rejected)
            return dict(orderId=body['orderId'],shopId='9910000000001',status=3)
        m.ROOT=Path(folder)
        m.T=SimpleNamespace(Failure=Failure,ident=str,PRICE=19900,Batch=Actor,request=request,
            ecs=SimpleNamespace(atomic_private=lambda p,s:p.write_text(s,encoding='utf8')))
        m.G=SimpleNamespace(shop=9910000000001)
        before=dict(deadlocks=0,timeouts=0,insertErrors=0,pointsErrors=0,addressErrors=0,priceErrors=0)
        m.C=SimpleNamespace(diag=lambda db:dict(before,deadlocks=deadlocks),
            difference=lambda a,b:{k:b[k]-v for k,v in a.items()})
        m.bind_common()
        slots=[];buyers=[]
        for i in range(m.COUNT):
            key='cloud-'+f'{i:032x}'
            slots.append(dict(index=i,n=i+1,sku=str(m.BASE+501+i),uid=str(3000+i),order=str(4000+i),
                keys={'cancel':key},applyKey=key,reviewKey=key,shipKey=key,returnKey=key,inspectKey=key,
                writes={'cancel':dict(path='orders/'+str(4000+i)+'/cancel-paid',body={},key=key)},
                mixedWrites={'shipment':dict(path='m/order/delivery',body={'orderId':str(4000+i)},key=key)}))
            buyers.append(dict(token='synthetic-token'))
        return dict(schema=m.SCHEMA,release=m.RELEASE,offset=m.OFFSET,n=m.COUNT,slots=slots,
            status='READY',phase='prepare',waves=[],errors=[],metricsBefore=before),buyers

    def test_one_winner_per_order_with_real_overlap_and_private_public_result(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);m.race(state,buyers,None,'merchant-token')
            self.assertTrue(state['raceOk']);self.assertEqual('RACED',state['status'])
            wave=state['waves'][0]
            self.assertEqual((20,10,10),(wave['requests'],wave['overlap'],wave['peakOrders']))
            self.assertEqual({'shipment':10},wave['winners'])
            public=json.loads((Path(folder)/m.RESULT_NAME).read_text())
            self.assertNotIn('slots',public);self.assertNotIn('synthetic-token',json.dumps(public))
            self.assertFalse(public['ok'])
            with self.assertRaisesRegex(RuntimeError,'RACE_ALREADY_RUN'):m.race(state,buyers,None,'merchant-token')

    def test_server_failure_is_not_an_acceptable_losing_request(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder,rejected='HTTP_500_SERVICE_UNAVAILABLE_retry')
            m.race(state,buyers,None,'merchant-token')
            self.assertFalse(state['raceOk']);self.assertEqual('HOLD',state['status'])

    def test_aftersale_errors_are_not_normal_shipping_competition_rejections(self):
        m=module()
        for name in ['ORDER_STATE_CONFLICT','VERSION_CONFLICT']:
            self.assertTrue(m.rejection('business_'+name))
            self.assertTrue(m.rejection('HTTP_409_'+name+'_no_retry'))
        for name in ['REFUND_QUANTITY_EXCEEDED','AFTERSALE_INELIGIBLE','AFTERSALE_STATE_CONFLICT']:
            self.assertFalse(m.rejection('business_'+name))
            self.assertFalse(m.rejection('HTTP_409_'+name+'_no_retry'))
        for code in ['HTTP_500_VERSION_CONFLICT_retry','HTTP_429_RATE_LIMITED_retry','TimeoutError']:
            self.assertFalse(m.rejection(code))
        for code in ['HTTP_422_REFUND_QUANTITY_EXCEEDED_no_retry','HTTP_409_AFTERSALE_INELIGIBLE_no_retry']:
            with tempfile.TemporaryDirectory() as folder:
                state,buyers=self.fixture(m,folder,rejected=code)
                m.race(state,buyers,None,'merchant-token')
                self.assertFalse(state['raceOk']);self.assertEqual('HOLD',state['status'])

    def test_new_deadlock_prevents_clean_verdict(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder,deadlocks=1);m.race(state,buyers,None,'merchant-token')
            self.assertFalse(state['raceOk']);self.assertEqual(1,state['delta']['deadlocks'])

    def test_test_tracking_is_unique_and_obeys_existing_dictionary(self):
        m=module();pattern=r'^MORROWTEST[0-9]{12,30}$'
        ids=[m.tracking(pattern,i,r) for i in range(10) for r in [False,True]]
        self.assertEqual(20,len(set(ids)))
        with self.assertRaisesRegex(RuntimeError,'EXPLICIT_SUPPORT'):m.tracking('^NO_NORMAL_MATCH$',0)

    def test_unknown_write_requires_explicit_resume_with_same_body_and_key(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);slot=state['slots'][0];seen=[]
            def request(token,path,body,key):
                seen.append((path,dict(body),key))
                if len(seen)==1:raise TimeoutError()
                return {'status':'WAIT_RETURN'}
            m.T.request=request
            args=(state,slot,'returnReview','merchant-token','m/aftersales/12/review',{'version':1,'decision':'APPROVE'},slot['reviewKey'])
            with self.assertRaises(TimeoutError):m.write_once(*args,False)
            with self.assertRaisesRegex(RuntimeError,'INSPECT_PRIOR_PENDING_INTENT'):m.write_once(*args,False)
            m.write_once(*args,True);self.assertEqual(seen[0],seen[1])
            self.assertNotIn('pending',state);m.write_once(*args,False);self.assertEqual(2,len(seen))

    def test_changed_pending_intent_is_rejected_before_send(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);slot=state['slots'][0]
            slot['mixedWrites']['returnReview']=dict(path='review',body={'version':1},key=slot['reviewKey'])
            with self.assertRaisesRegex(RuntimeError,'CHANGED_ORIGINAL_INTENT'):
                m.write_once(state,slot,'returnReview','token','review',{'version':2},slot['reviewKey'],True)


if __name__=='__main__':unittest.main()
