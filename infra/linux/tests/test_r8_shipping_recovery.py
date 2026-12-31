"""Offline strict recovery checks. No actual cloud, SQL or business API calls."""
import copy
import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

SCRIPT=Path(__file__).resolve().parents[1]/'recover_r8_shipping_lead.py'
sys.path.insert(0,str(SCRIPT.parent))


def module():
    spec=importlib.util.spec_from_file_location('r8_shipping_recovery_offline',SCRIPT)
    value=importlib.util.module_from_spec(spec);spec.loader.exec_module(value);return value


class RecoveryGates(unittest.TestCase):
    def fixture(self,m,folder):
        s=m.S;m.L.configure();m.ROOT=Path(folder);s.ROOT=m.ROOT
        m.SOURCE=m.ROOT/'r8-shipping-lead.journal'
        m.FIRST_FAILURE=m.ROOT/'result-r8-shipping-lead-first-failure.json'
        m.AUTHORIZATION=m.ROOT/'r8-shipping-lead-quiescence.json'
        s.SCHEMA=m.SCHEMA;s.JOURNAL_NAME=m.JOURNAL_NAME;s.RESULT_NAME=m.RESULT_NAME
        s.scope=m.scope;s.save=m.save;s.public=m.public
        s.U=SimpleNamespace(private=lambda path:None)
        s.G=SimpleNamespace(shop=9910000000001)
        s.C=SimpleNamespace(diag=lambda db:{'deadlocks':0,'timeouts':0})
        s.T=SimpleNamespace(ident=str,PRICE=19900,ecs=SimpleNamespace(atomic_private=lambda p,v:p.write_text(v,encoding='utf8')))
        s.bind_common();slots=[]
        for index in range(10,20):
            key=lambda n:'cloud-'+f'{index*100+n:032x}'
            order=str(4010+index);uid=str(3010+index)
            body=dict(orderId=order,version=2,carrierCode='MORROW_LOCAL_TEST',trackingNumber=f'MORROWTEST{index:020d}')
            slots.append(dict(index=index,n=index+1,sku=str(s.BASE+501+index),uid=uid,order=order,
                attempt='attempt-'+str(index),group='group-'+str(index),address=str(7010+index),
                keys={'cancel':key(1),'refund':key(2)},applyKey=key(3),reviewKey=key(4),shipKey=key(5),returnKey=key(6),inspectKey=key(7),
                writes={'cancel':dict(path='mall4cloud_order/a/orders/'+order+'/cancel-paid',body=dict(version=2,reason='Morrow TEST'),key=key(1))},
                mixedWrites={'shipment':dict(path='mall4cloud_order/m/order/delivery',body=body,key=key(5))}))
        state=dict(schema=m.SCHEMA,sourceSchema='morrow-r8-shipping-lead-v1',release=s.RELEASE,offset=10,n=10,slots=slots,
            campaign='shipment-lead',controlledCancelDelayMs=20,raceOk=False,racePassed=False,status='RECOVERY_PLANNED',phase='init',
            waves=[dict(requests=20,codes={'TimeoutError':20})],recoveryErrors=[],financialReconciled=False,
            shipmentAudit=dict(rows=0,expected=0,exact=True))
        original=copy.deepcopy(state);original.update(schema='morrow-r8-shipping-lead-v1',status='HOLD')
        m.SOURCE.write_text(json.dumps(original),encoding='utf8');m.FIRST_FAILURE.write_text('{"ok":false}',encoding='utf8')
        state['sourceJournalSHA256']=m.digest(m.SOURCE.read_bytes());state['sourceFailureSHA256']=m.digest(m.FIRST_FAILURE.read_bytes())
        proof=dict(originalJournalSHA256=state['sourceJournalSHA256'],activeRelevantHandlers=0,activeGlobalTransactions=0,
            activeDatabaseTransactions=0,requestsQuiescent=True)
        m.AUTHORIZATION.write_text(json.dumps(proof),encoding='utf8')
        data={key:[] for key in ['ORDER','ITEM','PAY','SHIP','SHIP_OP','CANCEL_OP','AFTER','REFUND','LIVE']}
        for slot in slots:
            index=slot['index'];shipping=index in m.EXPECTED['shipment'];cancelled=index in m.EXPECTED['cancel']
            data['ORDER'].append(dict(id=slot['order'],uid=slot['uid'],shop=str(s.G.shop),status=3 if shipping else 2,version=3 if shipping or cancelled else 2,paid=1,total=19900))
            data['ITEM'].append(dict(order=slot['order'],uid=slot['uid'],sku=slot['sku'],count=1))
            data['PAY'].append(dict(id=slot['attempt'],uid=slot['uid'],group=slot['group'],status='SUCCEEDED',mode='TEST',channel='ALIPAY',currency='CNY',fee=19900))
            if shipping:
                b=slot['mixedWrites']['shipment']['body']
                h=m.digest((slot['order']+'\n'+b['carrierCode']+'\n'+b['trackingNumber']+'\n2').encode())
                data['SHIP'].append(dict(order=slot['order'],shop=str(s.G.shop),mode='TEST',carrier=b['carrierCode'],tracking=b['trackingNumber']))
                data['SHIP_OP'].append(dict(key=slot['shipKey'],shop=str(s.G.shop),actor='100',hash=h,status='SUCCEEDED',
                    result=json.dumps(dict(orderId=slot['order'],shopId=str(s.G.shop),status=3))))
            if cancelled:
                af=str(8010+index);op=slot['writes']['cancel'];path='/'+op['path']
                h=m.digest(('POST\n'+path+'\n2\nMorrow TEST').encode())
                data['CANCEL_OP'].append(dict(uid=slot['uid'],path=path,key=op['key'],hash=h,status='COMPLETED',result=json.dumps(dict(aftersaleId=af))))
                data['AFTER'].append(dict(id=af,order=slot['order'],uid=slot['uid'],shop=str(s.G.shop),type='REFUND_ONLY',status='REFUNDING',goods=19900,freight=0,refund=None,authorization='auth-'+str(index)))
        data['LIVE']=[dict(globalTransactions=0,branchTransactions=0,globalLocks=0,databaseTransactions=0,rowWaits=0,cancelMutex=0)]
        return state,data

    def test_classification_proves_five_shipments_three_cancels_two_untouched(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);m.snapshot=lambda state,db:copy.deepcopy(data)
            result=m.inspect(state,None)
            self.assertEqual(10,len(result));self.assertEqual({'shipment':5,'cancel':3,'untouched':2},state['classificationCounts'])
            self.assertFalse(state['raceOk']);self.assertFalse(state['racePassed'])
            self.assertEqual(5,sum(s['winner']=='shipment' for s in state['slots']))

    def test_committed_shipping_or_cancel_write_must_match_original_digest(self):
        for label in ['SHIP_OP','CANCEL_OP']:
            m=module()
            with tempfile.TemporaryDirectory() as folder:
                state,data=self.fixture(m,folder);data[label][0]['hash']='0'*64
                with self.assertRaisesRegex(RuntimeError,'OPERATION_NOT_CONFIRMED'):m.facts(state,data)

    def test_processing_original_operation_is_not_a_safe_untouched_order(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);data['CANCEL_OP'][0]['status']='PROCESSING'
            with self.assertRaisesRegex(RuntimeError,'CANCELLATION_OPERATION_NOT_CONFIRMED'):m.facts(state,data)

    def test_wrong_user_item_and_live_payment_never_recover(self):
        for label,key,value in [('ITEM','uid','99999'),('PAY','mode','LIVE'),('PAY','fee',20000)]:
            m=module()
            with tempfile.TemporaryDirectory() as folder:
                state,data=self.fixture(m,folder);data[label][0][key]=value
                with self.assertRaises(RuntimeError):m.facts(state,data)

    def test_missing_quiescence_or_changed_original_blocks_recovery(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);proof=json.loads(m.AUTHORIZATION.read_text());proof['activeRelevantHandlers']=1
            m.AUTHORIZATION.write_text(json.dumps(proof))
            with self.assertRaisesRegex(RuntimeError,'QUIESCENCE'):m.authorization(state)
            m.SOURCE.write_text('changed')
            with self.assertRaisesRegex(RuntimeError,'EVIDENCE_CHANGED'):m.source_unchanged(state)

    def test_seata_branch_or_global_lock_is_not_clear(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder)
            for key in ['globalTransactions','branchTransactions','globalLocks','databaseTransactions','rowWaits','cancelMutex']:
                altered=copy.deepcopy(data);altered['LIVE'][0][key]=1
                with self.assertRaisesRegex(RuntimeError,'STILL_ACTIVE'):m.live_clear(altered)

    def test_init_clones_original_without_modifying_source_or_claiming_race_pass(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);before=m.SOURCE.read_bytes();failure=m.FIRST_FAILURE.read_bytes()
            result=m.init()
            self.assertEqual(before,m.SOURCE.read_bytes());self.assertEqual(failure,m.FIRST_FAILURE.read_bytes())
            self.assertTrue((Path(folder)/m.JOURNAL_NAME).exists());self.assertFalse(result['raceOk'])
            result.update(status='RECOVERED',financialReconciled=True)
            public=m.public(result);self.assertFalse(public['ok']);self.assertFalse(public['racePassed']);self.assertTrue(public['financialReconciled'])
            self.assertNotIn('slots',public);self.assertNotIn('cloud-',json.dumps(public))
            self.assertEqual(dict(rowCount=0,expected=0,exact=True),public['shipmentAudit'])
            self.assertEqual(dict(rows=0,expected=0,exact=True),result['shipmentAudit'])

    def test_public_shipment_count_is_renamed_without_weakening_rows_guard(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder)
            state['shipmentAudit']=dict(rows=5,expected=5,exact=True)
            self.assertEqual(dict(rowCount=5,expected=5,exact=True),m.public(state)['shipmentAudit'])
            state['ledger']={'rows':[{'uid':'private-user'}]}
            with self.assertRaisesRegex(RuntimeError,'PRIVATE_RECOVERY_RESULT'):m.public(state)

    def test_unknown_new_recovery_write_requires_new_quiescence_attestation(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);state['pending']={'n':11,'step':'returnReview'};m.save(state)
            with self.assertRaisesRegex(RuntimeError,'FRESH_RECOVERY_REQUEST'):m.authorization(state,resuming=True)
            proof=json.loads(m.AUTHORIZATION.read_text());proof['recoveryRequestsQuiescent']=True
            m.AUTHORIZATION.write_text(json.dumps(proof));os.utime(m.AUTHORIZATION,(time.time()+.01,time.time()+.01))
            m.authorization(state,resuming=True)

    def test_hex_snapshot_preserves_nested_mysql_result_json_and_chinese(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder)
            nested=dict(orderId='4020',shopId='9910000000001',status=3,version=3,
                remarks='中文\\路径\\n保留"引号"\t换行\n')
            data['SHIP_OP'][0]['result']=json.dumps(nested,ensure_ascii=False)
            raw='\n'.join(label+'\t'+json.dumps(row,ensure_ascii=False).encode('utf8').hex().upper()
                for label,rows in data.items() for row in rows)
            queries=[]
            def sql(db,query):
                queries.append(query);return raw
            m.S.T.demo=SimpleNamespace(sql=sql)
            actual=m.snapshot(state,None)
            self.assertEqual({label:rows for label,rows in data.items() if rows},actual)
            self.assertEqual(nested,json.loads(actual['SHIP_OP'][0]['result']))
            self.assertEqual(9,queries[0].count('HEX(JSON_OBJECT('))
            self.assertNotIn('SELECT \'SHIP_OP\',JSON_OBJECT(',queries[0])

    def test_invalid_snapshot_hex_is_rejected_without_disclosing_raw_content(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder)
            for raw in ['LIVE\tprivate raw content','LIVE\t123','LIVE\tFF','LIVE\t5B5D']:
                m.S.T.demo=SimpleNamespace(sql=lambda db,q:raw)
                with self.assertRaisesRegex(RuntimeError,'INVALID_RECOVERY_HEX_JSON'):m.snapshot(state,None)

    def test_live_gate_rechecks_complete_facts_after_busy_snapshot(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);busy=copy.deepcopy(data);busy['LIVE'][0]['databaseTransactions']=1
            snapshots=[busy,copy.deepcopy(data)];reads=[];validated=[];original=m.facts
            def read(state,db):
                reads.append(True);return snapshots.pop(0)
            def facts(state,current):
                validated.append(current['LIVE'][0]['databaseTransactions']);return original(state,current)
            m.snapshot=read;m.facts=facts
            current,observed=m.clear_snapshot(state,None,'before_original_cancel')
            self.assertEqual(2,len(reads));self.assertEqual([1,0],validated);self.assertEqual(10,len(observed))
            self.assertEqual(0,current['LIVE'][0]['databaseTransactions'])
            record=state['quiescenceWaits'][-1]
            self.assertEqual('CLEAR',record['status']);self.assertEqual(2,record['attempts'])
            self.assertEqual(1,record['firstBusy']['databaseTransactions'])

    def test_live_gate_does_not_reuse_old_valid_facts_when_next_snapshot_changes(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);busy=copy.deepcopy(data);busy['LIVE'][0]['databaseTransactions']=1
            changed=copy.deepcopy(data);changed['CANCEL_OP'][0]['hash']='0'*64
            snapshots=[busy,changed];m.snapshot=lambda state,db:snapshots.pop(0)
            with self.assertRaisesRegex(RuntimeError,'CANCELLATION_OPERATION_NOT_CONFIRMED'):
                m.clear_snapshot(state,None,'before_original_cancel')
            self.assertFalse(snapshots)

    def test_persistent_busy_live_gate_holds_without_sending_original_cancel(self):
        m=module()
        with tempfile.TemporaryDirectory() as folder:
            state,data=self.fixture(m,folder);m.snapshot=lambda state,db:copy.deepcopy(data);m.inspect(state,None)
            state['recoveryErrors']=[dict(code='GLOBAL_DATABASE_OR_MUTEX_WORK_STILL_ACTIVE')]
            old_errors=copy.deepcopy(state['recoveryErrors']);source=m.SOURCE.read_bytes()
            original_intents=[copy.deepcopy(slot['writes']['cancel']) for slot in state['slots']]
            clock={'value':0.0};attempts=[];writes=[];busy=copy.deepcopy(data)
            busy['LIVE'][0]['databaseTransactions']=1
            def read(state,db):
                attempts.append(True);clock['value']+=.005;return copy.deepcopy(busy)
            def pause(seconds):clock['value']+=seconds
            m.snapshot=read
            m.S.actor=lambda buyer,slot,state:SimpleNamespace(detail=lambda slot:dict(status=2,version=2))
            m.S.T.request=lambda *args:writes.append(args)
            with patch.object(m.time,'monotonic',side_effect=lambda:clock['value']),patch.object(m.time,'sleep',side_effect=pause):
                with self.assertRaisesRegex(RuntimeError,'RECOVERY_LIVE_NOT_CLEAR_WITHIN_5_SECONDS'):
                    m.cancel_original_untouched(state,[dict(token='test') for _ in state['slots']],None,False)
            self.assertGreater(len(attempts),1);self.assertLessEqual(clock['value'],5.01)
            self.assertFalse(writes);self.assertNotIn('pending',state)
            self.assertFalse(any(slot.get('recoveryCancellationSent') for slot in state['slots']))
            self.assertEqual(old_errors,state['recoveryErrors']);self.assertEqual(source,m.SOURCE.read_bytes())
            self.assertEqual(original_intents,[slot['writes']['cancel'] for slot in state['slots']])
            self.assertEqual('TIMED_OUT',state['quiescenceWaits'][-1]['status'])


if __name__=='__main__':unittest.main()
