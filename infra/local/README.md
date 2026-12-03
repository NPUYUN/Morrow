# Morrow 本机后端联调环境

本配置用于本机开发和集成验收：中间件运行在 Docker Desktop，Mall4Cloud Java 服务运行在 Windows 主机，所有对外映射端口限制在 `127.0.0.1`。使用 Docker 是为了在本地复现 MySQL、Redis、Nacos、Elasticsearch、RocketMQ、Canal、Seata、MinIO 依赖，不代表生产上线必须使用 Docker。生产部署方式由项目部署方案决定。

## 环境要求

第17轮认证验证运行`scripts/verify-consumer-auth.ps1`，需先安装requirements.txt并运行三个普通站点。独立合成号19900000017的初始/改密密码由new-env生成；已有.env只补齐模板中的新字段，不覆盖原凭据。脚本临时启用本机短信测试，恢复五项平台配置及默认认证进程；已有恢复状态使用-Resume。成功改密后的账号使用MORROW_AUTH_FLOW_RESET_PASSWORD显式登录。正式短信和已审核协议仍需单独配置。

文件验证使用`scripts/verify-file-ready.ps1`，可显式运行标准无害感染测试；PROCESSING恢复使用`scripts/verify-file-processing-recovery.ps1`的Begin/Resume阶段，停扫描器的协调流程必须在finally恢复容器。只清理本轮独立终态文件，引用中的售后图保留。脚本对商城Token调用使用SkipHeaderValidation，避免PowerShell把不兼容的头部值输出到错误信息。本轮结果见[验收](../../docs/testing/认证与文件接入-v0.13.md)。

第16轮合成订单验证脚本为`scripts/verify-fulfillment.ps1`。需要三个普通站点运行；临时TEST支付仅用于本机合成账号，保存配置必须disabled。已有运行状态使用`-Resume`，不会新建第二笔订单；`-Resume -PaidAftersaleOnly`只验证已付款售后，明确保留发货阻塞。脚本在finally恢复支付和TEST承运商配置，通过业务接口回补库存，审计记录保留。当前全履约被配送类型冲突阻塞，运行前阅读[接口交接](../../docs/api/测试付款与履约联调-v0.12.md)。

`start-backend.ps1 -Restart -StartupConcurrency 3`可在中间件重启后重建受本地PID清单管理的Java进程；并发范围1—3，默认1。正常启动根据JAR、JDK、源码及运行配置复用进程，发现临时TEST配置时重启为默认配置，不沿用遗留测试支付。

- Windows PowerShell、Docker Desktop Linux Engine 和 Docker Compose v2。
- JDK 17（Maven reactor 使用 Java 17 编译目标）及 Maven 3.9+。
- Python 3.10+，用于生成消费者密码 BCrypt hash。
- 可用端口：13306、6379、8000、8091、8848、9000–9001、9100–9108、9112–9114、9200、9876、10909、10911–10912、11111。主机 MySQL 占用 3306 时保留默认映射 13306；需要调整时修改本机 `.env` 的 `MORROW_MYSQL_PORT`。Biz 使用 9114，因为 9000/9001 留给 MinIO。

## 首次启动

在仓库根目录运行：

```powershell
Copy-Item .env.example .env
# 编辑 .env：仅填入本机专用随机凭据，不要提交或粘贴到日志
python -m pip install -r infra/local/requirements.txt
$env:JAVA_HOME = 'D:\path\to\jdk-17'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version
mvn -version
./infra/local/scripts/start-backend.ps1
./infra/local/scripts/verify-local.ps1
```

`start-backend.ps1` 会：

