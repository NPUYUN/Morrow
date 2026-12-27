"""Initialize missing public/legal configuration in the dedicated synthetic local project only."""
import argparse
import json
from pathlib import Path
import re
import subprocess
from management_demo_context import parse_env_file
from complete_runtime import is_private_runtime_file

root=Path(__file__).resolve().parents[3]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--env-file',type=Path,required=True)
parser.add_argument('--project',required=True)
args=parser.parse_args()
filename=args.env_file.resolve(strict=True)
if not is_private_runtime_file(filename,root) or not re.fullmatch(r'morrow-[a-z0-9-]+',args.project):raise SystemExit('Dedicated ignored environment required')
config=parse_env_file(filename)
if config.get('MORROW_COMPOSE_PROJECT')!=args.project:raise SystemExit('Project differs from private environment')
containers=subprocess.run(['docker','ps','--filter','label=com.docker.compose.project='+args.project,'--filter','label=com.docker.compose.service=mysql','--format','{{.ID}}'],capture_output=True,text=True,check=True).stdout.split()
if len(containers)!=1:raise SystemExit('Expected one dedicated MySQL')
def sql(value):
 result=subprocess.run(['docker','exec','-i',containers[0],'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -B -uroot --default-character-set=utf8mb4'],input=value.encode(),capture_output=True)
 if result.returncode:raise RuntimeError('Public fixture SQL failed; no credentials printed')
 return result.stdout.decode().strip()
def literal(value):return 'CONVERT(0x'+value.encode().hex()+' USING utf8mb4)'
rows=sql("SELECT param_key,HEX(param_value) FROM mall4cloud_platform.sys_config WHERE param_key LIKE 'site.%';")
existing={line.split('\t')[0]:bytes.fromhex(line.split('\t')[1] if '\t' in line else '').decode() for line in rows.splitlines() if line}
site_origin=config.get('MORROW_SITE_PUBLIC_ORIGIN','http://127.0.0.1:5180').rstrip('/')
defaults={'site.name':'Morrow 本地商城','site.logoUrl':site_origin+'/consumer/daily-inspiration.jpg','site.customerService':'本地合成数据演示，请勿填写真实个人资料','site.agreementVersion':'local-complete-v1','site.privacyVersion':'local-complete-v1'}
for kind,key in [('TERMS','agreementVersion'),('PRIVACY','privacyVersion'),('SHOP_RULES',None)]:
 version=(existing.get('site.'+key) or defaults['site.'+key]) if key else 'local-complete-v1'
 defaults['site.document.'+kind]=json.dumps({'type':kind,'version':version,'title':{'TERMS':'本地演示用户协议','PRIVACY':'本地演示隐私说明','SHOP_RULES':'本地演示店铺规则'}[kind],'content':'本环境仅用于课程软件演示和合成数据验证。支付、短信、物流使用明确的TEST渠道，不发生真实资金交易或真实投递。请使用虚构资料。登录凭据和敏感配置仅保存在本机私有目录。','effectiveAt':'2026-12-01T00:00:00Z'},ensure_ascii=False)
statements=[]
for key,value in defaults.items():
 if existing.get(key):continue
 statements.append('INSERT INTO mall4cloud_platform.sys_config(param_key,param_value,remark) VALUES('+','.join(map(literal,[key,value,'Dedicated local complete software fixture']))+') ON DUPLICATE KEY UPDATE param_value=IF(param_value=\'\',VALUES(param_value),param_value);')
if statements:sql('START TRANSACTION;\n'+'\n'.join(statements)+'\nCOMMIT;')
print('Prepared missing local public/legal settings; existing nonempty publications retained.')
