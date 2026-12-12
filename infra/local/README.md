# Morrow 本机后端联调环境

2026-12-12全量接管环境使用 [COMPLETE-LOCAL.md](COMPLETE-LOCAL.md) 的统一入口、独立morrow-complete项目和私有配置。以下历史专项工具按各自前置条件使用，不能用旧的默认关闭环境覆盖当前专用配置。

2026-12-10 消息/TEST取件新增迁移560 `20261210_consumer_messages_pickup.sql`，需更新 user/order 并发布 order Nacos 的 `morrow.pickup.test-enabled` 配置。代码默认关闭，本地模板显式开启 TEST；本轮没有执行迁移或重启服务。详见[交付说明](../../docs/交接/站内消息与TEST取件交付-2026-12-10.md)。

2026-12-10 重构接入新增迁移550 `20261210_hot_search_management.sql`，供新版热搜管理version CAS使用；需更新multishop/rbac并显式授权adm-hot:read/write/delete。既有460—540仍是运营与权益恢复前置。本轮均未执行，详情见[重构交付](../../docs/交接/消费者重构与运营接入交付-2026-12-10.md)。

## 2026-12-10 运营与权益恢复迁移

新增 460—540，详细顺序、服务升级、权限和配置见[交付记录](../../docs/api/2026-12-10-运营接入进度.md)。530 的有效版本视图须与新版订单服务同时交付，540 是恢复任务必需表；510 的文件回收表须先于新运营服务启动。外链须显式配置 `morrow.storefront.allowed-link-hosts`，店铺运费须先维护。营销交易保持关闭。本轮未启动环境、执行迁移或运行验证。下方验证命令仅保留既有操作文档。


2026-12-09 消费者与管理接口整合以 Web 0.18.0 / 小程序 0.4.0（`c82ee7d`）为前端参考；契约见[本轮交接](../../docs/api/消费者与管理接口适配-2026-12-09.md)。启动默认每个 Java 服务使用 `-Xms32m -Xmx256m` 和 64MiB CodeCache，可通过 `-JavaMaxHeapMb` 调整开发环境堆上限；这不是生产容量验收。

新增显式本机验证脚本 `scripts/verify-consumer-management.py --run-fixtures` 和 `scripts/verify-catalog-menu-settings.py --run-fixtures`，只允许本机网关和既有合成账号上下文。后者创建本轮专用、非管理员的精确权限角色，不扩张种子角色；只通过 API 删除本轮未被引用的合成分类/属性/品牌/菜单。配置验证后恢复原值，原空配置的临时值仅按本轮记录和精确 SQL 条件恢复，版本递增；头像/收藏恢复原状态。发生中断保留 `.runtime` 中原始 body、版本、文件 ID 和幂等键，查证后使用 `--run-fixtures --resume`；不得删除状态重开一轮。MinIO 签名 URL 和票据 headers 仅在内存中使用，状态只保存 fileId 等非敏感字段；断点丢失未完成上传的签名时停止并保留原文件，不自动新建。任何 JSON 均不保存签名、登录 Token 或密码。

本配置用于本机开发和集成验收：中间件运行在 Docker Desktop，Mall4Cloud Java 服务运行在 Windows 主机，所有对外映射端口限制在 `127.0.0.1`。使用 Docker 是为了在本地复现 MySQL、Redis、Nacos、Elasticsearch、RocketMQ、Canal、Seata、MinIO 依赖，不代表生产上线必须使用 Docker。生产部署方式由项目部署方案决定。

## 环境要求

第16轮合成订单验证脚本为`scripts/verify-fulfillment.ps1`。需要三个普通站点运行；临时TEST支付仅用于本机合成账号，保存配置必须disabled。已有运行状态使用`-Resume`，不会新建第二笔订单；`-Resume -PaidAftersaleOnly`只验证已付款售后，明确保留发货阻塞。脚本在finally恢复支付和TEST承运商配置，通过业务接口回补库存，审计记录保留。当前全履约被配送类型冲突阻塞，运行前阅读[接口交接](../../docs/api/测试付款与履约联调-v0.12.md)。

