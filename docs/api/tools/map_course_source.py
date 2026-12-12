"""Keep the 220 course source entries, including misspellings and unspecified methods."""
import csv,json,re,html
from pathlib import Path
ROOT=Path(__file__).resolve().parents[3]
book=ROOT/'docs/网上商城系统--软件需求规格说明书.md'
spec=json.loads((ROOT/'docs/api/openapi-v1.json').read_text(encoding='utf-8'))
def normal(value):
 value=html.unescape(re.sub(r'<br\s*/?>','',value,flags=re.I))
 value=re.sub(r'\s+','',value);value=re.sub(r'^https?://[^/]+','',value)
 return re.sub(r'/+','/',value).rstrip('/')
def pattern(value):return re.sub(r'\{[^}]*\}','{}',normal(value)).lower()
ops={operation['operationId']:(method.upper(),route,operation) for route,methods in spec['paths'].items() for method,operation in methods.items()}
aliases={}
reasons={}
def alias(scope,numbers,ids,reason):
 for number in numbers:
  key=f'R-{scope}-{number:03d}';aliases[key]=ids.split();reasons[key]=reason
for scope in 'UMP':alias(scope,[2],'AUTH-002','退出改为需原Token的POST，移除源ua公开前缀')
alias('U',[4,5],'FILE-001 FILE-002 FILE-003','以场景受限上传票据、完成扫描和READY状态替代上游通用OSS上传')
alias('U',[8],'SHOP-001 M-SHOP-01','消费者查看本人入驻申请；经营资料使用独立商家身份，不隐式提升消费者')
alias('U',[9],'SHOP-002 SHOP-003 AUTH-016','消费者先提交入驻并审核/激活，不能直接开店')
alias('U',[15],'ORD-004 ORD-007','源cancal拼写勘误；未付款取消与已付款未发货取消分开')
alias('U',[18],'TRD-001 TRD-005','源confirm断行勘误；购物车与立即购买使用服务端报价')
alias('U',[19],'TRD-002 TRD-003','服务端报价一次消费、原提交键和报价恢复替代旧提交')
alias('U',[20,22],'PAY-001 PAY-003','先读本人支付组，再查原支付尝试，不信任浏览器金额或订单拼接')
alias('U',[21],'PAY-002','使用本人支付组的逐笔渠道尝试和支付证明')
alias('U',[23],'PAY-003','源回调仅供应商受保护适配器/签名入口；客户端只查原尝试，不开放公共强制成功')
alias('U',[24],'CAT-001','商品筛选属性来自真实搜索聚合，不保留独立的无限制属性枚举')
alias('U',[26,27],'CAT-009 CAT-001','品牌字典与搜索分类聚合承担推荐/筛选')
alias('U',[28],'CAT-002','统一平台/店铺分类树，按父级取子节点')
alias('U',[31,36,37],'CART-001','完整购物车投影包含有效行、数量、金额及失效原因')
alias('U',[33],'CART-001 CART-004','读取本人项后批量删除，禁止无范围清表')
alias('U',[34],'CART-003 TRD-001','源chek拼写勘误；选中项与最终报价均由服务端校验')
alias('U',[38,39,40,41,42],'TRD-001 TRD-002 PAY-004','停用直接库存锁CRUD；仅订单预占/核销/关闭释放可改变库存锁')
alias('U',[44],'CAT-001','统一商品搜索simple_page含实际聚合，保留筛选与分页')
alias('U',[46],'ADDR-006','按父地区取真实地区层级，避免全量重复接口')
alias('U',[54],'MEM-002','源ma分段勘误；从Token读取本人资料')
alias('U',[55],'MEM-003','源ma分段勘误；本人资料写入使用版本与READY头像')
for scope in 'MP':
 alias(scope,[5,7],'FILE-001 FILE-002 FILE-003','停用原可任意保存/修改附件记录；改为真实对象上传、扫描READY和归属引用')
 alias(scope,[6,9,10],'FILE-003','附件按业务场景和本人/tenant引用读取；不提供跨业务公共材料库')
 alias(scope,[8,13],'FILE-004','仅可删除本人未引用文件，已引用文件由业务释放引用后回收')
 alias(scope,[11,12],'FILE-001 FILE-003','旧附件组写入口停用；由上传scene、业务context及引用关系组织文件')
 alias(scope,[55 if scope=='M' else 78],'ADM-SESSION-01','当前身份可见菜单ID来自已验证RBAC会话，不允许指定他人身份')
 alias(scope,[56 if scope=='M' else 79],'ADM-MENU-07','菜单和权限树统一返回实际授权资源')
 alias(scope,[61 if scope=='M' else 84],'ADM-SESSION-01','按钮权限来自当前Token会话permissions，不接受客户端权限声明')
