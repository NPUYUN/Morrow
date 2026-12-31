"""R7 real registration through CAPTCHA, TEST SMS and registration APIs.

Run on the verified course TEST host. Slider coordinates must be supplied after
viewing each real challenge image. This tool never reads CAPTCHA answers from
Redis, disables validation, seeds accounts, or retries an uncertain write.
"""
from __future__ import annotations

import argparse
import base64
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import hashlib
import http.client
import json
import math
import os
from pathlib import Path
import re
import secrets
import stat
import sys
import threading
import time
from urllib.parse import urlsplit

RUNTIME=Path('/srv/morrow/runtime')
BASE=Path('/opt/morrow/releases/59f2c8b-7326eefda193')
STATE=RUNTIME/'r7-registration.private.json'
RESULT=RUNTIME/'result-r7-registration.json'
COUNT=20
PHONES=tuple(f'199000000{i:02d}' for i in range(20,40))
REGISTER='mall4cloud_user/ua/user/register'
RESULTS=defaultdict(list)
MUTEX=threading.Lock()

class Stop(Exception):
    """Fixed codes only. Never include request bodies or server text."""

def require(value,code):
    if not value:raise Stop(code)

def atomic(path,value):
    require(not path.is_symlink(),'UNSAFE_OUTPUT')
    payload=json.dumps(value,ensure_ascii=False,allow_nan=False)
    temporary=path.with_name(path.name+'.writing')
    fd=os.open(temporary,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
    try:
        with os.fdopen(fd,'w',encoding='utf8') as stream:
            stream.write(payload);stream.flush();os.fsync(stream.fileno())
        temporary.replace(path)
    except BaseException:
        temporary.unlink(missing_ok=True);raise

def read():
    require(STATE.is_file() and not STATE.is_symlink(),'MISSING_MANIFEST')
    st=STATE.stat()
    require(st.st_uid==0 and not st.st_mode&0o077,'UNSAFE_MANIFEST')
    value=json.loads(STATE.read_text(encoding='utf8'))
    require(value['schema']=='morrow-r7-registration-v1' and len(value['people'])==COUNT,'INVALID_MANIFEST')
    require(tuple(x['phone'] for x in value['people'])==PHONES,'WRONG_PHONE_SCOPE')
    require(value['phase'] in ['READY','REGISTERING','REGISTERED','VERIFIED','RETIRED','HOLD'],'INVALID_PHASE')
    require(re.fullmatch('[A-Za-z0-9_.-]{1,32}',value['agreementVersion']),'INVALID_TERMS_VERSION')
    return value

def save(value):
    value['updatedUtc']=time.strftime('%FT%TZ',time.gmtime());atomic(STATE,value)

def api(name,path,body=None,token=None,direct=False,binary=False):
    # A direct sink request has no Forwarded or X-Forwarded-* headers.
    require(path.startswith('/') if direct else not path.startswith('/'),'INVALID_LOCAL_PATH')
    headers={'locale':'zh_CN','Content-Type':'application/json'}
    if token:headers['Authorization']=token
    connection=http.client.HTTPConnection('127.0.0.1',9101 if direct else 5180,timeout=35)
    started=time.monotonic();status=0;code='NO_RESPONSE';ok=False
    try:
        payload=None if body is None else json.dumps(body).encode('utf8')
        connection.request('GET' if payload is None else 'POST',path if direct else '/api/'+path,payload,headers)
        response=connection.getresponse();status=response.status
        data=response.read(1048577)
        require(len(data)<=1048576,'RESPONSE_TOO_LARGE')
        if binary:
            require(status==200 and response.getheader('Content-Type','').startswith('image/'),'IMAGE_UNAVAILABLE')
            ok=True;code='IMAGE';return data
        value=json.loads(data)
        if direct:
            require(status==200 and value.get('mode')=='TEST_SINK_NO_DELIVERY' and re.fullmatch('[0-9]{6}',value.get('code','')),'SINK_UNAVAILABLE')
            ok=True;code='TEST_SINK';return value
        raw=value.get('code')
        code=raw if isinstance(raw,str) and re.fullmatch('00000|[A-Z][A-Z0-9_]{1,47}',raw) else 'INVALID_RESPONSE'
        ok=status==200 and code=='00000'
        return {'http':status,'code':code,'data':value.get('data'),'mode':response.getheader('X-Morrow-Sms-Mode')}
    except Stop:raise
    except Exception as error:
        code=type(error).__name__;raise Stop('TRANSPORT_OR_RESPONSE_UNKNOWN') from None
    finally:
        connection.close()
        with MUTEX:RESULTS[name].append((status,code,ok,started,time.monotonic()))

def success(value):
    require(value['http']==200 and value['code']=='00000','API_REJECTED_'+value['code'])
    return value['data']

def metrics():
    output={}
    for name,entries in RESULTS.items():
        ms=sorted(round((end-start)*1000,2) for _,_,_,start,end in entries)
        starts=[row[3] for row in entries]
        output[name]={'attempted':len(entries),'success':sum(row[2] for row in entries),
                      'http':dict(Counter(row[0] for row in entries)),'codes':dict(Counter(row[1] for row in entries)),
                      'p50Ms':ms[math.ceil(.5*len(ms))-1],'p95Ms':ms[math.ceil(.95*len(ms))-1],
                      'p99Ms':ms[math.ceil(.99*len(ms))-1],'maxMs':ms[-1],
                      'startSpreadMs':round((max(starts)-min(starts))*1000,2),
                      'peakRequests':max(sum(a<=t<b for _,_,_,a,b in entries) for t in starts)}
    return output

@contextmanager
def environment():
    require(__debug__ and sys.platform=='linux' and os.geteuid()==0,'LINUX_TEST_ONLY')
    require(Path.cwd()==BASE and Path(__file__).resolve().parent==RUNTIME,'WRONG_DEPLOYMENT')
    require(not RUNTIME.is_symlink() and RUNTIME.stat().st_uid==0 and not RUNTIME.stat().st_mode&0o077,'UNSAFE_RUNTIME')
    os.umask(0o077);sys.path[:0]=[str(RUNTIME),'infra/linux']
    import fcntl
    import ecs_runtime as e,demo_cloud as d,cloud_r7_candidate as c
    c.guard();c.mounted(True)
    cfg=e.read_settings(e.ENV);e.validate(cfg,cfg['MORROW_HOST_IP'])
    require(cfg['MORROW_AUTH_SMS_TEST_SINK_ENABLED']=='true','SMS_TEST_MODE_REQUIRED')
    with (RUNTIME/'trade.lock').open('a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        yield lambda statement:d.sql(d.owned(e.PROJECT,'mysql'),statement)

def phone_sql():return ','.join("'"+p+"'" for p in PHONES)

def init(sql):
    require(not STATE.exists() and not RESULT.exists(),'ROUND_ALREADY_EXISTS')
    raw=sql("SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE username IN ("+phone_sql()+");")
    require(raw=='0','SYNTHETIC_PHONES_ALREADY_USED')
    site=success(api('site','mall4cloud_platform/ua/site-config'))
    version=site.get('agreementVersion')
    require(isinstance(version,str) and re.fullmatch('[A-Za-z0-9_.-]{1,32}',version),'NO_VALID_TERMS_VERSION')
    terms=success(api('terms','mall4cloud_platform/ua/documents/TERMS'))
    require(terms.get('type')=='TERMS' and terms.get('version')==version and terms.get('content'),'TERMS_NOT_PUBLISHED')
    value={'schema':'morrow-r7-registration-v1','phase':'READY','mode':'TEST_SINK_NO_DELIVERY','agreementVersion':version,
           'people':[{'index':i,'phone':phone,'password':'R7!a'+secrets.token_hex(7),'nickName':f'r7-register-{i:02d}',
                      'challenge':None,'proof':None,'sms':None,'registration':None,'token':None,'userId':None} for i,phone in enumerate(PHONES)],
           'requests':[],'checks':{},'startedUtc':time.strftime('%FT%TZ',time.gmtime())}
    save(value);print('Initialized 20 absent synthetic recipients; no accounts were seeded')

def image_path(challenge,kind):
    token=challenge['captchaToken']
    parsed=urlsplit(challenge[kind+'Url'])
    expected='/api/mall4cloud_auth/ua/captcha/image/'+token+'/'+kind
    require(parsed.path==expected and not parsed.query and not parsed.fragment,'INVALID_IMAGE_PATH')
    return parsed.path.removeprefix('/api/')

def challenge(value,index):
    person=value['people'][index]
    require(value['phase']=='READY' and person['sms'] is None and person.get('pending') is None,'SLOT_NOT_AVAILABLE')
    # A challenge creation has no SMS or account side effect; old challenge images remain evidence.
    data=success(api('captchaGet','mall4cloud_auth/ua/captcha/get',{'captchaType':'blockPuzzle','clientNonce':'r7-registration-'+secrets.token_hex(12)}))
    require(isinstance(data,dict) and re.fullmatch('[A-Za-z0-9_-]{1,80}',data.get('captchaToken','')),'INVALID_CHALLENGE')
    person['challenge']=data;person['proof']=None;save(value)
    generation=sum(1 for p in RUNTIME.glob(f'r7-captcha-{index:02d}-*-background.*'))+1
    outputs=[]
    for kind in ['background','piece']:
        blob=api('captchaImage',image_path(data,kind),binary=True)
        suffix='png' if blob.startswith(bytes([137])+b'PNG') else 'jpg' if blob.startswith(bytes([255,216,255])) else 'gif' if blob.startswith(b'GIF') else 'webp' if blob[:4]==b'RIFF' else None
        require(suffix is not None,'UNKNOWN_CAPTCHA_IMAGE_FORMAT')
        path=RUNTIME/f'r7-captcha-{index:02d}-{generation}-{kind}.{suffix}'
        require(not path.exists() and not path.is_symlink(),'IMAGE_EXISTS')
        fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
        with os.fdopen(fd,'wb') as stream:stream.write(blob)
        outputs.append(str(path))
    person['challengeImages']=outputs;save(value)
    print(json.dumps({'index':index,'images':outputs,'expiresAt':data['expiresAt'],'next':'solve --slot N --x PIXELS; y is fixed at 5'}))

def encrypt_point(token,x):
    # Same public browser-envelope protocol as frontend auth.ts, no secret-key recovery.
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    require(type(x) is int and 0<=x<=400 and re.fullmatch('[A-Za-z0-9_-]{1,80}',token),'INVALID_COORDINATE')
    iv=secrets.token_bytes(12);point=json.dumps({'x':x,'y':5},separators=(',',':')).encode()
    cipher=AESGCM(hashlib.sha256(token.encode()).digest()).encrypt(iv,point,token.encode())
    return base64.urlsafe_b64encode(iv+cipher).decode().rstrip('=')

def solve(value,index,x):
    person=value['people'][index]
    require(value['phase']=='READY' and person['challenge'] and person['sms'] is None and not person.get('pending'),'SLOT_NOT_AVAILABLE')
    person['pending']='CAPTCHA_CHECK';save(value)
    result=api('captchaCheck','mall4cloud_auth/ua/captcha/check',{'captchaToken':person['challenge']['captchaToken'],
                   'encryptedPoint':encrypt_point(person['challenge']['captchaToken'],x)})
    if result['code']=='CAPTCHA_INVALID':
        person['pending']=None;person['challenge']=None;save(value);raise Stop('REAL_SLIDER_REJECTED')
    proof=success(result)
    require(isinstance(proof.get('captchaVerification'),str) and proof.get('expiresAt'),'INVALID_PROOF')
    person['proof']=proof;person['pending']='SMS_SEND';save(value)
    sent=api('smsSend','mall4cloud_auth/ua/sms',{'phone':person['phone'],'scene':'REGISTER','captchaVerification':proof['captchaVerification']})
    sms=success(sent)
    require(sent['mode']=='TEST_SINK_NO_DELIVERY' and isinstance(sms.get('requestId'),str) and re.fullmatch('[A-Za-z0-9_-]{1,80}',sms['requestId']),'NOT_LOCAL_TEST_SMS')
    person['sms']={'requestId':sms['requestId'],'code':None,'receivedUnix':time.time(),'expiresIn':sms.get('expiresIn',0)};person['pending']='SINK_READ';save(value)
    received=api('smsSink','/ua/local-test/sms/'+person['phone']+'/'+sms['requestId'],direct=True)
    person['sms']['code']=received['code'];person['pending']=None;save(value)
    print(json.dumps({'prepared':sum(p['sms'] is not None and p['sms'].get('code') is not None for p in value['people']),'total':COUNT,'index':index}))

def body(value,person):
    require(person['sms'] and re.fullmatch('[0-9]{6}',person['sms'].get('code') or ''),'MISSING_SMS')
    return {'userName':person['phone'],'password':person['password'],'smsRequestId':person['sms']['requestId'],
            'smsCode':person['sms']['code'],'agreementVersion':value['agreementVersion'],'nickName':person['nickName']}

def register(value):
    require(value['phase']=='READY' and all(p['sms'] and not p.get('pending') for p in value['people']),'NOT_ALL_CODES_READY')
    require(all(time.time()-p['sms']['receivedUnix']<min(480,p['sms']['expiresIn']-20) for p in value['people']),'SMS_TOO_OLD_FOR_BATCH')
    first=value['people'][0];request=body(value,first)
    wrong=dict(request,agreementVersion='')
    value['checks']['missingAgreement']=api('missingAgreement',REGISTER,wrong)['code']
    require(value['checks']['missingAgreement']=='VALIDATION_FAILED','AGREEMENT_NOT_ENFORCED')
    wrong=dict(request,smsCode='000000' if request['smsCode']!='000000' else '000001')
    value['checks']['wrongSms']=api('wrongSms',REGISTER,wrong)['code']
    require(value['checks']['wrongSms']=='SMS_CODE_INVALID','WRONG_CODE_NOT_REJECTED')
    # Include a same-phone/same-code pair in the same wave, not a second seeded account.
    jobs=list(range(COUNT))+[0];gate=threading.Barrier(len(jobs),timeout=20)
    value['phase']='REGISTERING';value['requests']=[{'index':index,'state':'PENDING'} for index in jobs];save(value)
    def go(job):
        i=jobs[job];gate.wait()
        try:return job,api('register',REGISTER,body(value,value['people'][i]))
        except Stop:return job,{'http':0,'code':'UNKNOWN','data':None}
    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:replies=list(pool.map(go,range(len(jobs))))
    for job,result in replies:
        row=value['requests'][job];row.update(state='RECORDED',http=result['http'],code=result['code'])
    good=Counter(row['index'] for row in value['requests'] if row['http']==200 and row['code']=='00000')
    failures=[r for r in value['requests'] if r['code']!='00000']
    value['checks']['registrationSuccess']=sum(good.values());value['checks']['duplicateReplyCodes']=[x['code'] for x in failures]
    valid=(good==Counter(range(COUNT)) and len(failures)==1 and failures[0]['index']==0
           and failures[0]['code'] in ['PHONE_ALREADY_REGISTERED','SMS_CODE_INVALID'])
    value['phase']='REGISTERED' if valid else 'HOLD';save(value)
    require(valid,'REGISTRATION_WAVE_FAILED_OR_UNKNOWN')
    print('20 unique registrations succeeded; one duplicate request rejected; inspect audit before further writes')

def session_verify(value):
    require(value['phase']=='REGISTERED','REGISTRATION_NOT_CONFIRMED')
    gate=threading.Barrier(COUNT,timeout=20)
    def go(person):
        gate.wait();reply=api('login','mall4cloud_auth/ua/login',{'principal':person['phone'],'credentials':person['password'],'sysType':0})
        auth=success(reply)
        require(isinstance(auth.get('accessToken'),str) and auth.get('sysType')==0,'INVALID_CONSUMER_SESSION')
        with MUTEX:person['token']=auth['accessToken'];save(value)
        try:
            profile=success(api('profile','mall4cloud_user/a/user/simple_info',token=person['token']))
            require(profile.get('phone')==person['phone'] and profile.get('nickname')==person['nickName'] and re.fullmatch('[1-9][0-9]{0,18}',str(profile.get('userId',''))),'PROFILE_MISMATCH')
            with MUTEX:person['userId']=str(profile['userId']);save(value)
        finally:
            success(api('logout','mall4cloud_auth/login_out',{},token=person['token']))
            with MUTEX:person['token']=None;save(value)
    with ThreadPoolExecutor(max_workers=COUNT) as pool:list(pool.map(go,value['people']))
    require(all(p['userId'] and p['token'] is None for p in value['people']),'UNRESOLVED_SESSION')
    require(len({p['userId'] for p in value['people']})==COUNT,'DUPLICATE_USER_ID')
    # Original code replay is rejected for the already registered phone.
    value['checks']['duplicateAfterRegistration']=api('duplicateAfterRegistration',REGISTER,body(value,value['people'][0]))['code']
    require(value['checks']['duplicateAfterRegistration']=='PHONE_ALREADY_REGISTERED','DUPLICATE_ACCOUNT_ACCEPTED')
    value['phase']='VERIFIED';save(value)

def audit(value,sql):
    require(value['phase'] in ['REGISTERED','VERIFIED','RETIRED','HOLD'],'NOT_REGISTERED')
    rows=sql("SELECT username,user_id,status FROM mall4cloud_auth.auth_account WHERE username IN ("+phone_sql()+") AND sys_type=0 AND tenant_id IS NULL ORDER BY username;")
    parsed=[line.split() for line in rows.splitlines()]
    unique=(len(parsed)==COUNT and len({r[0] for r in parsed})==len({r[1] for r in parsed})==COUNT and tuple(r[0] for r in parsed)==PHONES)
    require(unique,'REGISTRATION_CARDINALITY_MISMATCH')
    ids=','.join(r[1] for r in parsed)
    require(all(re.fullmatch('[1-9][0-9]{0,18}',row[1]) for row in parsed),'INVALID_USER_ID')
    status='0' if value['phase']=='RETIRED' else '1'
    require(all(row[2]==status for row in parsed),'UNEXPECTED_ACCOUNT_STATUS')
    for person,row in zip(value['people'],parsed):
        require(person['userId'] in [None,row[1]],'USER_MAPPING_CHANGED');person['userId']=row[1]
    consent=sql("SELECT COUNT(*),COUNT(DISTINCT user_id),SUM(document_version='"+value['agreementVersion']+"' AND document_type='TERMS' AND source='AUTH-008') FROM mall4cloud_user.user_legal_consent WHERE user_id IN ("+ids+");")
    require([int(n) for n in consent.split()]==[COUNT,COUNT,COUNT],'CONSENT_MISMATCH')
    people=sql("SELECT COUNT(*),COUNT(DISTINCT user_id),SUM(status="+status+") FROM mall4cloud_user.user WHERE user_id IN ("+ids+");")
    require([int(n) for n in people.split()]==[COUNT,COUNT,COUNT],'USER_STATUS_MISMATCH')
    import ecs_runtime as e,demo_cloud as d
    keys=['mall4cloud_oauth:token:uid_to_access:0:'+row[1] for row in parsed]
    raw=d.docker('exec',d.owned(e.PROJECT,'redis'),'sh','-c','REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli -n 0 --raw EXISTS "$@"','sh',*keys)
    require(raw.isdecimal() and int(raw)==0,'SESSION_REMAINS')
    counts={'authAccounts':COUNT,'uniqueUsers':COUNT,'consents':COUNT,'sessions':0,'allOwned':True}
    value['audit']=counts;save(value);return counts

def public(value):
    return {'mode':'TEST_SINK_NO_DELIVERY','schema':'r7-registration-summary-v1','phase':value['phase'],
            'requestedUniquePhones':COUNT,'attemptedRegistrationRequests':len(value['requests']),
            'checks':value.get('checks',{}),'audit':value.get('audit'),'operations':value.get('stageOperations',{}),
            'captchaMethod':'REAL_CHALLENGE_WITH_OPERATOR_SUPPLIED_SLIDER_COORDINATES',
            'captchaBypass':False,'registrationSeeded':False,'smsDeliveredToCarrier':False,
            'notRun':['real SMS delivery','IP limit exhaustion','expired-code 10-minute wait','phone cooldown with a second valid CAPTCHA proof'],
            'ok':value['phase']=='VERIFIED' and value.get('audit',{}).get('sessions')==0}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['init','challenge','solve','register','verify','audit','status'])
    parser.add_argument('--slot',type=int)
    parser.add_argument('--x',type=int)
    args=parser.parse_args()
    require((args.action in ['challenge','solve'])==(args.slot is not None),'SLOT_ARGUMENT')
    require(args.slot is None or 0<=args.slot<COUNT,'SLOT_RANGE')
    require((args.action=='solve')==(args.x is not None),'COORDINATE_ARGUMENT')
    with environment() as sql:
        if args.action=='init':init(sql);return 0
        value=read()
        if args.action=='challenge':challenge(value,args.slot);return 0
        if args.action=='solve':solve(value,args.slot,args.x);return 0
        try:
            if args.action=='register':
                require(not (RUNTIME/'result-r7-registration-register.json').exists(),'ORIGINAL_RESULT_EXISTS');register(value)
            elif args.action=='verify':session_verify(value);audit(value,sql)
            elif args.action=='audit':audit(value,sql)
        finally:
            if args.action in ['register','verify','audit']:
                value.setdefault('stageOperations',{})[args.action]=metrics();save(value)
                result=public(value)
                # Export no passwords, phones, OTPs, tokens, request IDs or account IDs.
                serialized=json.dumps(result,ensure_ascii=False)
                require(not re.search(r'(?i)"(?:phone|password|code|token|accessToken|userId|requestId|smsRequestId)"\s*:',serialized),'PRIVATE_RESULT_FIELD')
                evidence=RUNTIME/('result-r7-registration-'+args.action+'.json')
                if not evidence.exists():atomic(evidence,result)
                atomic(RESULT,result)
        print(json.dumps(public(value)),flush=True)
    return 0

if __name__=='__main__':
    try:raise SystemExit(main())
    except Stop as error:
        print(json.dumps({'ok':False,'reason':str(error)}),flush=True);raise SystemExit(3)
