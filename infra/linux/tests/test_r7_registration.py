"""Offline registration-driver checks. No service or database access."""
import base64
from collections import Counter
import hashlib
import importlib.util
import json
from pathlib import Path
import threading
import time
import unittest
from unittest.mock import patch

PATH=Path(__file__).resolve().parents[1]/'run_r7_registration.py'
spec=importlib.util.spec_from_file_location('registration_test_driver',PATH)
r=importlib.util.module_from_spec(spec);spec.loader.exec_module(r)


def state():
    return {'schema':'morrow-r7-registration-v1','phase':'READY','agreementVersion':'v1',
            'people':[{'index':i,'phone':phone,'password':'R7!samplePassword','nickName':f'r7-register-{i:02d}',
                       'sms':{'code':'123456','requestId':'request-'+str(i),'receivedUnix':time.time(),'expiresIn':600},
                       'pending':None,'userId':None,'token':None} for i,phone in enumerate(r.PHONES)],
            'checks':{},'requests':[]}


class RegistrationDriverTest(unittest.TestCase):
    def tearDown(self):r.RESULTS.clear()

    def test_twenty_synthetic_phones_fit_the_actual_test_sink(self):
        self.assertEqual(20,len(set(r.PHONES)))
        self.assertEqual('19900000020',r.PHONES[0]);self.assertEqual('19900000039',r.PHONES[-1])
        self.assertTrue(all(__import__('re').fullmatch('199000000[0-9]{2}',p) for p in r.PHONES))

    def test_image_retrieval_uses_only_the_expected_local_api_path(self):
        value={'captchaToken':'test-token','backgroundUrl':'http://localhost:15180/api/mall4cloud_auth/ua/captcha/image/test-token/background'}
        self.assertEqual('mall4cloud_auth/ua/captcha/image/test-token/background',r.image_path(value,'background'))
        for bad in ['http://localhost/api/anything','http://localhost/api/mall4cloud_auth/ua/captcha/image/other/background','http://localhost/api/mall4cloud_auth/ua/captcha/image/test-token/background?secret=1']:
            value['backgroundUrl']=bad
            with self.assertRaises(r.Stop):r.image_path(value,'background')

    def test_browser_point_encoding_roundtrips_with_token_aad_and_fixed_y(self):
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        token='sample-challenge'
        first=r.encrypt_point(token,149);second=r.encrypt_point(token,149)
        self.assertNotEqual(first,second)
        packed=base64.urlsafe_b64decode(first+'='*((4-len(first)%4)%4))
        decoded=AESGCM(hashlib.sha256(token.encode()).digest()).decrypt(packed[:12],packed[12:],token.encode())
        self.assertEqual({'x':149,'y':5},json.loads(decoded))
        for wrong in [-1,401,1.5]:
            with self.assertRaises(r.Stop):r.encrypt_point(token,wrong)

    def test_real_wave_preserves_twenty_successes_and_one_same_phone_rejection(self):
        value=state();counts=Counter();lock=threading.Lock()
        def fake(name,path,body=None,**kwargs):
            if name=='missingAgreement':code='VALIDATION_FAILED'
            elif name=='wrongSms':code='SMS_CODE_INVALID'
            else:
                self.assertEqual('register',name)
                self.assertEqual(r.REGISTER,path)
                with lock:counts[body['userName']]+=1;number=counts[body['userName']]
                code='00000' if number==1 else 'SMS_CODE_INVALID'
            return {'http':200,'code':code,'data':None}
        with patch.object(r,'api',side_effect=fake),patch.object(r,'save'):
            r.register(value)
        self.assertEqual('REGISTERED',value['phase'])
        self.assertEqual(21,sum(counts.values()));self.assertEqual(20,len(counts))
        self.assertEqual(2,counts[r.PHONES[0]])
        self.assertEqual(20,value['checks']['registrationSuccess'])
        self.assertEqual(['SMS_CODE_INVALID'],value['checks']['duplicateReplyCodes'])
        self.assertTrue(all(x['state']=='RECORDED' for x in value['requests']))

    def test_unknown_registration_stops_without_replaying_or_changing_credentials(self):
        value=state();calls=[];lock=threading.Lock()
        def fake(name,path,body=None,**kwargs):
            if name=='missingAgreement':return {'http':400,'code':'VALIDATION_FAILED','data':None}
            if name=='wrongSms':return {'http':400,'code':'SMS_CODE_INVALID','data':None}
            with lock:calls.append(body['userName'])
            raise r.Stop('TRANSPORT_OR_RESPONSE_UNKNOWN')
        original=[p['password'] for p in value['people']]
        with patch.object(r,'api',side_effect=fake),patch.object(r,'save'):
            with self.assertRaisesRegex(r.Stop,'REGISTRATION_WAVE_FAILED_OR_UNKNOWN'):r.register(value)
        self.assertEqual('HOLD',value['phase']);self.assertEqual(21,len(calls))
        self.assertEqual(original,[p['password'] for p in value['people']])
        with patch.object(r,'api') as more:
            with self.assertRaises(r.Stop):r.register(value)
            more.assert_not_called()

    def test_missing_agreement_failure_prevents_the_registration_wave(self):
        value=state()
        with patch.object(r,'api',return_value={'http':200,'code':'00000','data':None}) as api,patch.object(r,'save'):
            with self.assertRaisesRegex(r.Stop,'AGREEMENT_NOT_ENFORCED'):r.register(value)
            self.assertEqual(1,api.call_count)
        self.assertEqual('READY',value['phase']);self.assertEqual([],value['requests'])

    def test_all_login_sessions_are_logged_out_if_profile_verification_fails(self):
        value=state();value['phase']='REGISTERED';calls=Counter();lock=threading.Lock()
        def fake(name,path,body=None,token=None,**kwargs):
            with lock:calls[name]+=1
            if name=='login':return {'http':200,'code':'00000','data':{'accessToken':'test-'+body['principal'],'sysType':0}}
            if name=='profile':raise r.Stop('PROFILE_TEST_FAILURE')
            if name=='logout':return {'http':200,'code':'00000','data':None}
            raise AssertionError('unexpected call')
        with patch.object(r,'api',side_effect=fake),patch.object(r,'save'):
            with self.assertRaises(r.Stop):r.session_verify(value)
        self.assertEqual(20,calls['login']);self.assertEqual(20,calls['logout'])
        self.assertTrue(all(p['token'] is None for p in value['people']))

    def test_public_summary_never_serializes_phone_password_otp_or_session(self):
        value=state();value['stageOperations']={'register':{'register':{'attempted':21,'success':20}}}
        public=r.public(value);encoded=json.dumps(public)
        for person in value['people']:
            self.assertNotIn(person['phone'],encoded)
            self.assertNotIn(person['password'],encoded)
            self.assertNotIn(person['sms']['requestId'],encoded)
        self.assertFalse(public['registrationSeeded']);self.assertFalse(public['captchaBypass'])
        self.assertFalse(public['ok'])

if __name__=='__main__':unittest.main()
