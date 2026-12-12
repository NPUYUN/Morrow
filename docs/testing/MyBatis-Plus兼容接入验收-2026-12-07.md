# MyBatis-Plus兼容接入验收

本报告保留27bb08b/aeddf1a阶段证据。前端第23轮实际打包启动发现PageHelper自动配置缺旧MyBatis类，第23轮已修订为同版本分页核心直注册，正常产物12服务及真实MySQL地址读取已通过；最新源码与运行证据以[第23轮验收](后端增量与小程序CLI-v0.16.md)为准，旧569项记录不替代该修订的验证。

2026-12-07，基于主工作树`feat/backend-integration`的`4ef6e9f`，参考前端`4be552c`及其REQ-TECH-01。MyBatis-Plus本轮由主对话独立实施，没有委派其他对话修改持久层。主对话按本轮授权统一收尾、验证并提交至`feat/backend-integration`；具体提交及远端CI结果以Git历史和对应Actions运行记录为准。

## 实现

- 固定`mybatis-plus-spring-boot3-starter:3.5.12`，满足课程3.5.3+要求；保留Java17、Spring Boot3.4.3、Seata2.0.0。采用Boot3专用starter，按官方[安装说明](https://baomidou.com/getting-started/install/)避免重复引入原MyBatis starter。选用与现有Boot3.4代际相近的固定版本，并通过本轮依赖树及测试验证，不追随未验证的升级。
- `common-database`改用MP starter，排除PageHelper传递的原starter/自动配置；继续保留PageHelper、XML Mapper及原GeneratedKeyInterceptor。Leaf不依赖common-database，保留独立MyBatis starter及原版本管理。依赖树验证所有携带MP的模块都未重复携带原starter，Leaf没有被MP引入。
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

本轮未启动Docker、未改写共享数据库、未重启12个服务；真实MySQL/HTTP/Seata联合验证记为NOT_RUN，不能用H2结果替代。后续统一启动时需重新发布Nacos模板并重建服务，再运行既有地址、交易、验货与回复分项脚本核对真实环境兼容。12月3日的179/111条真实检查只属于历史证据，不计为本轮复验。

会员营销、完整后台、移动端、华为云/Kubernetes、压测和最终交付材料不在本次技术接入完成范围。