1. 准备忽略目录 `infra/local/.runtime`，检查 Docker/JDK/Maven/端口，然后启动或复用本地 Compose 中间件。
2. 在新卷导入本仓库数据库结构和上游中间件 SQL；对已有卷执行 auth 唯一索引检查及 BE-06、BE-06/07、BE-06/08 order/payment migration。BE-06/08 仅从完整 BE-06/07 表结构升级；已完整应用时按列、生成列和唯一索引形状识别并跳过，部分存在或定义冲突时停止，不重复执行 `ALTER`，不清空已有数据。
3. 幂等确保 MinIO 的公开下载桶 `mall4cloud` 与私有桶 `morrow-private`，读取策略确认公开桶只允许下载、私有桶禁止匿名访问，再用真实 OPTIONS 请求核对消费者/商家/平台三个 origin（`127.0.0.1:5180/5181/5182`）、对应 `localhost` 地址、旧版开发入口 `127.0.0.1:5173` / `localhost:5173` 和未知 origin 拒绝。桶名与 Nacos 使用相同的 `MINIO_PUBLIC_BUCKET` / `MINIO_PRIVATE_BUCKET` 环境变量。当前镜像的 `mc` 无 `cors set` 命令，使用 Compose 的 `MINIO_API_CORS_ALLOW_ORIGIN` 精确 origin 列表，不调用不受支持的 S3 BucketCors；只处理这两个桶，保留已有对象与额外桶。可单独运行 `initialize-minio.ps1` 修复策略，或加 `-VerifyOnly` 只读核验；CORS 配置改变后须由 Compose 重建 MinIO 进程后再核验。随后发布本机 Nacos 配置，创建/检查 Elasticsearch `product`、`order` 索引。订单 `orderItems` 使用 `nested` mapping。已有索引不兼容时脚本给出版本化索引、重建和 alias 切换提示，不会静默删索引。
4. 对后端 POM、`src` 源码和资源计算 SHA-256 指纹；与 `.runtime/backend-build.json` 中的源码和十二个 JAR 指纹比较。启动要求 Maven 与 Java 命令都使用 JDK 17，并记录 Java 可执行路径和版本；源码、JAR 或运行时 JDK 改变时不运行 `clean`，先备份并停止本脚本登记且命令行确认为本项目 JAR 的服务，再构建和逐个启动。若构建期间源码指纹变化，则不登记本次构建为最新版本，恢复此前受管服务并要求重试。构建阶段跳过测试编译；测试由单独 Maven 验收命令运行。构建或启动失败会恢复原 JAR 并尝试重启此前受管服务。进程清单保存 PID、JAR 路径、JAR SHA-256、源码指纹和 Java 运行时；仅当前源码、JAR 与运行时都匹配且 PID 仍运行本项目 JAR 的服务才复用。未登记的端口占用不会被停止。
5. 服务可用后导入三端合成账号、两家商户、两名手机号消费者、各自独立地址及商品分类和课程商品种子，使商品改动产生的 binlog 可被 Canal/RocketMQ/Search 消费。商家账号仅得到各自 tenant_id 下的库存测试权限；平台账号关联无菜单授权的本机测试角色。

当前端口：gateway 8000；leaf 9100；auth 9101；rbac 9102；multishop 9103；product 9104；user 9105；order 9106；search 9108；platform 9112；payment 9113；biz 9114。

需要单独生成一套随机本机 `.env` 时，可在尚未创建 `.env` 的前提下运行 `./infra/local/scripts/new-env.ps1`。`.env`、Nacos 运行时文件、PID 和日志均留在本机或被忽略的 `.runtime`。

## 重复启动、种子和停止

可重复执行 `./infra/local/scripts/start-backend.ps1`。普通 seed 只补缺少的合成数据，不重置现有 SKU 的 `stock`、`actual_stock`、`lock_stock`，也不清理订单或库存预占。

`-SkipBuild` 仅在源码指纹和所有已记录 JAR 指纹都与最近一次构建记录相同时可用；否则脚本会在停止服务前退出并要求正常构建。运行证据保存在忽略目录 `infra/local/.runtime/backend-build.json` 和 `backend-pids.json`，包含指纹与 PID，不包含 `.env` 凭据。

仅在确需恢复演示 SKU 初始库存时使用：

```powershell
./infra/local/scripts/start-backend.ps1 -ResetDemoInventory
```

显式重置在检测到 demo 订单明细、SKU 库存锁记录或非零 `lock_stock` 时会停止。对旧卷遗留的重复 demo `sku_stock` 行，脚本只在确认没有上述订单/预占数据后保留最新行，并保留其库存数值；其他不确定数据会停止等待人工处理。

停止本地 Java 和 Compose 服务但保留 Docker named volumes：

```powershell
./infra/local/scripts/stop-backend.ps1
```

脚本不执行 `docker compose down -v`，不会删除数据库、ES 或 RocketMQ 数据卷。PID 清单只管理允许列表中的 Morrow JVM，并核对进程 jar 路径与监听端口，不会结束占用端口的外部程序。

## 合成账号和测试数据

- 消费者凭据来自 `MORROW_DEMO_PHONE`/`MORROW_DEMO_PASSWORD` 与 `MORROW_TEST_PHONE`/`MORROW_TEST_PASSWORD`；商家使用 `MORROW_DEMO_SHOP_USERNAME`/`MORROW_DEMO_SHOP_PASSWORD` 和 `MORROW_TEST_SHOP_USERNAME`/`MORROW_TEST_SHOP_PASSWORD`；平台使用 `MORROW_PLATFORM_USERNAME`/`MORROW_PLATFORM_PASSWORD`。密码只从忽略的本机 `.env` 读取，种子过程生成 BCrypt hash，SQL 只保存 hash。消费者、商家、平台分别执行 v1 密码规则。
- 每次普通 seed 会重新应用这些本机合成账号的凭据并只清除这五个账号在 Redis 中登记的会话；不会清空其他 Redis 会话或业务数据。改密、禁用和移除账户也按 uid 索引逐会话失效。
- 两个合成店铺各有商家账号；测试数据包含独立店铺地址、平台一级/二级/三级课程分类、商家分类、上架/下架课程、正库存和零库存 SKU、热搜及轮播图。
- 固定 ID 只在本机验收数据中使用，定义在 `.env.example` 和 `database/seed/morrow-demo.sql.template`。不要将其当成生产数据。
- 真实本机凭据只放 `.env`；不要将 `.env`、访问 token、密码 hash 或运行时渲染配置提交或写进验收输出。

