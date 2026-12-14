# 本地完整软件

本轮使用独立 Docker 项目 `morrow-complete`。运行文件保存在 `.runtime/complete-local`，既有项目和卷保留。当前业务数据、账号、TEST渠道结果及原始幂等意图可跨重启继续使用。

在仓库根目录执行：

```powershell
pwsh -File infra/local/local.ps1 start
pwsh -File infra/local/local.ps1 status
pwsh -File infra/local/local.ps1 logs -Service mall4cloud-order
pwsh -File infra/local/local.ps1 stop
```

`start` 按源码、JDK和产物指纹决定是否构建，执行registry增量迁移、配置发布、受控合成账号准备和三站正式构建。`start -SkipBuild` 仅适用于已有相同指纹的产物，仍执行初始化与迁移。首次启动需要Docker Desktop、Java17、Maven、Python本地依赖、Node22和pnpm依赖；保留已生成的私有环境文件，不能用新文件覆盖。

本地每个JVM默认按2个可用处理器设置线程池。需要调整时使用`start-backend.ps1 -JavaActiveProcessorCount <1至64>`；堆上限仍由`-JavaMaxHeapMb`控制。无需设置全局`JAVA_TOOL_OPTIONS`。

`stop` 只处理PID清单确认归属的服务和当前Compose项目，不删除卷。`status`显示12应用和三站的实际状态。日志位于 `.runtime/complete-local/*.out.log`；构建和业务核验记录位于 `.runtime/takeover` 与当前runtime。

| 入口 | URL |
| --- | --- |
| 消费者Web | http://127.0.0.1:5180 |
| 商家Web | http://127.0.0.1:5181 |
| 平台Web | http://127.0.0.1:5182 |
| 网关 | http://127.0.0.1:8000 |

账号和密码读取 `.runtime/complete-local/LOCAL-ACCESS.md`。该文件和`local.env`均不入Git；受限账号与可写管理账号分开，新入驻负责人使用申请人短信验证后设置的独立密码。

隔离环境启用明确TEST支付、短信收件箱、合成承运商及营销能力；源码默认开关仍关闭。支付宝、微信、PayPal使用逐笔持久化TEST适配，不产生真实资金；余额使用真实账户账本。商品、上传READY、入驻、订单、退款、权益及运营配置通过业务接口持久化。不要通过SQL修改终态或删除未落定的幂等记录。

最低业务核验入口：

```powershell
node infra/local/scripts/verify-complete-business.mjs onboarding-product
node infra/local/scripts/verify-complete-business.mjs operations
```

其他阶段包含资金与库存写入，适用于已有专用合成场景；先读脚本及原runtime意图。恢复使用原body、version和key，不删除状态后重新下单。最低自检结论见最终交付记录；HTTP成功响应和源码匹配不等于完整业务通过。

微信开发者工具导入 `frontend/morrow-consumer-miniprogram`，按 `project.config.example.json` 配置本地开发项目。原生17页默认remote模式，开发工具网关为本机8000。真机须配置合法HTTPS域名及真实AppID；不能将电脑的127.0.0.1当作手机地址。

Linux可移植交付见 `infra/linux/README.md`，复用12应用、registry和备份工具。Linux容器实跑、云资源、Android安装包、真实供应商和整体压力/HA测试单列。


本地短信使用受控虚构号码 `199000000XX`，需完成图形校验并遵守手机号一分钟冷却；接收方式为本机TEST收件箱，不向运营商发送。新旧手机号换绑成功后，原会话撤销，再用新手机号登录。微信code登录和订阅模板只有配置真实AppID/AppSecret及白名单后可调用，不接收客户端openid。

首次统一start补缺失的本地公开配置、合成协议及版本；保留已有非空发布。平台可维护公告并发布到Web/小程序首页，审计读取来自实际操作记录。TEST发票凭证仅用于课程演示，不具税务效力。

[最终交付](../../docs/交接/本地完整软件最终交付-2026-12-12.md)包含逐阶段业务证据和当前源/产物指纹；[完整测试计划](../../docs/testing/本地完整软件整体测试计划-2026-12-11.md)登记未执行矩阵。


## 2026-12-12整体回归

整体回归使用另一个隔离Compose项目和runtime，完成后停止并恢复`morrow-complete`，原数据卷保留。见[本轮结果](../../docs/testing/本地整体测试结果-2026-12-12.md)及[Android交付](../../docs/Android消费者App迁移与内测交付-2026-12-12.md)。新回归驱动`regression-*.mjs`和`android-acceptance.mjs`要求显式的`MORROW_ENV_FILE`且项目名为`morrow-regression-*`，不得默认写日常库。

MySQL默认/会话时区统一UTC，Nacos数据源强制会话UTC；旧混合DATETIME不自动平移。Android使用独立JBR21，后端仍Java17。APK和密钥不入Git；本机原始证据及加密备份留在`.runtime/regression-20261212-7c6064d2`，加密私钥在仓库外私有目录。

## 2026-12-13课程交付补测

新增迁移680，补齐角色状态/版本、接口资源版本和契约长度。RBAC接口与管理前端须同步更新，修改/删除携带当前版本；资源使用HTTP方法字符串及`path`。已执行历史SQL保持原摘要，旧合成时间只读核查。补测、当前APK和课程剩余事项见[补充测试结果](../../docs/testing/本机补充测试结果-2026-12-13.md)及[课程提交清单](../../docs/交接/课程作业提交就绪核查-2026-12-13.md)。