消费者认证闭环脚本为`scripts/verify-consumer-auth.ps1`，依赖`requirements.txt`中的bcrypt和cryptography。仅对专用合成手机号运行，会临时发布标有“本机合成认证测试”的协议配置、注册并重置该账号，然后恢复平台配置并关闭测试短信；它不向运营商发送短信。先在忽略的`.env`配置`MORROW_AUTH_FLOW_PHONE`、`MORROW_AUTH_FLOW_PASSWORD`和`MORROW_AUTH_FLOW_RESET_PASSWORD`，确认手机号是独立的199合成号码且短信测试开关、支付适配器均为disabled，再启动本机服务与消费者站点。脚本会写入本机数据库并创建合成账号，开发阶段不要运行；失败后先检查忽略目录中的恢复状态，使用`-Resume`续跑，不要重复注册。

`start-backend.ps1 -Restart -StartupConcurrency 3`可在中间件重启后重建受本地PID清单管理的Java进程；并发范围1—3，默认1。正常启动根据JAR、JDK、源码及运行配置复用进程，发现临时TEST配置时重启为默认配置，不沿用遗留测试支付。

- Windows PowerShell、Docker Desktop Linux Engine 和 Docker Compose v2。
- JDK 17（Maven reactor 使用 Java 17 编译目标）及 Maven 3.9+。
- Python 3.10+，用于生成消费者密码 BCrypt hash 和运行本机验收脚本；执行认证闭环验收前先运行`python -m pip install -r infra/local/requirements.txt`。
- 可用端口：13306、6379、8000、8091、8848、9000–9001、9100–9108、9112–9114、9200、9876、10909、10911–10912、11111。主机 MySQL 占用 3306 时保留默认映射 13306；需要调整时修改本机 `.env` 的 `MORROW_MYSQL_PORT`。Biz 使用 9114，因为 9000/9001 留给 MinIO。

## 首次启动

