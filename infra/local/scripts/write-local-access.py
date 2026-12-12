"""Write UI demo credentials only to the dedicated ignored runtime directory."""
import argparse
import os
from pathlib import Path
import json
from complete_runtime import is_private_runtime_file

root=Path(__file__).resolve().parents[3]
parser=argparse.ArgumentParser()
parser.add_argument('--env-file',type=Path,required=True)
args=parser.parse_args()
env=args.env_file.resolve(strict=True)
if not is_private_runtime_file(env,root):raise SystemExit('Use the dedicated ignored environment')
values={}
for line in env.read_text(encoding='utf-8-sig').splitlines():
    if '=' in line and not line.lstrip().startswith('#'):
        key,value=line.split('=',1);values[key.strip()]=value.strip()
state_path=env.parent/'complete-business-state.json'
state=json.loads(state_path.read_text(encoding='utf-8-sig')) if state_path.exists() else {}
rows=[('消费者',5180,'MORROW_DEMO_PHONE','MORROW_DEMO_PASSWORD'),('第二消费者',5180,'MORROW_TEST_PHONE','MORROW_TEST_PASSWORD'),('第一店管理',5181,'MORROW_SHOP_MANAGER_USERNAME','MORROW_SHOP_MANAGER_PASSWORD'),('第二店管理',5181,'MORROW_SECOND_SHOP_MANAGER_USERNAME','MORROW_SECOND_SHOP_MANAGER_PASSWORD'),('平台管理',5182,'MORROW_PLATFORM_MANAGER_USERNAME','MORROW_PLATFORM_MANAGER_PASSWORD'),('受限商家',5181,'MORROW_DEMO_SHOP_USERNAME','MORROW_DEMO_SHOP_PASSWORD'),('受限平台',5182,'MORROW_PLATFORM_USERNAME','MORROW_PLATFORM_PASSWORD')]
body='# 本机私有访问凭据\n\n仅用于专用本地合成数据环境。不要提交或复制到公开交付文档。\n\n| 身份 | 入口 | 账号 | 密码 |\n| --- | --- | --- | --- |\n'
for label,port,principal,password in rows:
    if values.get(principal) and values.get(password):body+=f'| {label} | http://127.0.0.1:{port} | {values[principal]} | {values[password]} |\n'
app=state.get('applicationApproved',{})
if app.get('merchantActivated'):
    body+=f"| 新入驻负责人 | http://127.0.0.1:5181 | {app['merchantUserName']} | {state['credentials']['merchantPassword']} |\n"
if state.get('credentials',{}).get('paymentPassword'):
    body+='\n首个消费者的余额支付密码：'+state['credentials']['paymentPassword']+'\n'
body+='\n消费者可使用本地密码登录；短信使用 TEST 收件箱，不真实发送。余额为本机 TEST 入账形成的真实本地账本。资金测试入账只开放给独立平台管理账号。\n'
target=env.parent/'LOCAL-ACCESS.md'
descriptor=os.open(target,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
with os.fdopen(descriptor,'w',encoding='utf-8') as stream:stream.write(body)
if os.name!='nt':os.chmod(target,0o600)
print('Private access file written:',target)