alias('M',[19],'ADM-SESSION-01','当前登录商家身份和tenant来自RBAC自有会话')
alias('M',[33],'ADM-ATTR-06','属性按商品分类筛选，维护仍受本店/平台目录权限约束')
alias('M',[37],'ADM-CAT-01 ADM-CAT-06','分类分页/平台树支持按父节点组织，不使用源不存在的路径')
alias('M',[45],'M-PROD-06','上下架由当前版本和本店归属校验')
alias('M',[46],'M-PROD-04 M-STOCK-02','商品修订和库存追加分离，禁止直接任意覆盖库存')
alias('M',[69],'M-PROD-01','商家商品检索读取本店权威管理分页，不依赖公开搜索索引')
alias('M',[70,71],'M-ORD-01 M-ORD-02','停用商家全体消费者枚举；只读本店订单内必要收件信息')
alias('M',[72],'P-MEMBER-03','商家不能修改消费者主档；仅平台具会员写权限且有审计')
alias('P',[25],'P-SHOP-02','源ttp拼写勘误，店铺详情由平台权限控制')
alias('P',[26],'P-SHOP-03','源ttp拼写勘误；手工建店保留平台权限，消费者走入驻审核')
alias('P',[34],'ADM-SESSION-01','当前平台身份来自RBAC自有会话')
alias('P',[46],'ADM-ATTR-06','按分类维护属性，字段与归属采用冻结契约')
alias('P',[50],'ADM-CAT-01 ADM-CAT-06','分类分页/平台树覆盖父级查询')
alias('P',[57,58,59,60,61],'TRD-002 PAY-004','停用平台直接库存锁CRUD；预占/核销/释放走原订单事务')
alias('P',[64],'P-PROD-09 P-PROD-10','平台审核与违规下架，不能冒充商家商品上下架')
alias('P',[65],'ADM-PROD-02 P-PROD-09','平台读取并审核商品；内容修订由所属商家提交，禁止跨店直接覆盖')
alias('P',[92],'P-PROD-01','平台商品检索使用受权限约束的权威管理分页')

rows=[];scope=None;page=None;active=False
for line_number,line in enumerate(book.read_text(encoding='utf-8').splitlines(),1):
 found=re.search(r'<!-- page (\d+) -->',line)
 if found:page=found.group(1)
 if line.startswith('# 5接口'):active=True
 if active and line.startswith('# 6'):break
 if not active:continue
 found=re.search(r'<!-- page (\d+) -->',line)
 if found:page=found.group(1)
 if line.startswith('# 5.1'):scope='U'
 if line.startswith('# 5.2'):scope='M'
 if line.startswith('# 5.3'):scope='P'
 match=re.match(r'^\|\s*(\d+)\s*\|\s*(.*?)\s*\|\s*(.*?)\s*\|$',line)
 if match and scope:rows.append({'sourceId':f'R-{scope}-{int(match[1]):03d}','page':page,'line':line_number,'rawUrl':match[2],'rawFunction':match[3]})
 elif rows and re.match(r'^\|\s*\|',line):
  cells=line.split('|');rows[-1]['rawUrl']+=cells[2].strip();rows[-1]['rawFunction']+=cells[3].strip()
for row in rows:
 url=normal(row['rawUrl']);name=normal(row['rawFunction']);method='DELETE' if '删除' in name else 'PUT' if any(v in name for v in ['更新','修改','启用','停用','禁用']) else 'POST' if any(v in name for v in ['保存','添加','新增','创建','提交','登录','支付','上传']) else 'GET'
 matches=[key for key,(verb,route,_) in ops.items() if pattern(route)==pattern(url) and (verb==method or len([x for x in ops.values() if pattern(x[1])==pattern(url)])==1)]
 matches=aliases.get(row['sourceId'],matches)
 row.update(normalizedPath=url,methodInSource='UNSPECIFIED',actionMethodHint=method,finalOperations='|'.join(matches),finalMethodsAndPaths=' | '.join(ops[key][0]+' '+ops[key][1] for key in matches),decision=('REPLACED_OR_RESTRICTED' if row['sourceId'] in aliases else 'REUSED') if matches else 'REVIEW_REQUIRED',decisionReason=reasons.get(row['sourceId'],'按原动作对应冻结方法；源表未声明HTTP方法，actionMethodHint仅为检索提示'),sourceEvidence=' | '.join(e['source']+':'+str(e['line']) for key in matches for e in ops[key][2].get('x-source-evidence',[])),runtimeEvidence='见本地完整软件接口执行清单；源码映射不证明运行通过')
target=ROOT/'docs/api/课程220条源操作映射.csv'
with target.open('w',encoding='utf-8',newline='') as stream:
 writer=csv.DictWriter(stream,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
assert len(rows)==220 and {k:sum(r['sourceId'].startswith('R-'+k+'-') for r in rows) for k in 'UMP'}=={'U':56,'M':72,'P':92}
print('entries',len(rows),'mapped',sum(bool(r['finalOperations']) for r in rows))
for row in rows:
 if not row['finalOperations']:print(row['sourceId'],row['normalizedPath'],normal(row['rawFunction']))