> **操作提示：`start-backend.ps1 -SkipBuild` 不是只读启动。** 无论是否跳过构建，它都会执行本地基础设施初始化、迁移、Nacos/ES/MinIO 初始化和合成 seed。共享环境上必须由当轮唯一操作负责人持有独占窗口；执行前先记录环境基线并备份。不要把它用作状态探测命令。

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
2. 在新卷导入本仓库数据库结构和上游中间件 SQL；`infra/local/migration-registry.json`是唯一迁移文件和执行顺序登记，未登记 SQL 会阻止初始化。迁移历史写入`mall4cloud_platform.morrow_schema_history`并保存 SHA-256；已登记文件被改写时停止。对已有卷执行 auth 唯一索引检查及 BE-06、BE-06/07、BE-06/08 order/payment migration。BE-06/08 仅从完整 BE-06/07 表结构升级；已完整应用时按列、生成列和唯一索引形状识别并跳过，部分存在或定义冲突时停止，不重复执行 `ALTER`，不清空已有数据。首次引入迁移历史时会对现有幂等/受形状保护的迁移做一次核验登记；不可恢复的部分 DDL 状态需人工检查。
3. 幂等确保 MinIO 的公开下载桶 `mall4cloud` 与私有桶 `morrow-private`，读取策略确认公开桶只允许下载、私有桶禁止匿名访问，再用真实 OPTIONS 请求核对消费者/商家/平台三个 origin（`127.0.0.1:5180/5181/5182`）、对应 `localhost` 地址、旧版开发入口 `127.0.0.1:5173` / `localhost:5173` 和未知 origin 拒绝。桶名与 Nacos 使用相同的 `MINIO_PUBLIC_BUCKET` / `MINIO_PRIVATE_BUCKET` 环境变量。当前镜像的 `mc` 无 `cors set` 命令，使用 Compose 的 `MINIO_API_CORS_ALLOW_ORIGIN` 精确 origin 列表，不调用不受支持的 S3 BucketCors；只处理这两个桶，保留已有对象与额外桶。可单独运行 `initialize-minio.ps1` 修复策略，或加 `-VerifyOnly` 只读核验；CORS 配置改变后须由 Compose 重建 MinIO 进程后再核验。随后发布本机 Nacos 配置，创建/检查 Elasticsearch `product`、`order` 索引。订单 `orderItems` 使用 `nested` mapping。已有索引不兼容时脚本给出版本化索引、重建和 alias 切换提示，不会静默删索引。
4. 对后端 POM、`src` 源码和资源计算 SHA-256 指纹；与 `.runtime/backend-build.json` 中的源码和十二个 JAR 指纹比较。启动要求 Maven 与 Java 命令都使用 JDK 17，并记录 Java 可执行路径和版本；源码、JAR 或运行时 JDK 改变时不运行 `clean`，先临时备份并停止本脚本登记且命令行确认为本项目 JAR 的服务，再构建和逐个启动。构建、启动或种子初始化失败时保留备份，并尝试以原Java及运行配置恢复本次停掉的受管服务。全部服务的端口/PID检查及种子初始化成功、源码指纹仍匹配后，自动删除整个`infra/local/.runtime/artifact-backup`中的历史备份；只保留当前可运行JAR和最新构建/进程记录，不永久累积旧包。备份清理失败仅告警保留，不回滚已正常启动的新服务；清理拒绝越界路径和链接目录。构建结束后移除Boot重打包的`.jar.original`。构建阶段跳过测试编译，测试由单独Maven验收命令运行。进程清单保存PID、JAR路径、JAR SHA-256、源码指纹和Java运行时；仅当前源码、JAR与运行时都匹配且PID仍运行本项目JAR的服务才复用。未登记的端口占用不会被停止。
5. 服务可用后导入三端合成账号、两家商户、两名手机号消费者、各自独立地址及商品分类和课程商品种子，使商品改动产生的 binlog 可被 Canal/RocketMQ/Search 消费。商家账号仅得到各自 tenant_id 下的库存测试权限；平台账号关联无菜单授权的本机测试角色。

当前端口：gateway 8000；leaf 9100；auth 9101；rbac 9102；multishop 9103；product 9104；user 9105；order 9106；search 9108；platform 9112；payment 9113；biz 9114。

需要单独生成一套随机本机 `.env` 时，可在尚未创建 `.env` 的前提下运行 `./infra/local/scripts/new-env.ps1`。`.env`、Nacos 运行时文件、PID 和日志均留在本机或被忽略的 `.runtime`。

## 重复启动、种子和停止

### 迁移历史与旧库接管

`migration-registry.json` 固定迁移顺序；每份 SQL（包含多次 `USE` 的跨库迁移）均按原始文件在同一个 MySQL 连接中执行。执行前核对全部既有 history 行的文件名、SHA-256 和连续前缀，拒绝未知版本、历史缺行、摘要变更及暂存副本与源码不符。已记录的迁移不重放，history 的摘要只允许首次插入，不覆盖旧值。

现有旧库若已经有增量结构而没有可信 history，启动器会在创建 history 和重放历史 SQL 之前拒绝。集成负责人须先只读核对旧提交/验收记录、原 SQL 摘要和实际 schema，再提供绝对路径环境变量 `MORROW_LEGACY_MIGRATION_BASELINE_FILE`。该 JSON 格式为 `formatVersion: 1`、`reviewedAppliedMigrations: true`、非空 `reviewEvidence` 和有序 `migrations: [{id, checksumSha256}]`；它只登记经证实已执行的连续前缀，不执行这些 SQL。不要只凭表存在推断旧权限搬迁或数据回填已经执行。

本次旧库接管上限固定为 registry 的 `legacyAdoptionMaxOrder=270`：旧 12 月 7 日版本完整前缀是 order10—270 共27份，末项 `20261203_consumer_review_merchant_reply_idempotency.sql`；order280/290/300的三个12月9日新迁移不得纳入基线。三个原有 guarded 结构仍须通过 order `(2,2,1)`、payment `(1,1,1)` 和 `Get-MorrowRecoverySchemaState` 的完整18项判断，不以基线代替结构核验。新建空库不需要旧库基线。

