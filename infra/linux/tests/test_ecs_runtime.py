import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch, Mock

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import ecs
import ecs_runtime as runtime
import trade_cloud as trade
import manage


class RuntimeTests(unittest.TestCase):
    def test_profile_rejects_production_and_other_sites(self):
        cfg = dict(runtime.PROFILE, MORROW_HOST_IP='172.17.0.1')
        for k in ('NACOS_PASSWORD','SPRING_CLOUD_NACOS_DISCOVERY_PASSWORD','SPRING_CLOUD_NACOS_CONFIG_PASSWORD'):
            cfg[k] = 'a'*40
        runtime.validate(cfg,'172.17.0.1')
        for key, value in [('MORROW_PAYMENT_ADAPTER','live'), ('MORROW_INSIDE_EVENTS_SECRET','abc'),
                           ('MORROW_HOST_IP','127.0.0.1'),('MORROW_FILE_PUBLIC_ORIGIN','http://example.org'),
                           ('MORROW_COMPOSE_PROJECT','morrow-local'), ('MINIO_API_CORS_ALLOW_ORIGIN','*')]:
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                runtime.validate({**cfg,key:value},'172.17.0.1')

    def test_restricted_ports(self):
        for addr in ('127.0.0.1','[::ffff:127.0.0.1]'):
            self.assertTrue(runtime.matches_listener(addr,'127.0.0.1'))
        for addr in ('*','[::]','0.0.0.0','10.0.0.1','[::ffff:10.0.0.1]'):
            self.assertFalse(runtime.matches_listener(addr,'127.0.0.1'))
        self.assertEqual(tuple(local for local,remote in ecs.PORTS[:3]),
                         tuple(int(url.rsplit(':',1)[1]) for url in runtime.ORIGINS))
        self.assertIn((19000,9000),ecs.PORTS)

    def test_image_id_pin(self):
        value = 'sha256:'+'f'*64
        with patch.object(manage,'run',return_value=value+'\n'):
            self.assertTrue(manage.check_prebuilt_java('morrow',value))
            self.assertFalse(manage.check_prebuilt_java('morrow',None))
            for bad in (value[:12], 'sha256:'+'a'*64, ''):
                with self.assertRaises(ValueError):
                    manage.check_prebuilt_java('morrow',bad)

    def test_unlisted_files_and_mismatch_are_not_sent(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d)/'release.tar'
            path.write_bytes(b'abcdef')
            host = object.__new__(ecs.Host)
            host.run = Mock(return_value='3\n'+hashlib.sha256(b'bad').hexdigest()+'  release.tar')
            with self.assertRaises(ValueError):
                host.upload(path,'test',ecs.digest(path))
            with self.assertRaises(ValueError):
                host.upload(path.with_name('local.env'),'test',ecs.digest(path))
            self.assertEqual(ecs.prefix_hash(path,3),hashlib.sha256(b'abc').hexdigest())
            host.run.return_value='6\n'+ecs.digest(path)+'  release.tar'
            host.upload(path,'test',ecs.digest(path))

    def test_quote_rejects_legacy_addresses(self):
        with patch.object(runtime,'api',return_value=[{'addrId':1}]) as call:
            with self.assertRaises(RuntimeError):
                runtime.quotation({},'none')
            self.assertEqual(call.call_count,1)

    def test_host_commands_remain_in_foreground_ssh(self):
        client=object.__new__(ecs.Host)
        client.ssh=['ssh']
        client.address='root@mock'
        with patch.object(ecs.subprocess,'run') as call:
            client.forward()
            command=call.call_args.args[0]
            self.assertIn('ExitOnForwardFailure=yes',command)
            self.assertNotIn('-g',command)
            for local,remote in ecs.PORTS:
                self.assertIn(f'127.0.0.1:{local}:127.0.0.1:{remote}',command)


class TradeTests(unittest.TestCase):
    def setUp(self):
        self.state = {}
        self.cfg = {'MORROW_DEMO_SKU_ID':'9910000000012'}
        self.q = dict(quoteId='q',payableFee=10000,goodsFee=9500,discountFee=0,pointsFee=0,freightFee=500,
                      shops=[{'items':[{'count':1,'skuId':self.cfg['MORROW_DEMO_SKU_ID']}]}])
        self.mode = 'TEST'
        self.refund = 9500
        self.paid = self.closed = False
        self.timeout = False
        self.calls = []

    def respond(self,path,body=None,token=None,key=None):
        if body:
            self.assertTrue(key)
            self.calls.append((path,key,body))
        if path.endswith('/submit'):
            if self.timeout:
                raise TimeoutError()
            return dict(orders=[dict(orderId='2')],paymentGroupId='4',payableFee=10000)
        if path.endswith('/groups/4'):
            return dict(currency='CNY',payableFee=10000,channels=[dict(code='ALIPAY',mode=self.mode,enabled=True)])
        if path.endswith('/attempts'):
            return dict(mode=self.mode,attemptId='6',paymentGroupId='4')
        if path.endswith('/test-result') or path.endswith('/test-refunds/8'):
            refund = 'refunds' in path
            if body:
                self.assertEqual(body,{'outcome':'SUCCEEDED','version':1})
                if refund:
                    self.closed = True
                else:
                    self.paid = True
            return dict(mode=self.mode,currency='CNY',amountFee=9500 if refund else 10000,version=1,
                        status='SUCCEEDED' if (self.closed if refund else self.paid) else 'PENDING')
        if path.endswith('/attempts/6'):
            return dict(status='SUCCEEDED',paidFee=10000,mode=self.mode)
        if path.endswith('orderId=2'):
            return dict(status=6 if self.closed else 2,availableActions=['CANCEL_PAID'],version=2)
        if path.endswith('/cancel-paid'):
            return dict(orderId='2',refundId='8')
        if path.endswith('refunds/8'):
            return dict(orderId='2',amountFee=self.refund,status='SUCCEEDED' if self.closed else 'PENDING',
                        marketingCompensationStatus='NOT_REQUIRED')
        self.fail(path)

    def execute(self):
        def save():
            self.saved = json.loads(json.dumps(self.state))
        with patch.object(trade,'api',side_effect=self.respond), patch.object(trade,'quotation',return_value=self.q):
            return trade.run(self.cfg,'dummy-session',self.state,save)

    def test_happy_path_and_no_token_on_disk(self):
        self.assertEqual(self.execute()['refundedFee'],9500)
        self.assertEqual(len(self.calls),5)
        self.assertIn('result',self.saved)
        self.assertNotIn('dummy-session',json.dumps(self.saved))

    def test_original_key_after_interruption(self):
        self.timeout=True
        with self.assertRaises(TimeoutError):
            self.execute()
        self.state=self.saved
        self.timeout=False
        self.assertEqual(self.execute()['status'],'PASS')
        self.assertEqual(self.calls[0],self.calls[1])

    def test_never_attempt_real_payment(self):
        self.mode='LIVE'
        with self.assertRaisesRegex(RuntimeError,'Explicit TEST'):
            self.execute()
        self.assertEqual(len(self.calls),1)

    def test_wrong_amount_rejected(self):
        self.refund=10000
        with self.assertRaisesRegex(RuntimeError,'refund allocation'):
            self.execute()
        self.assertFalse(self.closed)

    def test_poll_stops_at_limit(self):
        with patch.object(trade.time,'sleep'), self.assertRaisesRegex(RuntimeError,'still pending'):
            trade.wait_for(lambda:None, lambda value:False,'pending')


if __name__=='__main__':
    unittest.main()
