"""Offline contract/intent tests. No database, HTTP, cloud or private fixture reads."""
import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

path=Path(__file__).resolve().parents[1]/'run_r8_marketing.py'
spec=importlib.util.spec_from_file_location('r8_marketing_test_driver',path)
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)


class MarketingDriverTest(unittest.TestCase):
    @staticmethod
    def bounded_poll(read,done,code):
        for _ in range(5):
            row=read()
            if done(row):return row
        raise RuntimeError(code)

    def test_odd_point_split_and_reward_reversal_use_cumulative_cash(self):
        self.assertEqual(m.first_unit(1001),501)
        self.assertEqual(m.amount(20),34498)
        self.assertEqual(m.amount(25),32498)
        self.assertEqual(m.expected_points(34498,0),(1344,0,0))
        self.assertEqual(m.expected_points(34498,1),(1673,501,172))
        self.assertEqual(m.expected_points(34498,2),(2001,1001,344))
        self.assertEqual(m.expected_points(32498,1),(1663,501,162))
        self.assertEqual(m.expected_points(32498,2),(2001,1001,324))

    def quote(self,index):
        unit=m.MEMBER_PRICE if index<25 else m.ACTIVITY_PRICE
        item=dict(skuId=str(m.BASE+501+index),count=2,priceSource='MEMBER' if index<25 else 'ACTIVITY',unitPriceFee=unit,itemTotalFee=2*unit)
        return dict(shops=[dict(shopId='9910000000001',items=[item])],goodsFee=2*unit,
                    discountFee=501,pointsFee=1001,pointsUsed=1001,freightFee=0,payableFee=m.amount(index))

    def test_quote_must_show_real_member_or_activity_price_and_actual_rights(self):
        with patch.object(m,'G',SimpleNamespace(shop=9910000000001)):
            for index in [20,25]:
                s=dict(index=index,sku=str(m.BASE+501+index));q=self.quote(index)
                m.validate_quote(s,q)
                q['pointsFee']=0
                with self.assertRaisesRegex(RuntimeError,'MARKETING_PRICE_NOT_ACTUALLY_APPLIED'):m.validate_quote(s,q)
            s=dict(index=25,sku=str(m.BASE+526));q=self.quote(25);q['shops'][0]['items'][0]['priceSource']='BASE'
            with self.assertRaises(RuntimeError):m.validate_quote(s,q)

    def test_uncertain_write_is_saved_before_network_and_requires_original_key(self):
        state={};owner=dict(index=20)
        recorded=[]
        def request(token,path,body,key):
            self.assertEqual(state['pending'],{'scope':20,'step':'submit'})
            self.assertTrue(recorded)
            self.assertEqual(key,owner['writes']['submit']['key'])
            if len(recorded)==1:raise RuntimeError('NO_RESPONSE')
            return {'accepted':True}
        with patch.object(m,'save',side_effect=lambda v:recorded.append(1)),patch.object(m,'T',SimpleNamespace(request=request)):
            with self.assertRaisesRegex(RuntimeError,'NO_RESPONSE'):m.write(state,owner,'submit','private-session','route',{'v':1})
            original=owner['writes']['submit']['key']
            with self.assertRaisesRegex(RuntimeError,'INSPECT_UNCERTAIN'):m.write(state,owner,'submit','private-session','route',{'v':1})
            result=m.write(state,owner,'submit','private-session','route',{'v':1},resume=True)
            self.assertEqual(result,{'accepted':True});self.assertEqual(owner['writes']['submit']['key'],original)
            with self.assertRaisesRegex(RuntimeError,'ORIGINAL_INTENT_CHANGED'):m.write(state,owner,'submit','private-session','route',{'v':2},resume=True)

    def test_nonidempotent_creation_never_automatically_replays(self):
        state={};owner={};call=Mock(side_effect=RuntimeError('NO_RESPONSE'))
        with patch.object(m,'save'),patch.object(m,'T',SimpleNamespace(request=call)):
            with self.assertRaises(RuntimeError):m.write(state,owner,'create','private','route',{},idempotent=False)
            with self.assertRaisesRegex(RuntimeError,'INSPECT_UNCERTAIN'):m.write(state,owner,'create','private','route',{},resume=True,idempotent=False)
        self.assertEqual(call.call_count,1)

    def test_known_reply_is_read_without_repeating_write(self):
        state={};owner={};call=Mock(return_value={'accepted':True})
        with patch.object(m,'save'),patch.object(m,'T',SimpleNamespace(request=call)):
            a=m.write(state,owner,'submit','private','route',{'v':1})
            b=m.write(state,owner,'submit','private','route',{'v':1})
        self.assertEqual(a,b);self.assertEqual(call.call_count,1)

    def test_platform_manager_credentials_are_preferred_and_use_sys_type_two(self):
        cfg={'MORROW_PLATFORM_MANAGER_USERNAME':'manager-user','MORROW_PLATFORM_MANAGER_PASSWORD':'manager-test-password',
             'MORROW_PLATFORM_USERNAME':'platform-user','MORROW_PLATFORM_PASSWORD':'platform-test-password'}
        api=Mock(side_effect=[{'accessToken':'local-test-session'},None])
        runtime=SimpleNamespace(demo=SimpleNamespace(settings=Mock(return_value=cfg)),
                                ecs=SimpleNamespace(ENV='unused-test-path',RUNTIME='unused-test-runtime',api=api))
        with patch.object(m,'T',runtime):
            with m.management('platform') as token:self.assertEqual(token,'local-test-session')
        self.assertEqual(api.call_args_list[0].args,('mall4cloud_auth/ua/login',
            {'principal':'manager-user','credentials':'manager-test-password','sysType':2}))
        self.assertEqual(api.call_args_list[1].args,('mall4cloud_auth/login_out',{},'local-test-session'))

    def test_platform_fallback_requires_a_complete_same_prefix_pair(self):
        cfg={'MORROW_PLATFORM_MANAGER_USERNAME':'incomplete-manager',
             'MORROW_PLATFORM_USERNAME':'platform-user','MORROW_PLATFORM_PASSWORD':'platform-test-password'}
        self.assertEqual(m.management_prefix(cfg,'platform'),'MORROW_PLATFORM')
        cfg['MORROW_PLATFORM_MANAGER_PASSWORD']=''
        self.assertEqual(m.management_prefix(cfg,'platform'),'MORROW_PLATFORM')
        del cfg['MORROW_PLATFORM_USERNAME']
        with self.assertRaisesRegex(RuntimeError,'MANAGEMENT_CREDENTIALS_REQUIRED'):m.management_prefix(cfg,'platform')
        with self.assertRaisesRegex(RuntimeError,'INVALID_MANAGEMENT_KIND'):m.management_prefix(cfg,'unexpected')
        self.assertEqual(m.management_prefix({'MORROW_SHOP_MANAGER_USERNAME':'shop-user','MORROW_SHOP_MANAGER_PASSWORD':'shop-test-password'},'merchant'),'MORROW_SHOP_MANAGER')

    def test_resume_reuses_all_four_accepted_configuration_replies_without_network(self):
        failure={'action':'configure','code':'MANAGEMENT_CREDENTIALS_REQUIRED'}
        state={'writes':{},'errors':[failure.copy()]}
        steps=[('createActivity',False,{'activityId':'101','version':1}),
               ('publishActivity',True,{'activityId':'101','version':2,'status':'ACTIVE'}),
               ('createCoupon',False,{'couponId':'201','version':1}),
               ('publishCoupon',True,{'couponId':'201','version':2,'status':'ACTIVE'})]
        for name,idempotent,reply in steps:
            state['writes'][name]={'path':name,'body':{'fixture':name},'key':'cloud-'+'1'*32,
                                  'idempotent':idempotent,'reply':reply}
        call=Mock(side_effect=AssertionError('accepted operation must not be resent'))
        with patch.object(m,'save') as save,patch.object(m,'T',SimpleNamespace(request=call)):
            for name,idempotent,reply in steps:
                actual=m.write(state,state,name,'private',name,{'fixture':name},resume=True,idempotent=idempotent)
                self.assertIs(actual,reply)
        call.assert_not_called();save.assert_not_called()
        self.assertEqual(state['errors'],[failure]);self.assertNotIn('pending',state)

    def test_payment_uses_normal_attempt_query_pending_then_success_and_owned_group(self):
        s=dict(attempt='attempt-test',group='group-test',order='701',due=34498)
        pending=dict(attemptId=s['attempt'],paymentGroupId=s['group'],mode='TEST',channel='ALIPAY',status='PENDING',paidFee=None)
        success=dict(pending,status='SUCCEEDED',paidFee=s['due'])
        group=dict(paymentGroupId=s['group'],orderIds=[s['order']],currency='CNY',payableFee=s['due'],status='SUCCEEDED')
        request=Mock(side_effect=[pending,success,group])
        with patch.object(m,'T',SimpleNamespace(PAY='pay/',request=request,poll=self.bounded_poll)):
            self.assertEqual(m.confirmed_payment({'token':'private'},s),success)
        self.assertEqual([x.args for x in request.call_args_list],
                         [('private','pay/attempts/attempt-test'),('private','pay/attempts/attempt-test'),('private','pay/groups/group-test')])

    def test_confirmed_payment_rejects_wrong_attempt_amount_group_or_currency(self):
        s=dict(attempt='attempt-test',group='group-test',order='701',due=34498)
        attempt=dict(attemptId=s['attempt'],paymentGroupId=s['group'],mode='TEST',channel='ALIPAY',status='SUCCEEDED',paidFee=s['due'])
        group=dict(paymentGroupId=s['group'],orderIds=[s['order']],currency='CNY',payableFee=s['due'],status='SUCCEEDED')
        for change in [dict(attemptId='foreign'),dict(paymentGroupId='foreign'),dict(mode='LIVE'),dict(paidFee=34499)]:
            with self.subTest(change=change),patch.object(m,'T',SimpleNamespace(PAY='pay/',request=Mock(return_value=dict(attempt,**change)),poll=self.bounded_poll)):
                with self.assertRaises(RuntimeError):m.confirmed_payment({'token':'private'},s)
        for change in [dict(currency='USD'),dict(orderIds=['702']),dict(payableFee=34499),dict(status='UNKNOWN')]:
            with self.subTest(change=change),patch.object(m,'T',SimpleNamespace(PAY='pay/',request=Mock(side_effect=[attempt,dict(group,**change)]),poll=self.bounded_poll)):
                with self.assertRaisesRegex(RuntimeError,'CONFIRMED_PAYMENT_GROUP_MISMATCH'):m.confirmed_payment({'token':'private'},s)

    def test_normal_refund_query_waits_for_cash_and_marketing_completion(self):
        pending=dict(refundId='refund-test',orderId='701',aftersaleId='801',amountFee=17249,
                     currency='CNY',channel='ALIPAY',status='PROCESSING',marketingCompensationStatus='PENDING')
        paid=dict(pending,status='SUCCEEDED');complete=dict(paid,marketingCompensationStatus='COMPLETED')
        request=Mock(side_effect=[pending,paid,complete])
        with patch.object(m,'T',SimpleNamespace(REFUND='cash-refunds/',request=request,poll=self.bounded_poll)):
            self.assertEqual(m.confirmed_refund({'token':'private'},{'order':'701'},'801','refund-test',17249),complete)
        self.assertEqual([x.args for x in request.call_args_list],[('private','cash-refunds/refund-test')]*3)

    def test_normal_refund_query_checks_owner_binding_and_amount(self):
        refund=dict(refundId='refund-test',orderId='701',aftersaleId='801',amountFee=17249,
                    currency='CNY',channel='ALIPAY',status='SUCCEEDED',marketingCompensationStatus='COMPLETED')
        for change in [dict(refundId='foreign'),dict(orderId='702'),dict(aftersaleId='802'),dict(amountFee=17250),dict(currency='USD')]:
            with self.subTest(change=change),patch.object(m,'T',SimpleNamespace(REFUND='cash-refunds/',request=Mock(return_value=dict(refund,**change)),poll=self.bounded_poll)):
                with self.assertRaisesRegex(RuntimeError,'CASH_REFUND_BINDING_MISMATCH'):
                    m.confirmed_refund({'token':'private'},{'order':'701'},'801','refund-test',17249)

    def test_prepare_resume_only_reads_after_cached_provider_success_then_advances_order(self):
        q=self.quote(20);q['quoteId']='quote-test'
        s=dict(index=20,sku=str(m.BASE+521),address='500',coupon='601',writes={},due=34498,
               order='701',group='group-test',attempt='attempt-test',paymentBody={'outcome':'SUCCEEDED','version':1})
        quote_body=dict(skuId=s['sku'],count=2,addressId=s['address'],points=1001,shopCouponIds={'9910000000001':'601'})
        cached=[('quote','order/a/checkout/buy-now/quote',quote_body,False,q),
                ('submit','order/a/checkout/submit',{'quoteId':'quote-test'},True,{'payableFee':34498,'paymentGroupId':'group-test','orders':[{'orderId':'701','payableFee':34498}]}),
                ('attempt','pay/groups/group-test/attempts',{'channel':'ALIPAY'},True,{'mode':'TEST','paymentGroupId':'group-test','attemptId':'attempt-test'}),
                ('payment','pay/attempts/attempt-test/test-result',s['paymentBody'],True,{'status':'SUCCEEDED','amountFee':34498})]
        for label,path,body,idempotent,reply in cached:
            s['writes'][label]=dict(path=path,body=body,key='cloud-'+'1'*32,idempotent=idempotent,reply=reply)
        state=dict(phase='prepare',status='HOLD',slots=[s],errors=[{'action':'prepare','code':'PAID_ORDER_PENDING'}])
        attempts=[0];calls=[];polls=[]
        def request(token,path,body=None,key=None):
            self.assertIsNone(body);self.assertIsNone(key);calls.append(path)
            if path=='pay/groups/group-test':
                return dict(paymentGroupId='group-test',orderIds=['701'],payableFee=34498,currency='CNY',
                            status='SUCCEEDED' if attempts[0]>=2 else 'PENDING',channels=[dict(code='ALIPAY',mode='TEST',enabled=True)])
            if path=='pay/attempts/attempt-test':
                attempts[0]+=1
                return dict(attemptId='attempt-test',paymentGroupId='group-test',mode='TEST',channel='ALIPAY',
                            status='SUCCEEDED' if attempts[0]>=2 else 'PENDING',paidFee=34498 if attempts[0]>=2 else None)
            if path=='order/p/myOrder/order_detail?orderId=701':
                self.assertEqual(attempts[0],2)
                return dict(orderId='701',paymentGroupId='group-test',status=2,isPayed=1,actualTotal=34498,
                            orderItems=[dict(skuId=s['sku'],count=2,paidGoodsFee=34498)])
            self.fail('Unexpected request target')
        def poll(read,done,code):
            polls.append(code);return self.bounded_poll(read,done,code)
        runtime=SimpleNamespace(ORDER='order/',PAY='pay/',request=request,poll=poll,ident=str)
        with patch.object(m,'T',runtime),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'save'),patch.object(m,'audit'):
            m.prepare(state,[{'token':'private'}],'unused-db',resume=True)
        self.assertEqual(polls,['PAYMENT_ATTEMPT_PENDING','PAID_ORDER_PENDING'])
        self.assertEqual(state['phase'],'partial');self.assertEqual(state['errors'],[{'action':'prepare','code':'PAID_ORDER_PENDING'}])
        self.assertFalse(any('test-result' in path or 'submit' in path or 'quote' in path for path in calls))

    def test_public_result_does_not_export_private_slot_or_pending_body(self):
        state=dict(schema=m.SCHEMA,release=m.RELEASE,phase='partial',status='PAID',
                   slots=[{'password':'never-export'}],pending={'body':{'token':'secret'}},audits={})
        result=m.public(state);self.assertNotIn('slots',result);self.assertNotIn('pending',result)
        state['errors']=[{'token':'private'}]
        with self.assertRaisesRegex(RuntimeError,'PRIVATE_PUBLIC_RESULT'):m.public(state)

    def test_duplicate_test_refund_uses_one_original_intent_and_audits_no_changes(self):
        state=dict(duplicates=[]);op=dict(path='test-refunds/synthetic',body={'outcome':'SUCCEEDED','version':1},key='cloud-'+'1'*32)
        s=dict(index=20,uid='900',sku='901',writes={'refund1':op});refund=dict(stage=1,refund='synthetic',cash=17249,controlStep='refund1')
        call=Mock(return_value=dict(refundId='synthetic',status='SUCCEEDED',amountFee=17249))
        runtime=SimpleNamespace(request=call,demo=SimpleNamespace(sql=Mock(return_value='same ledger')))
        with patch.object(m,'save'),patch.object(m,'T',runtime):m.replay_refund(state,s,refund,{'token':'private'},'db')
        self.assertTrue(refund['replayVerified']);self.assertEqual(call.call_count,4)
        self.assertTrue(all(x.args[1:]==(op['path'],op['body'],op['key']) for x in call.call_args_list))
        runtime.demo.sql=Mock(side_effect=['before','changed'])
        with patch.object(m,'save'),patch.object(m,'T',runtime):
            with self.assertRaisesRegex(RuntimeError,'DUPLICATE_REFUND_MUTATED_LEDGER'):m.replay_refund(state,s,refund,{'token':'private'},'db')

    def test_partial_audit_requires_coupon_still_used_and_exact_point_split(self):
        slots=[dict(index=20+i,uid=str(100+i),order=str(200+i),sku=str(300+i),coupon=str(400+i),due=m.amount(20+i),writes={'shipment':{'reply':{}}}) for i in range(10)]
        slots[0]['withdrawnOldApplication']='999'
        state=dict(slots=slots,audits={},phase='partial');position=[0]
        def query(*_):
            s=slots[position[0]%10];position[0]+=1;due=s['due'];balance,returned,reversed_reward=m.expected_points(due,1)
            old=int('withdrawnOldApplication' in s)
            rows=[[1,1,m.first_unit(due)],[1,1],[0],[balance,balance,0],[1,1,returned,reversed_reward],[3,3,0],[1,1],[1+old,1,old,old],[1,1],[1,1]]
            return '\n'.join('\t'.join(map(str,row)) for row in rows)
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',SimpleNamespace(demo=SimpleNamespace(sql=query))):
            self.assertTrue(m.audit(state,'db',1)['ok'])
        self.assertEqual(state['audits']['1']['pointsReturned'],5010)
        self.assertEqual(state['audits']['1']['completedAftersales'],10)
        self.assertEqual(state['audits']['1']['withdrawnOldApplications'],1)
        self.assertEqual(state['audits']['1']['resellableReturnInspections'],10)
        def bad_query(*args):return query(*args).replace('\n0\n','\n1\n')
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',SimpleNamespace(demo=SimpleNamespace(sql=bad_query))):
            with self.assertRaisesRegex(RuntimeError,'MARKETING_LEDGER_NOT_RECONCILED'):m.audit(state,'db',1)

    def test_cleanup_audit_expects_zero_but_retains_original_refund_evidence(self):
        slots=[dict(index=20+i,uid=str(100+i),order=str(200+i),sku=str(300+i),coupon=str(400+i),due=m.amount(20+i),writes={'shipment':{'reply':{}}}) for i in range(10)]
        slots[0]['withdrawnOldApplication']='999'
        original={'ok':True,'availablePoints':20010}
        state=dict(slots=slots,audits={'2':original.copy()},phase='complete');position=[0]
        def query(*_):
            s=slots[position[0]%10];position[0]+=1;due=s['due']
            old=int('withdrawnOldApplication' in s)
            rows=[[2,2,due],[1,1],[1],[0,0,0],[2,2,1001,due//100],[4,4,0],[2,2],[2+old,2,old,old],[1,1],[2,2]]
            return '\n'.join('\t'.join(map(str,row)) for row in rows)
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',SimpleNamespace(demo=SimpleNamespace(sql=query))):
            result=m.audit(state,'db',2)
        self.assertTrue(result['ok']);self.assertEqual(result['availablePoints'],0)
        self.assertEqual(state['audits']['2'],original)
        self.assertTrue(state['audits']['2AfterCleanup']['ok'])

    def test_old_unshipped_request_is_normally_withdrawn_without_replaying_rejected_review(self):
        old={'reply':{'aftersaleId':'801'},'key':'old-apply-key'}
        rejected={'key':'old-review-key','body':{'version':1},'definitiveRejection':{'http':409,'code':'AFTERSALE_STATE_CONFLICT'}}
        s=dict(index=20,order='701',writes={'apply1':old.copy(),'review1':rejected.copy()})
        state={'legacyReviewRejectionConfirmed':True,'errors':[{'code':'HTTP_409_AFTERSALE_STATE_CONFLICT_no_retry'}]}
        pending=dict(aftersaleId='801',orderId='701',shopId='9910000000001',type='REFUND_ONLY',status='PENDING_REVIEW',version=1,refundId=None)
        closed=dict(pending,status='CLOSED',version=2)
        request=Mock(side_effect=[pending,closed,closed])
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',SimpleNamespace(ORDER='order/',request=request)):
            m.withdraw_old_application(state,s,{'token':'buyer'},resume=True)
        self.assertEqual(s['withdrawnOldApplication'],'801')
        self.assertEqual(s['writes']['apply1'],old);self.assertEqual(s['writes']['review1'],rejected)
        paths=[call.args[1] for call in request.call_args_list]
        self.assertEqual(paths,['order/a/aftersales/801','order/a/aftersales/801/cancel','order/a/aftersales/801'])
        self.assertFalse(any('/review' in path for path in paths));self.assertEqual(len(state['errors']),1)
        self.assertEqual(request.call_args_list[1].args[2]['version'],1)

    def test_old_review_with_unknown_outcome_is_not_silently_cleared(self):
        s=dict(index=20,order='701',writes={'apply1':{'reply':{'aftersaleId':'801'}},'review1':{'key':'old-review'}})
        request=Mock()
        with patch.object(m,'save'),patch.object(m,'T',SimpleNamespace(ORDER='order/',request=request)):
            with self.assertRaisesRegex(RuntimeError,'LEGACY_REVIEW_REJECTION_MUST_BE_CONFIRMED'):
                m.withdraw_old_application({},s,{'token':'buyer'},resume=True)
        request.assert_not_called()

    def test_shipped_return_uses_new_labels_and_normal_review_send_inspection(self):
        s=dict(index=20,order='701',due=34498,writes={'apply1':{'reply':{'aftersaleId':'801'}},'review1':{'definitiveRejection':{'http':409,'code':'AFTERSALE_STATE_CONFLICT'}}})
        state={'returnCarrier':'MORROW_LOCAL_TEST','errors':[{'code':'old-policy-rejection'}]}
        current={'status':'PENDING_REVIEW','version':1};calls=[]
        def view():return dict(aftersaleId='901',orderId='701',shopId='9910000000001',type='RETURN_REFUND',refundGoodsFee=17249,
                               status=current['status'],version=current['version'],returnAddress={'addrId':'500'})
        def request(token,path,body=None,key=None):
            calls.append((token,path,body))
            if path.endswith('/aftersale-eligibility'):
                return dict(orderId='701',version=3,items=[dict(orderItemId='1001',refundableQuantity=2,refundableFee=34498,allowedTypes=['RETURN_REFUND'])])
            if path=='order/a/aftersales':
                self.assertEqual(body['type'],'RETURN_REFUND');return view()
            if body is None:return view()
            if path.endswith('/review'):
                self.assertEqual(token,'merchant');current.update(status='WAIT_RETURN',version=2)
            elif path.endswith('/return'):
                self.assertEqual(token,'buyer');self.assertEqual(body['carrierCode'],'MORROW_LOCAL_TEST');current.update(status='RETURNING',version=3)
            elif path.endswith('/inspect'):
                self.assertEqual(token,'merchant');self.assertEqual(body['receivedQuantities'],[{'orderItemId':'1001','quantity':1,'resellableQuantity':1}])
                self.assertIs(body['received'],True);self.assertIs(body['resellable'],True);current.update(status='REFUNDING',version=4)
            else:self.fail('Unexpected write')
            return view()
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',SimpleNamespace(ORDER='order/',request=request)):
            self.assertEqual(m.return_application(state,s,{'token':'buyer'},'merchant',1,resume=True),('901',17249))
            count=len(calls)
            self.assertEqual(m.return_application(state,s,{'token':'buyer'},'merchant',1,resume=True),('901',17249))
            self.assertEqual(len(calls),count)
        self.assertTrue(all(label in s['writes'] for label in ['returnApply1','returnReview1','returnSend1','returnInspect1']))
        self.assertEqual(s['writes']['apply1']['reply']['aftersaleId'],'801')
        self.assertEqual(s['writes']['review1']['definitiveRejection']['http'],409)

    def test_test_carrier_is_required_and_tracking_is_unique_to_each_unit_stage(self):
        state={};query=Mock(return_value='MORROW_LOCAL_TEST\t^MORROWTEST[0-9]{12,30}$')
        with patch.object(m,'save'),patch.object(m,'T',SimpleNamespace(demo=SimpleNamespace(sql=query))):m.check_test_carrier(state,'db')
        self.assertEqual(state['returnCarrier'],'MORROW_LOCAL_TEST')
        self.assertIn("mode='TEST'",query.call_args.args[1])
        values=[m.return_tracking(i,j) for i in range(20,30) for j in (0,1,2)]
        self.assertEqual(len(values),len(set(values)))
        with patch.object(m,'save'),patch.object(m,'T',SimpleNamespace(demo=SimpleNamespace(sql=Mock(return_value='')))):
            with self.assertRaisesRegex(RuntimeError,'MARKETING_TEST_CARRIER_REQUIRED'):m.check_test_carrier({},'db')

    def test_shipping_requires_paid_audit_then_uses_versioned_real_test_delivery(self):
        s=dict(index=20,order='701',sku='521',group='group-test',due=34498,writes={})
        state=dict(slots=[s],audits={'0':{'ok':True}});calls=[]
        def request(token,path,body=None,key=None):
            calls.append(path)
            if path=='mall4cloud_multishop/m/return-address':return dict(addrId='500',version=1)
            if path=='order/m/order/order_info/701':return dict(orderId='701',shopId='9910000000001',status=2,version=4)
            if path=='order/m/order/delivery':
                self.assertEqual(token,'merchant');self.assertEqual(body['version'],4)
                self.assertEqual(body['carrierCode'],'MORROW_LOCAL_TEST')
                return dict(orderId='701',shopId='9910000000001',status=3,
                            logistics=dict(carrierCode='MORROW_LOCAL_TEST',mode='TEST',trackingNumber=body['trackingNumber']))
            if path=='order/p/myOrder/order_detail?orderId=701':
                return dict(orderId='701',paymentGroupId='group-test',status=3,isPayed=1,actualTotal=34498,
                            orderItems=[dict(skuId='521',count=2,paidGoodsFee=34498)])
            self.fail('Unexpected request')
        runtime=SimpleNamespace(ORDER='order/',request=request,demo=SimpleNamespace(sql=Mock(return_value='MORROW_LOCAL_TEST\t^MORROWTEST[0-9]{12,30}$')))
        with patch.object(m,'save'),patch.object(m,'G',SimpleNamespace(shop=9910000000001)),patch.object(m,'T',runtime),patch.object(m,'withdraw_old_application') as withdraw:
            m.ship_for_returns(state,[{'token':'buyer'}],'merchant','db',resume=True)
        withdraw.assert_called_once();self.assertIn('order/m/order/delivery',calls)
        self.assertEqual(state['coverage']['refundPath'],'SHIPPED_RETURN_REFUND')
        self.assertEqual(s['writes']['shipment']['reply']['status'],3)


if __name__=='__main__':unittest.main()