离线回归：`pwsh -NoProfile -File infra/local/tests/migration-registry.tests.ps1` 只在系统临时目录中使用模拟 Compose、Git、查询和SQL文件，不访问本机 `.env`、数据库或共享 `.runtime`。这些 fixture 不能替代集成负责人在隔离 MySQL 上执行完整迁移及旧库只读核验。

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

营销交易另由`MORROW_MARKETING_TRANSACTIONS_ENABLED`控制，默认false。退款权益补偿和支付组权益重组尚未接通，正常环境必须保持关闭；现有现金报价/付款/取消不会调用未完成的营销链路，也不产生尚无退款撤销能力的消费赠分。积分账户、签到和券基础接口分开验收，不代表已经开放券/积分成交。

独立管理演示身份就绪后，可运行`python infra/local/scripts/verify-marketing-foundation.py`检查读取、权限和成交门禁。加`--apply-sign-in`会对专属消费者执行一次真实日签到并验证并发/原键重放，状态与原意图保留在忽略目录；不要删除state来重造结果。所有共用账号的实机脚本应串行，避免logout互相撤销会话。最新证据见[12月9日收尾](../../docs/testing/积分券基础与迁移备份统一收尾-2026-12-09.md)。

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

商家管理v0.15可运行以下分项验收，使用当前disabled支付配置，不创建付款尝试或真实退款：

```powershell
python infra/local/scripts/verify-inspection-evidence.py --run-fixtures --inject-rollback-failures
python infra/local/scripts/verify-merchant-reply.py --run-fixtures --inject-rollback-failures
```

验货脚本需要已有完成的本机合成退货（默认历史售后501/订单1568693984），复制成独立订单/售后，使用不存在的付款ID及仅匹配本轮fixture的阻断触发器。它验证真实扫描、跨服务认领后回滚、私有签名和全局事务待办恢复，不把合成已付快照当成真实付款。回复脚本创建独立评价和身份，验证并发幂等及两处数据库失败回滚。两者清理仅匹配本轮记录，报告/journal保留在`.runtime`；全局事务未结束时保留记录供恢复，不强删undo或锁。

回复脚本另加`--restart-backend`可显式调用现有受管启动器重建/重启服务，并验证原key/body/旧version跨进程恢复。该选项使用已验证的JDK17，会中断本机页面请求；不得与其他真实联调同时运行。普通浏览器夹具、这两个真实API脚本和此前TEST付款全链路分别记录证据。

## 独立管理演示身份

管理页面联调使用独立数据集，不扩大普通 seed 的消费者、商家、平台账号，也不改角色 `39001`—`39003`。先在忽略的本机 `.env` 中为 `MORROW_MGMT_MERCHANT_MANAGER_PASSWORD`、`MORROW_MGMT_MERCHANT_READER_PASSWORD`、`MORROW_MGMT_FOREIGN_MERCHANT_PASSWORD`、`MORROW_MGMT_PLATFORM_AUDITOR_PASSWORD`、`MORROW_MGMT_PLATFORM_RESTRICTED_PASSWORD` 和 `MORROW_MGMT_CONSUMER_OWNER_PASSWORD` 设置符合各身份规则的合成密码。账号 principal、dataset 和 ID 段由 `.env.example` 中对应的 `MORROW_MGMT_*` 变量控制；不要把真实密码写入代码或报告。

工具默认只做计划，不访问数据库：

```powershell
python infra/local/scripts/prepare-management-demo.py
```

主对话确认本机环境后，才显式写入独立身份：

```powershell
python infra/local/scripts/prepare-management-demo.py --apply
```

