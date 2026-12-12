"""Append the delivery result while preserving existing user-authored progress text."""
from pathlib import Path
import json
root=Path(__file__).resolve().parents[3]
final=root/'docs/交接/本地完整软件最终交付-2026-12-12.md'
if not final.is_file():raise SystemExit('Generate the gated final delivery record first')
marker='<!-- morrow-complete-delivery-20261212 -->'
text='''

<!-- morrow-complete-delivery-20261212 -->
## 2026-12-12 本地完整软件交付

已全量接管本地核心后端，复用协作者1ac0fa4/1050c67中581a41e之后的增量，并保留本方更严格的权限、恢复与隐私投影。会员/安全、入驻/开店、会员价/活动、真实余额账本及三TEST渠道、兑换、券与积分迁移/退款、零现金售后、消息/TEST取件、三站运营及17页原生小程序均已接入。另补齐原22条冻结契约缺项及必要读取扩展，迁移至670；公开协议和必要本地经营配置已准备，源码默认外部渠道开关保持关闭。

十二服务和三站实际运行，源码/JAR/PID指纹有记录；最低业务断言、关键事务检查、Web构建/隔离、小程序类型/结构、契约校验已完成。源接口220条与当前323条方法已逐项映射；静态定位和HTTP观测没有写成全部接口业务通过。

详情见[最终交付](交接/本地完整软件最终交付-2026-12-12.md)、[本地运行](../infra/local/COMPLETE-LOCAL.md)、[整体测试计划](testing/本地完整软件整体测试计划-2026-12-11.md)。后续是计划中的全量回归、跨端/性能/HA/恢复演练，及真实微信/供应商凭据、Linux实跑、Android与华为云部署，不再等待协作者实现本地核心后端。
'''
for relative in ['docs/00-项目约束与决策.md','docs/progress.md','docs/任务清单.md','docs/协作开发.md']:
 path=root/relative;old=path.read_text(encoding='utf-8')
 if marker not in old:path.write_text(old.rstrip()+text,encoding='utf-8')
course=root/'docs/02-课程需求与验收映射.md';old=course.read_text(encoding='utf-8')
if marker not in old:course.write_text(marker+'\n## 2026-12-12 当前本地交付\n\n47项U/M/P及10项N约束、R01—R20覆盖状态见[逐项表](交接/本地完整软件课程与规则覆盖-2026-12-12.csv)。[220条源操作映射](接口映射.md)保留原文、方法不明和安全替代理由；当前323条契约均有源码定位，最低自检见[交付记录](交接/本地完整软件最终交付-2026-12-12.md)。全量质量、Android、云端及真实供应商没有据此判为通过。以下为历史需求和当时进度。\n\n'+old,encoding='utf-8')
experience=root/'docs/工程经验交接.md';old=experience.read_text(encoding='utf-8')
if marker not in old:experience.write_text(old.rstrip()+'''

<!-- morrow-complete-delivery-20261212 -->
## 本地完整软件收尾经验

- 动态Spring路径要按变量/正则匹配后逐方法核查。修正扫描后发现22条真实缺项；有Controller或200不足以证明DTO、权限和业务已贯通。
- DATETIME存UTC时JDBC也应使用UTC，不能用Asia/Shanghai解释再补Z；Java进程时区与接口ISO时间一起核对。
- 非匿名评价需要内部用户查询真实返回status；匿名流程通过不能证明实名资料投影完整。公开投影与本人文件ID必须分开。
- Windows运行中的JAR有文件锁。先确认本项目进程，按原构建/运行指纹备份和重启；SkipBuild也会迁移、发布配置和准备种子，不能当只读命令。
- 短信TEST sink只接199000000XX，且手机号一分钟冷却跨scene有效。使用专用合成账号走双证明换绑，不修改主要演示账号或放宽限流。
- 财务核验先查实际表结构，再连原退款业务号、原积分批次与到期日、原券实例和唯一库存流水。过期UNKNOWN和未完成outbox保留原键继续恢复，不能用SQL改终态。
- 新迁移只追加且校验历史摘要。Linux包核对配置、脚本及摘要，没在Linux实际启动就保留NOT_RUN。
''',encoding='utf-8')
checkpoint=root/'docs/交接/本地完整软件执行检查点-2026-12-11.md'
with checkpoint.open('a',encoding='utf-8') as stream:stream.write('\n\n## 当前收尾结论\n\n执行检查点已由[最终交付](本地完整软件最终交付-2026-12-12.md)和逐项覆盖表接续。上方“待实现/下一步”保留作历史轨迹；当前本地核心代码及最低检查按最终记录，不再按初始状态判断。\n')
print('Published delivery links; earlier user progress content preserved.')
