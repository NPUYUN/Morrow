# MyBatis-Plus兼容接入验收

2026-12-07，基于主工作树`feat/backend-integration`的`4ef6e9f`，参考前端`4be552c`及其REQ-TECH-01。MyBatis-Plus本轮由主对话独立实施，没有委派其他对话修改持久层。主对话按本轮授权统一收尾、验证并提交至`feat/backend-integration`；具体提交及远端CI结果以Git历史和对应Actions运行记录为准。

## 实现

- 固定`mybatis-plus-spring-boot3-starter:3.5.12`，满足课程3.5.3+要求；保留Java17、Spring Boot3.4.3、Seata2.0.0。采用Boot3专用starter，按官方[安装说明](https://baomidou.com/getting-started/install/)避免重复引入原MyBatis starter。选用与现有Boot3.4代际相近的固定版本，并通过本轮依赖树及测试验证，不追随未验证的升级。
- `common-database`使用MP starter和PageHelper 6.1.0核心组件，由生产`MybatisConfig`注册一次`PageInterceptor`并绑定原`pagehelper.*`配置，保留XML Mapper及原GeneratedKeyInterceptor。PageHelper旧Boot starter的自动配置会硬引用已排除的`MybatisAutoConfiguration`，实际启动发现后已移除该适配层。Leaf不依赖common-database，保留独立MyBatis starter及原版本管理。依赖树确认业务模块不重复携带旧starter，Leaf没有引入MP。
- Nacos模板保留Leaf使用的`mybatis`配置，增加等价`mybatis-plus`配置。既有XML路径、驼峰映射及Mapper扫描保持一致，没有新增全局分页、租户、逻辑删除或乐观锁插件。
- 当前生产`GET /mall4cloud_user/user_addr/list`实际使用`ConsumerAddressReadMapper extends BaseMapper<ConsumerAddressRow>`和LambdaQueryWrapper，强制按服务端userId过滤，按默认地址及ID降序返回。读取PO显式映射包括version在内的现有字段，外部仍使用原AddressProjection序列化协议。
- 单项读取及地址写入保留原JDBC路径、父user行锁、10地址上限、版本CAS、默认规则与afterCommit缓存失效。列表读取前清理当前SqlSession一级缓存，避免同事务JDBC修改后MP仍返回旧地址或旧version；未改变其他旧Mapper的缓存策略。

本轮没有新增业务路由、数据库迁移或接口模型。275操作/264模型保持不变，生成契约只更新后端源码指纹。

## 本轮执行结果

| 检查 | 结果 |
| --- | --- |
| Java17完整reactor及过滤依赖树 | 全部成功 |
| Maven Surefire | 569测试、129 suites，0失败/错误/跳过 |
| 地址与Boot定向测试 | 11通过，包含原地址7项、新增3项及Boot兼容1项，是569的子集 |
| 契约生成、验证及工具回归 | 7通过；275操作/264模型不变 |
| 前端格式、类型与单元测试 | 格式及4包类型检查通过；23文件147测试通过 |
| 管理页浏览器夹具 | 15通过，另15按站点角色跳过；不代表真实后端联调 |
| 本地启动脚本 | PowerShell语法检查、26项恢复保护检查及认证工具5项Python分支通过 |
| Git diff格式检查 | 通过 |

上表为首次技术接入检查快照；下方真实启动补验增加一项配置注册回归测试，最终后端总数为570。

SQL测试使用真实H2 MySQL模式、真实MP SqlSessionFactory和Spring事务，不是Mock Mapper。覆盖地址归属、排序、空列表、历史地区空值、JSON类型、默认切换、并发CAS、地址上限、缓存提交/回滚；新增测试在同一事务中先MP读取、JDBC修改、再MP读取，确认新值可见且回滚后恢复原值。

PageHelper兼容测试执行现有UserAddrMapper XML：同线程第二页读取2条、真实总数5/总页数3，随后MP读取完整5条，分页ThreadLocal为空。Boot测试加载实际Nacos模板中的持久层配置和生产Mapper扫描，确认唯一MP SqlSessionFactory、旧XML与BaseMapper statement可用，两种原拦截器各注册一次；通过真实映射插入调用一次Leaf客户端，取得并持久化预期ID。

可复现命令（先设置JAVA_HOME/PATH为JDK17）：

```powershell
mvn -B -ntp -f backend/pom.xml test dependency:tree '-Dincludes=com.baomidou:*,org.mybatis:*,org.mybatis.spring.boot:*,com.github.pagehelper:*'
mvn -B -ntp -f backend/pom.xml -pl mall4cloud-user -am '-Dtest=ConsumerAddressServiceTest,MybatisPlusBootCompatibilityTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
python docs/api/tools/build_contract.py
python docs/api/tools/validate_contract.py
python -m unittest discover -s docs/api/tools/tests -v
```

机器摘要见[本轮证据](mybatis-plus-integration-2026-12-07.json)。收尾再次执行完整Maven和契约工具检查，结果与本报告一致；前端票据夹具改用当前时间计算有效期，避免固定历史日期造成测试失效。

备份策略补充修正：允许构建前临时备份受管服务的JAR；构建、启动或种子初始化失败时保留备份并尝试按原Java/运行配置恢复。只有全部服务端口/PID与种子初始化检查通过、源码指纹仍匹配后，才自动清理历史备份，保留当前可运行JAR及最新构建/进程记录；清理失败仅告警，不回滚已启动的新服务。补充7项临时文件生命周期/路径边界测试及26项既有保护检查通过，未启动真实服务。这不代表磁盘上既有`artifact-backup`本次已删除；该目录待新版本实际启动验证通过后清理。

## 验收边界

课程技术缺口已落实为依赖、生产调用和SQL集成测试。并非所有旧Mapper都迁为BaseMapper，也没有改变任何已冻结业务规则。

首次技术接入检查未启动Docker或服务，真实MySQL/HTTP/Seata当时记为NOT_RUN。后续本次启动已完成下述地址HTTP/MySQL及基础读取补验；交易、验货、回复和Seata故障回滚仍需按各自脚本复验。12月3日的179/111条真实检查只属于历史证据，不计为本轮复验。

会员营销、完整后台、移动端、华为云/Kubernetes、压测和最终交付材料不在本次技术接入完成范围。

## MP阶段实际启动与备份清理补验

2026-12-07，Git基线`aeddf1a`，记录该阶段的启动兼容修正；其后的管理演示整合及573项最终回归见[统一收尾](管理演示样本统一收尾-2026-12-07.md)。首次真实启动在RBAC中暴露PageHelper旧Boot适配层的缺类问题；改用同版本PageHelper核心组件及生产插件Bean，并增加Spring完整配置注册路径的回归检查后，12个服务全部启动成功。

- JDK17完整Maven回归：570测试、129 suites，0失败/错误/跳过；地址及Boot定向12项为其子集。契约生成/校验及工具回归7项通过，接口规模不变。
- Nacos已发布最新模板，12个运行进程的端口、Java17版本、源码指纹和JAR SHA-256均与最新构建/进程记录匹配。
- `verify-address-contract.py --run-fixtures`：真实网关/MySQL的104项地址契约、CRUD、默认切换、CAS、数量上限和归属检查通过，`cleanupDone=true`，专属临时消费者及地址已清理。
- 三身份登录/退出、本人资料、地址、购物车、订单、商家库存及公共目录读取：19次HTTP请求、53项检查通过，未创建订单或发起支付。
- 历史备份目录在本次启动前已不存在；启动过程创建的临时备份目录已按成功门清理。最终核对`artifact-backup`不存在，12个应用的`.jar.original`为0，`backend-build*`仅保留最新`backend-build.json`，当前运行JAR和`backend-pids.json`保留。不将其表述为本次新释放了32.25GiB。

本机最新运行证据：`infra/local/.runtime/backend-runtime-verification.json`、`address-contract-verification.json`、`backend-startup.log`及`backend-build.json`，均为忽略的本地文件。Seata故障注入、完整交易/退款链路未在本次重新执行。
