"""Build delivery records only after all required minimum business reports pass."""
import argparse,csv,json,re
from pathlib import Path
root=Path(__file__).resolve().parents[3]
parser=argparse.ArgumentParser();parser.add_argument('--runtime',type=Path,required=True);args=parser.parse_args()
runtime=args.runtime.resolve(strict=True)
if not runtime.is_relative_to((root/'infra/local/.runtime').resolve()):raise SystemExit('Dedicated ignored runtime required')
required=['onboarding','onboarding-product','marketing','channels','trade','exchange','fulfillment','operations','aftersales','zero-return','unknown','unknown-fresh','pickup-messages','maintenance','review-interactions','notices-audit','identity','financial-audit','platform-intervention','runtime-final']
reports={}
for name in required:
 report=json.loads((runtime/('business-'+name+'.json')).read_text(encoding='utf-8'))
 if not report.get('checks') or not all(c.get('passed') for c in report['checks']):raise SystemExit('Minimum phase has not passed: '+name)
 reports[name]=report
backend=json.loads((runtime/'backend-build.json').read_text(encoding='utf-8-sig'));sites=json.loads((runtime/'site-build.json').read_text(encoding='utf-8-sig'))
pids=json.loads((runtime/'backend-pids.json').read_text(encoding='utf-8-sig'))
if len(pids)!=12 or any(r.get('sourceFingerprint')!=backend['sourceFingerprint'] for r in pids.values()):raise SystemExit('Runtime/backend fingerprint mismatch')
def write(relative,text):
 path=root/relative;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(text,encoding='utf-8')