`--apply` 只接受两个已存在且启用的店铺，按当前权限目录创建主管理商家、同店只读商家、异店商家、平台评价审核员、无管理权限的平台对照账号和消费者样本所有者。平台审核员仅授 `review:audit`；不授平台 `review:read` 或商家权限。主管理商家和异店商家的角色各含本店管理所需读写权限；只读商家只有 `aftersale:read`、`review:read`、`shop:read`。已有身份或权限冲突会拒绝执行，不覆盖其他行。重复执行复用同一 dataset 的自有 ID，密码不会被重置；角色权限仅重建本工具拥有的四个独立角色。

成功后在忽略目录生成 `infra/local/.runtime/management-demo-context.json`，仅包含字符串形式的业务 ID、principal、身份类型、租户、角色及密码环境变量名。共享 Python 脚本可用 `load_context(path)` 读取，并通过 `resolve_password(actor)` 从进程环境或本机 `.env` 单独取得密码。失败时不会写出或报告 READY；`.runtime/management-demo-prepare-state.json` 保留阶段、冲突标签和安全恢复提示。事务同时快照并核对既有受限 seed 身份、角色、用户角色关系及授权目录；不一致时回滚。此工具只准备身份与权限，不创建售后、附件、退款或评价样本对象。

## 独立管理业务样本与恢复

身份准备成功后，`prepare-management-aftersale-demo.py`默认只生成计划。显式`--apply --phase bootstrap --confirm-dataset-id management-demo-01`才建立本机合成订单快照（7笔、10明细，标记SQL_SYNTHETIC_TEST）；它不表示实际成交，不改既有库存。已有state必须加`--resume`，按原ID、body、version和key恢复，不另起样本规避未知结果。

随后按`--phase base`准备售后及真实上传/扫描的READY附件；`--phase failed`和`--phase unknown`分别需要实际服务启用对应TEST退款结果，并在脚本环境中显式设置`MORROW_PAYMENT_ADAPTER=test`和对应的`MORROW_PAYMENT_TEST_REFUND_OUTCOME`。每次都必须带`--apply --resume --confirm-dataset-id management-demo-01`。状态/报告位于忽略的`.runtime/management-demo-aftersale-state.json`及`management-demo-aftersale.json`；初始阶段可能PARTIAL，所有必需样本就绪才报告READY。MySQL要求8.0.16以上且CHECK生效。

启动器可用`-PaymentTestOutcome SUCCEEDED -PaymentTestRefundOutcome FAILED`显式设置测试退款。独立渠道重试证明还需`-PaymentTestRefundRetryOutcome SUCCEEDED`，以及脚本环境`MORROW_PAYMENT_TEST_REFUND_RETRY_OUTCOME=SUCCEEDED`。仅原TEST记录为FAILED时使用该重试结果；渠道缓存重启后不存在的记录继续UNKNOWN，不猜测或直接重提。

`verify-management-aftersale-demo.py`默认执行只读验证，登录、读取并登出，不需要额外只读参数。负向授权/验货及重试证明分别使用`--negative-probes`、`--submit-inspection`、`--retry-provider-proof`，均须`--apply --resume --confirm-dataset-id management-demo-01`。新证明使用已消费验收明细，保留第三/四条评价演示明细；首次和重复执行都保留同一退款ID与原意图。

评价准备使用`prepare-management-review-demo.py --write --confirm-dataset-id management-demo-01`；只读验证使用`verify-management-review-demo.py --read-only`。写入验证另加`--write --confirm-dataset-id management-demo-01 --simulate-lost-reply-response`。首次POST前持久化意图；已消费pair不重置，并保留`reservedDemoSamples`中待回复/待审核两条评价。平台列表、详情和审核仅需`review:audit`。

准备或验证完成后运行`./infra/local/scripts/start-backend.ps1 -SkipBuild`恢复默认disabled支付，并核对实际运行profile。已就绪数据直接用于展示，不必重复运行写入验证。执行顺序、当前演示ID、真实验证及限制见[统一收尾记录](../../docs/testing/管理演示样本统一收尾-2026-12-07.md)。
