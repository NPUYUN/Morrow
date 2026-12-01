# Morrow 本机后端联调环境

本配置用于本机开发和集成验收：中间件运行在 Docker Desktop，Mall4Cloud Java 服务运行在 Windows 主机，所有对外映射端口限制在 `127.0.0.1`。使用 Docker 是为了在本地复现 MySQL、Redis、Nacos、Elasticsearch、RocketMQ、Canal、Seata、MinIO 依赖，不代表生产上线必须使用 Docker。生产部署方式由项目部署方案决定。

## 环境要求

第16轮合成订单验证脚本为`scripts/verify-fulfillment.ps1`。需要三个普通站点运行；临时TEST支付仅用于本机合成账号，保存配置必须disabled。已有运行状态使用`-Resume`，不会新建第二笔订单；`-Resume -PaidAftersaleOnly`只验证已付款售后，明确保留发货阻塞。脚本在finally恢复支付和TEST承运商配置，通过业务接口回补库存，审计记录保留。当前全履约被配送类型冲突阻塞，运行前阅读[接口交接](../../docs/api/测试付款与履约联调-v0.12.md)。

`start-backend.ps1 -Restart -StartupConcurrency 3`可在中间件重启后重建受本地PID清单管理的Java进程；并发范围1—3，默认1。正常启动根据JAR、JDK、源码及运行配置复用进程，发现临时TEST配置时重启为默认配置，不沿用遗留测试支付。

- Windows PowerShell、Docker Desktop Linux Engine 和 Docker Compose v2。
- JDK 17（Maven reactor 使用 Java 17 编译目标）及 Maven 3.9+。
- Python 3.10+，用于生成消费者密码 BCrypt hash。
- 可用端口：13306、6379、8000、8091、8848、9000–9001、9100–9108、9112–9114、9200、9876、10909、10911–10912、11111。主机 MySQL 占用 3306 时保留默认映射 13306；需要调整时修改本机 `.env` 的 `MORROW_MYSQL_PORT`。Elasticsearch 宿主机端口可用 `MORROW_ELASTIC_PORT` 调整，默认 9200；遇到端口占用时选用空闲端口，脚本和搜索服务会读取同一配置。Biz 使用 9114，因为 9000/9001 留给 MinIO。

## 首次启动

在仓库根目录运行：

```powershell
./infra/local/scripts/new-env.ps1
# 生成随机本机凭据；按需编辑端口，不要提交.env或粘贴到日志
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
3. 发布本机 Nacos 配置，创建/检查 Elasticsearch `product`、`order` 索引。订单 `orderItems` 使用 `nested` mapping。已有索引不兼容时脚本给出版本化索引、重建和 alias 切换提示，不会静默删索引。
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

脚本不执行 `docker compose down -v`，不会删除数据库、ES 或 RocketMQ 数据卷。PID 清单兼容旧数字与新结构化记录，包含Platform/Biz；只管理允许列表中的 Morrow JVM，并核对进程 jar 路径与监听端口，不会结束占用端口的外部程序。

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
| Elasticsearch | `http://127.0.0.1:9200`（按`MORROW_ELASTIC_PORT`调整） |
| MinIO 控制台 | `http://127.0.0.1:9001` |
| MySQL | `127.0.0.1:13306`（可由 `MORROW_MYSQL_PORT` 调整） |
| Redis | `127.0.0.1:6379` |
| Canal | `127.0.0.1:11111` |

消费者 PC 的 Vite 代理将 `/api` 剥除并保留 `/mall4cloud_*` 服务前缀，默认目标是 `http://127.0.0.1:8000`。在本仓库根执行`pnpm install --frozen-lockfile`和`pnpm dev:sites`，普通模式消费者/商家/平台分别位于5180/5181/5182。原型夹具不能作为后端验收证据。

`python infra/local/scripts/verify-web-core.py`通过实际前端代理做只读检查；加`--exercise-order`可使用空购物车的合成测试消费者加购、建未付订单、核验预占、取消并等待库存释放。脚本读取本机.env，记录不含凭据的结果，保留取消订单用于审计，不发起付款。默认结果保存在忽略目录`infra/local/.runtime/web-core-verification.json`，可用`--output`覆盖。

完整网关验收命令为 `./infra/local/scripts/verify-local.ps1`。它检查 API-01—11、三层分类及后代和兄弟分类隔离、登录锁定/会话失效、购物车整数增量和库存边界、两个店铺报价及用户地址隔离，并通过商家下架/上架操作检查 MySQL → binlog → Canal → RocketMQ → Search → Elasticsearch 同步。

Docker Desktop关闭后，既有Java进程可能保留失效的连接。恢复中间件后如出现Redis/数据库超时，先停止本项目Java服务并重新启动，再通过实际API检查；TCP端口存在不能替代接口健康。停止脚本核对PID、Java进程名及JAR绝对路径，不结束无关程序。

`python infra/local/scripts/verify-public-read.py`通过消费者Web代理检查两店商品隔离、公开评价排序/有图查询及两位合成消费者地址隔离。仅认证会话会创建/退出，不新增或修改业务记录；结果默认写入忽略目录`.runtime/public-read-verification.json`（位于infra/local）。