evidence='infra/local/.runtime/complete-local/'
matrix=['| 阶段 | 实际断言 | 证据 |','| --- | ---: | --- |']
for name,report in reports.items():matrix.append(f"| {name} | {len(report['checks'])} | `{evidence}business-{name}.json` |")
write('docs/交接/本地完整软件最终交付-2026-12-12.md',f'''# 本地完整软件交付

2026-12-12，分支 `feat/consumer-web-v0.1`。消费者 Web、商家 Web、平台 Web 及原生小程序17页已接入本地业务。十二应用使用当前产物启动，源指纹 `{backend['sourceFingerprint']}`；三站源指纹 `{sites['sourceFingerprint']}`。最终 Git 提交及逐文件摘要见移植包 `release-manifest.json`。

本地消费者入口 http://127.0.0.1:5180 ，商家 http://127.0.0.1:5181 ，平台 http://127.0.0.1:5182 ，网关 http://127.0.0.1:8000 。私有合成账号、密码和余额支付密码保存在 `{evidence}LOCAL-ACCESS.md`，不复制到公开文档。

统一入口为 `./infra/local/local.ps1 start|stop|status|logs`；日志可用 `./infra/local/local.ps1 logs -Service order`。start 会检查/迁移、准备配置和独立账号，并构建启动；stop 只停止登记的本项目进程和项目容器，保留数据卷。详情见[本地运行说明](../../infra/local/COMPLETE-LOCAL.md)、[用户指南](../使用指南-本地完整软件.md)及[管理运维](../管理与运维-本地完整软件.md)。

会员/等级与会员价、入驻审核开店/激活/上架、活动统一定价/库存及额度、三种外部TEST渠道和余额账本、购物车/立即购买/部分取消重报价、原意图UNKNOWN恢复、现金/余额/积分兑换售后、券与原积分批次恢复、履约评价、消息/TEST取件、首页楼层/Banner/活动配置均已走真实业务路径。补齐手机号换绑、短信登录、订单地址快照、TEST发票、平台介入、评价互动/举报、公告和审计。迁移570–670已在独立环境应用，保留原项目及卷，没有SQL制造付款、退款或订单终态。

以下报告使用合成数据和真实服务/中间件。不同阶段部分在此前候选完成，最终候选对本批改动做聚焦复核；不将累计报告当作最终版本全量回归。单元与关键事务检查见本机 `takeover/frozen-final-critical.log`（91项）和 `takeover/candidate9-focused-tests.log`（27项），两批存在重合。

'''+ '\n'.join(matrix)+'''

退款证据包括16200分余额原额返还且退款账本仅一次、1000积分回到原批次/原到期日、原店铺券与平台券恢复可用，以及现金/零现金售后按实际可再售数量唯一回库。细节见financial-audit报告。TEST取件预约不等于真实运输，零现金售后不调用外部付款/退款。手机号换绑检查包含原会话撤销和唯一脱敏安全消息。

[323条接口清单](本地完整软件接口执行清单-2026-12-11.csv)分别登记源码、HTTP观测和业务断言，不把路径存在或200当作通过；[220条课程源操作](../api/课程220条源操作映射.csv)保留原文、勘误及停用/替代理由。[课程与规则覆盖](本地完整软件课程与规则覆盖-2026-12-12.csv)逐项区分实现与验收。

三站正式构建、生产包隔离、角色包隔离、小程序类型/17页结构、契约结构与示例通过。Linux十二应用及中间件部署配置、脚本语法和不可变包摘要在本机核对；Linux容器实跑仍NOT_RUN。

后续整体回归、跨端设备验证、并发、性能、HA、故障及备份恢复演练按[整体测试计划](../testing/本地完整软件整体测试计划-2026-12-11.md)执行，尚未运行。真实微信AppID/AppSecret、合法HTTPS域名和订阅模板，以及真实支付/短信/物流适配与凭据属于外部接入条件；本地没有伪造微信身份或真实投递。Android工程/APK、华为云实际部署及课程最终材料未包含在本地交付完成判断中。
''')
write('docs/testing/本地完整软件整体测试计划-2026-12-11.md',f'''# 本地完整软件整体测试计划

形成日期2026-12-12，保留任务指定文件名。当前候选源指纹 `{backend['sourceFingerprint']}`，三站 `{sites['sourceFingerprint']}`，迁移至670；交付 Git 版本以移植包清单为准。最低业务报告已通过，以下整体验收尚未执行，状态均为NOT_RUN；不得引用最低自检代替完整验收。

在独立新项目、端口和运行目录准备数据，或先使用现有加密备份并验证恢复路径。保留 `morrow-complete` 和原项目数据；禁止清库、删卷、SQL修改终态或删除未知幂等记录。不同场景使用不同合成消费者、至少两店及受限/可写管理角色。真实供应商全关闭，显式开启专用TEST渠道；生产默认开关保持关闭。

按下表顺序开展，每项保存版本/配置摘要、请求ID、原body/version/key（秘密仅私有存储）、业务结果、账本/库存/权益及日志。对失败修复后仅重验相关部分，再做该部分回归。

| 顺序 | 场景 | 预期及通过门槛 |
| --- | --- | --- |
| 1 | 空环境初始化、已有670环境再启动、旧SQL摘要不匹配 | 正确增量迁移；重复启动不重建数据；损坏摘要停止，不偷偷改历史SQL |
| 2 | 密码/SMS登录、锁定、注册/协议、重置、换手机、会话切换 | 验证本人/场景/期限；换绑撤销旧会话；OTP/密码不落日志；过期与跨手机号证明拒绝 |
| 3 | 入驻草稿/READY材料/重提/并发通过/激活丢响应 | 审核结果可恢复；一申请一店一负责人；跨申请资质拒绝；不输出初始凭据 |
| 4 | 分类/品牌/属性/SKU/图/会员价/活动与索引 | 归属和READY引用完整；活动与会员价取低；下架/额度/库存变化重新校验；ES最终收敛 |
| 5 | CART/BUY_NOW、两店/券/积分/各省运费、快照 | 金额整数分总和一致；先店券后平台券再积分；门槛券前；服务端重价；同提交键一个结果 |
| 6 | 部分取消/改地址/重报价与UNKNOWN关闭恢复 | 保留原截止、原键和来源组；先查证/关闭旧尝试；差额迁移权益；未知不提前释放 |
| 7 | ALIPAY/WECHAT/PAYPAL TEST、BALANCE、零现金兑换 | 各渠道发起/查询/关闭/重复回调；余额证明绑定意图；同一组不能双扣；兑换不外付、不叠券/赠消费分 |
| 8 | 发货竞争、收货/隐藏、地址变更、TEST发票 | 发货与取消仅一个合法结果；改址独立快照、金额不变；私有凭证跨人/店拒绝；所有时间UTC |
| 9 | 现金/余额/券/积分/活动/零现金的部分与整单售后 | 累计上限正确；未验货不回库；重复退款和回库各一次；原批次原期限；赠分撤销可形成负账面积分 |
| 10 | 商家驳回/平台介入、重占用、平台裁决及未知恢复 | 重新核可退上限；有裁决不重开；不覆盖并发占用；恢复使用原授权和原业务号 |
| 11 | 评价编辑/图替换/审核/5分奖励/点赞/举报/回复 | 未曾通过审核才可改主评；文件引用正确回收；每明细最多一次奖励；点赞/举报重复不新增；平台处理有审计 |
| 12 | WEB/MINI平台/店铺楼层、Banner、券/活动、公告和政策 | 草稿不公开，发布按端/店/时窗生效；失效商品不误导；CAS拒绝旧版本；无原型数据 |
| 13 | 消息/积分到期偏好/TEST取件 | 本人可读写；安全消息脱敏唯一；预约名额与版本正确；TEST轨迹不触发自动退款/回库 |
| 14 | RBAC员工/角色/资源/菜单与多租户 | 方法和路径共同校验；同名工号唯一；只读不能写；禁用撤销会话；剩余管理员保护 |
| 15 | 进程/中间件/网络故障、跨服务未知、备份/恢复 | 保存证据后隔离注入；重启重放不重复资金/库存；恢复到新隔离卷；校验账本/权益/对象引用 |
| 16 | PC/H5/微信工具及真机跨端矩阵 | Chrome/Edge，1440/1280/390/360视口；键盘焦点、触控、加载/空/失败、登录回跳；17页逐页截图 |
| 17 | 性能、并发、集群与故障切换 | 先确认压测数据量、吞吐/时延和资源门槛；再按课程目标报告P50/P95/P99及错误率；没有实测不宣称达标 |
| 18 | Linux干净部署/升级/兼容回滚和云迁移 | 23服务配置与受控健康验证；备份成功后切换；禁止自动数据库降级；云端需独立授权与合法域名 |

最低检查可参考 `verify-complete-business.mjs` 和 `verify-complete-final.mjs` 的阶段，但完整回归应复制脚本使用新数据集；直接重跑已消费的场景不等于新一轮验收。命令入口：

```powershell
./infra/local/local.ps1 status
pnpm --filter @morrow/web run typecheck
python docs/api/tools/validate_contract.py
node frontend/morrow-consumer-miniprogram/scripts/check-project.mjs
```

受改动影响的Java模块使用 `mvn -f backend/pom.xml -pl <模块> -am test '-Dtest=<相关类>' '-Dsurefire.failIfNoSpecifiedTests=false'`。严格选取事务/归属/未知恢复用例；纯样式改动不制造镜像测试。真正UI回归、并发/压测、故障注入和云调用需要明确启动相应场景，不由本计划自动执行。
''')
# Source coverage is explicitly separate from full acceptance.
phase_groups={'U':{1:'operations onboarding-product',2:'onboarding-product',3:'onboarding-product',4:'marketing fulfillment review-interactions',5:'onboarding-product',6:'trade',7:'trade',8:'trade',9:'trade maintenance',10:'trade channels',11:'channels unknown-fresh',12:'maintenance fulfillment',13:'aftersales trade',14:'aftersales zero-return',15:'financial-audit',16:'identity',17:'identity',18:'maintenance',19:'marketing operations',20:'fulfillment review-interactions',21:'pickup-messages',22:'identity'},'M':{1:'onboarding-product',2:'onboarding',3:'marketing',4:'onboarding-product',5:'onboarding-product',6:'onboarding-product',7:'maintenance fulfillment',8:'notices-audit',9:'notices-audit',10:'aftersales',11:'marketing operations'},'P':{1:'operations',2:'operations',3:'onboarding',4:'onboarding-product',5:'onboarding-product',6:'onboarding-product',7:'onboarding-product',8:'notices-audit',9:'notices-audit',10:'notices-audit',11:'notices-audit',12:'notices-audit',13:'onboarding-product onboarding',14:'notices-audit operations'}}
coverage=[]
for line in (root/'docs/02-课程需求与验收映射.md').read_text(encoding='utf-8').splitlines():
 match=re.match(r'^\| ([UMPN])-(\d+) \| ([^|]+)',line)
 if not match:continue
 kind,num,title=match.groups();key=kind+'-'+num
 phases=phase_groups.get(kind,{}).get(int(num),'').split()
 if kind=='N':
  status='PARTIAL_LOCAL_EVIDENCE' if int(num)<=7 else 'NOT_RUN_FULL_ACCEPTANCE'
  remaining={6:'本机loopback为HTTP；正式TLS/外部凭据需部署验证',7:'备份工具已交付；完整恢复演练NOT_RUN',8:'跨浏览器/真机/设备矩阵NOT_RUN',9:'集群/HA/故障切换NOT_RUN',10:'Windows本机已跑；Linux实跑与华为云NOT_RUN'}.get(int(num),'完整质量回归NOT_RUN')
  proof='backend-build.json|site-build.json|migration-registry.json'
 else:
  status='SOURCE_IMPLEMENTED_MINIMUM_PARTIAL';remaining='具体子场景与全量跨端回归按整体测试计划，未逐条验收'
  proof='|'.join(evidence+'business-'+phase+'.json' for phase in phases)
 coverage.append(dict(id=key,requirement=title.strip(),implementation=status,evidence=proof,remaining=remaining))
