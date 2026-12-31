"""Offline shipment-lead timing and isolation tests. No network or cloud runtime."""
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import time
from types import SimpleNamespace
import unittest

SCRIPT=Path(__file__).resolve().parents[1]/'run_r8_shipping_lead.py'
sys.path.insert(0,str(SCRIPT.parent))


def module():
    spec=importlib.util.spec_from_file_location('r8_shipping_lead_offline',SCRIPT)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value);return value


class LeadDriverGates(unittest.TestCase):
    def fixture(self,m,folder,winner='shipment'):
        # Python 3.10 on Windows uses a 15.625 ms GetTickCount64 monotonic
        # clock. Use its high-resolution monotonic performance counter for
        # the real 20 ms delay assertion; the Linux runtime clock is unchanged.
        m.time=SimpleNamespace(monotonic=time.perf_counter,sleep=time.sleep,
            strftime=time.strftime,gmtime=time.gmtime)
        class Failure(Exception):pass
        class Actor:
            def __init__(self,*args):pass
            def check_reply(self,*args):pass
        def request(token,path,body,key):
            time.sleep(.08)
            cancel=path.endswith('/cancel-paid')
            if cancel==(winner=='shipment'):raise Failure('HTTP_409_ORDER_STATE_CONFLICT_no_retry')
            return dict(orderId=body['orderId'],shopId='9910000000001',status=3)
        m.configure();s=m.S;s.ROOT=Path(folder)
        s.T=SimpleNamespace(Failure=Failure,ident=str,PRICE=19900,Batch=Actor,request=request,
            ecs=SimpleNamespace(atomic_private=lambda p,v:p.write_text(v,encoding='utf8')))
        s.G=SimpleNamespace(shop=9910000000001)
        before=dict(deadlocks=0,timeouts=0)
        s.C=SimpleNamespace(diag=lambda db:dict(before),difference=lambda a,b:{k:b[k]-v for k,v in a.items()})
        s.bind_common();slots=[];buyers=[]
        for i in range(m.COUNT):
            index=m.OFFSET+i;key='cloud-'+f'{index:032x}';order=str(4000+index)
            slots.append(dict(index=index,n=index+1,sku=str(s.BASE+501+index),uid=str(3000+index),order=order,
                keys={'cancel':key},applyKey=key,reviewKey=key,shipKey=key,returnKey=key,inspectKey=key,
                writes={'cancel':dict(path='orders/'+order+'/cancel-paid',body={'orderId':order},key=key)},
                mixedWrites={'shipment':dict(path='m/order/delivery',body={'orderId':order},key=key)}))
            buyers.append(dict(token='synthetic-token'))
        return dict(schema=m.SCHEMA,release=s.RELEASE,offset=m.OFFSET,n=m.COUNT,slots=slots,
            campaign=m.CAMPAIGN,controlledCancelDelayMs=20,status='READY',phase='prepare',waves=[],errors=[],metricsBefore=before),buyers

    def test_shipment_lead_has_20_real_requests_and_observed_delay(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);m.race(state,buyers,None,'merchant-token')
            self.assertTrue(state['raceOk']);self.assertTrue(state['shipmentWinnerObserved'])
            self.assertEqual('COVERED',state['coverageStatus']);wave=state['waves'][0]
            self.assertEqual((20,10,10),(wave['requests'],wave['overlap'],wave['peakOrders']))
            self.assertTrue(wave['requestIntervalsExcludeControlledDelay'])
            self.assertTrue(all(v>=19 for v in wave['observedPreRequestDelayMs']['cancel']))
            self.assertEqual({'shipment':10},wave['winners'])
            public=json.loads((Path(folder)/m.RESULT_NAME).read_text())
            self.assertFalse(public['ok']);self.assertNotIn('slots',public)
            self.assertEqual('shipment-lead',public['campaign'])
            self.assertFalse((Path(folder)/'result-r8-shipping-cancel.json').exists())

    def test_no_shipment_winner_does_not_pass_branch_coverage(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder,winner='cancel');m.race(state,buyers,None,'merchant-token')
            self.assertTrue(state['raceOk']);self.assertEqual('RACED',state['status'])
            self.assertFalse(state['shipmentWinnerObserved']);self.assertEqual('NOT_COVERED',state['coverageStatus'])
            state.update(status='PASS',settled=True)
            self.assertFalse(m.public(state)['ok'])

    def test_delay_does_not_inflate_actual_overlap(self):
        m=module();replies=[]
        for i in range(m.COUNT):
            replies += [(i,'cancel',10,10.020,10.030,'ok',None),(i,'shipment',10,10,10.005,'ok',None)]
        wave=m.timing(replies)
        self.assertEqual(0,wave['overlap']);self.assertEqual(10,wave['peakOrders'])
        self.assertEqual([10.0,5.0]*10,wave['ms'])

    def test_missing_delay_is_rejected_instead_of_relabelled(self):
        m=module();replies=[]
        for i in range(m.COUNT):
            replies += [(i,'cancel',10,10.001,10.030,'ok',None),(i,'shipment',10,10,10.030,'ok',None)]
        with self.assertRaisesRegex(RuntimeError,'CANCEL_DELAY_NOT_OBSERVED'):m.timing(replies)

    def test_campaign_ids_and_tracking_do_not_overlap_first_campaign(self):
        m=module();before=SCRIPT.with_name('run_r8_shipping.py').read_bytes();m.configure()
        self.assertEqual((10,10),(m.S.OFFSET,m.S.COUNT))
        self.assertNotEqual('r8-shipping-cancel.journal',m.S.JOURNAL_NAME)
        self.assertNotEqual('result-r8-shipping-cancel.json',m.S.RESULT_NAME)
        pattern=r'^MORROWTEST[0-9]{12,30}$'
        old={m._BASE_TRACKING(pattern,i,r) for i in range(10) for r in [False,True]}
        lead={m.S.tracking(pattern,i,r) for i in range(10) for r in [False,True]}
        self.assertEqual(20,len(lead));self.assertFalse(old&lead)
        self.assertEqual(before,SCRIPT.with_name('run_r8_shipping.py').read_bytes())

    def test_wrong_campaign_metadata_is_rejected(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);state['controlledCancelDelayMs']=0
            with self.assertRaisesRegex(RuntimeError,'WRONG_SHIPMENT_LEAD_CAMPAIGN'):m.scope(state)

    def test_fresh_campaign_uses_user_offsets_ten_through_nineteen(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,buyers=self.fixture(m,folder);s=m.S;seen=[]
            def slot(buyer,index):
                seen.append(index);key='cloud-'+f'{index:032x}'
                return dict(n=index+1,index=index,uid=buyer['userId'],sku=str(s.BASE+501+index),
                    keys={'cancel':key},writes={},completed=[])
            s.C.slot=slot;s.C.key=lambda:'cloud-'+'a'*32
            s.T.demo=SimpleNamespace(sql=lambda db,q:'0\n0\n10')
            s.test_carrier=lambda db:('MORROW_LOCAL_TEST',r'^MORROWTEST[0-9]{12,30}$')
            buyers=[dict(userId=str(3010+i),addrId=str(7010+i)) for i in range(10)]
            result=m.fresh(None,buyers)
            self.assertEqual(list(range(10,20)),seen)
            self.assertEqual([str(s.BASE+511+i) for i in range(10)],[x['sku'] for x in result['slots']])
            self.assertEqual('shipment-lead',result['campaign']);self.assertEqual(20,result['controlledCancelDelayMs'])
            self.assertTrue((Path(folder)/m.JOURNAL_NAME).exists())


if __name__=='__main__':unittest.main()