## 支付配置

`MORROW_PAYMENT_ADAPTER` 默认为 `disabled`，旧支付入口保持服务端禁用。只有本机明确将 adapter 设为 `test` 才启用本地测试支付适配器；`MORROW_PAYMENT_TEST_OUTCOME` 可设为 `PENDING`、`SUCCEEDED`、`FAILED` 或 `UNKNOWN`。不能通过公开 simulate-payment 接口触发。联调期间未启用测试支付时，不会对外产生支付行为。

## 本机地址

| 服务 | 地址 |
| --- | --- |
| Gateway | `http://127.0.0.1:8000` |
| Nacos 控制台 | `http://127.0.0.1:8848/nacos` |
| Elasticsearch | `http://127.0.0.1:9200` |
| MinIO 控制台 | `http://127.0.0.1:9001` |
| MySQL | `127.0.0.1:13306`（可由 `MORROW_MYSQL_PORT` 调整） |
| Redis | `127.0.0.1:6379` |
| Canal | `127.0.0.1:11111` |

消费者 PC 的 Vite 代理将 `/api` 剥除并保留 `/mall4cloud_*` 服务前缀，默认目标是 `http://127.0.0.1:8000`。在 Morrow 根目录运行 `pnpm dev:consumer`，三站端口为 5180/5181/5182；Morrow-frontend 仅作为前端分支参考。原型夹具不能作为后端验收证据。

启动基础设施会运行 `initialize-minio.ps1`，确保配置中的公开/私有桶及预期匿名策略，并验证实际站点的上传 CORS。它保留已有对象和其他桶；可用 `./infra/local/scripts/initialize-minio.ps1 -VerifyOnly` 只读复查。已有 PROCESSING 文件应保留原 fileId、SHA-256 和 complete key，初始化后恢复原意图。

完整网关验收命令为 `./infra/local/scripts/verify-local.ps1`。它检查 API-01—11、三层分类及后代和兄弟分类隔离、登录锁定/会话失效、购物车整数增量和库存边界、两个店铺报价及用户地址隔离，并通过商家下架/上架操作检查 MySQL → binlog → Canal → RocketMQ → Search → Elasticsearch 同步。

售后/评价增量验收脚本为`python infra/local/scripts/verify-aftersale-integration.py --run-fixtures`，仅允许本机合成数据及显式TEST支付。先用标准启动器临时启用`-PaymentTestOutcome SUCCEEDED`，本机`.env`配置私有`MORROW_INSIDE_EVENTS_SECRET`供规范化事件HMAC验证；空值拒绝事件，正式密钥不能提交。脚本从loopback支付服务9113投递签名事件，签名canonical保留契约服务前缀；公开网关内部事件路由仍404，未签名内部入口401。已有`.runtime/aftersale-integration-state.json`必须加`--resume`恢复原订单/请求/键，未知退款不另建原单。脚本保留业务审计，恢复净消耗库存并撤销测试会话；完成后必须再运行标准`start-backend.ps1 -SkipBuild`恢复disabled支付，核对实际渠道与运行配置，而不是只检查文件里的disabled值。中断状态和失败报告保留，不强制删除未决退款或库存记录。

第18轮真实地址验证：`python infra/local/scripts/verify-address-contract.py --run-fixtures --browser-ui`。此脚本临时创建独立合成身份，验证版本、归属、地区和上限并发，再从普通消费者站实际登录、增改地址、切换/恢复默认及删除；正常完成退出并清理该身份和地址。需安装项目Playwright浏览器，或设置PLAYWRIGHT_EXECUTABLE_PATH指向已安装的Chromium；不通过.env以外的公开参数传密码。失败且写结果未知时保留journal，不硬删。

`verify-fulfillment.ps1 -RunName fulfillment-v014`为新一轮使用独立状态/报告文件，原`fulfillment-state.json`仍可按默认名称Resume。RunName限小写字母数字与连字符；同一名称须Resume，不能为绕过未决付款而换名重跑。脚本仅开启合成TEST渠道，finally恢复disabled进程与测试承运商，并核验实际支付组渠道。


第19轮三端管理联调：先启动普通三站，再运行`pwsh -File infra/local/scripts/verify-management.ps1`。需要JDK17、已安装的Playwright Chromium和本机内部事件签名配置；临时TEST支付只作用于受管运行进程。脚本用独立商家/平台角色从真实UI编辑退货地址、审核/验货、审核评价与回复，并由消费者UI查询成功的部分退款。已有售后journal使用`-Resume`；浏览器在转发管理请求前保存原body/key，回复与地址未知结果只读核对。finally恢复disabled支付并核对实际渠道/12服务配置、原订单与地址摘要；通过后恢复本店退货地址内容、净库存及承运商，清理隔离身份，保留业务审计。