rule_phases={1:'trade channels',2:'trade maintenance',3:'channels financial-audit',4:'unknown unknown-fresh',5:'trade financial-audit',6:'trade financial-audit',7:'marketing trade',8:'exchange zero-return financial-audit',9:'financial-audit',10:'aftersales',11:'aftersales',12:'aftersales zero-return',13:'review-interactions fulfillment',14:'onboarding onboarding-product',15:'onboarding-product',16:'trade maintenance',17:'maintenance',18:'identity',19:'marketing channels',20:'pickup-messages notices-audit'}
for line in (root/'docs/decisions/业务规则确认.md').read_text(encoding='utf-8').splitlines():
 match=re.match(r'^\| R(\d+) ([^|]+)',line)
 if match:
  number,title=match.groups();phases=rule_phases[int(number)].split()
  coverage.append(dict(id='R'+number.zfill(2),requirement=title.strip(),implementation='IMPLEMENTED_MINIMUM_PARTIAL',evidence='|'.join(evidence+'business-'+phase+'.json' for phase in phases),remaining='全边界/并发/故障矩阵NOT_RUN'))
target=root/'docs/交接/本地完整软件课程与规则覆盖-2026-12-12.csv'
with target.open('w',encoding='utf-8',newline='') as stream:
 writer=csv.DictWriter(stream,fieldnames=list(coverage[0]));writer.writeheader();writer.writerows(coverage)
print('Delivery record and full-test plan generated after',len(required),'passing minimum phases.')
