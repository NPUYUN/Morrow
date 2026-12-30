# Morrow 华为云单机 TEST 部署

适用于全新的 Ubuntu 22.04 amd64 课程测试机。本次应用基线是 master 的 59f2c8b，打包时增加了本地 Linux 启动与验收脚本。实际发布号由 RELEASE 标识。包在 infra/local/.runtime/releases/ecs-59f2c8b，Git 忽略该目录。使用项目根目录下的 PowerShell 运行以下命令。

## 准备和连接

仅给操作者当前出口地址放行 SSH。三站和 MinIO 走隧道。首次使用 OpenSSH 的 accept-new 记录主机密钥，已有指纹不匹配时停止。可事先从可信的实例控制台核对并写入 infra/local/.runtime/ecs_known_hosts。私钥放在仓库之外，客户端只把路径交给本机 OpenSSH。该部署针对没有现存业务或 Docker 数据的新主机。默认使用系统盘，不分区、不格式化或挂载附加盘。已有 Docker 或旧安装应先核查，不能用本脚本覆盖升级。

```powershell
$kit = 'infra/local/.runtime/releases/ecs-59f2c8b'
python -B infra/linux/ecs.py verify --kit $kit
# 以下本地复演不联网，不需要 SSH。需要已有 ubuntu:22.04 镜像。
python -B infra/linux/ecs.py rehearse --kit $kit
# 替换占位符。ubuntu 账户需具备无交互 sudo 权限，默认使用 root。
$target = @('--kit', $kit, '--host', '<ECS公网IPv4>', '--key', '<本机私钥绝对路径>', '--user', 'root')
python -B infra/linux/ecs.py probe @target
python -B infra/linux/ecs.py deploy @target
python -B infra/linux/ecs.py status @target
```

probe 只读取系统版本、CPU、内存与磁盘。deploy 上传清单中的归档、版本号、脚本与清单本身。传输中断后再次执行同一命令，会校验已有前缀并续传。启动交由 systemd 管理，客户端显示已启动只代表任务下发。检查 status 中 bootstrap_exit=0、阶段 PASS 与本次测试输出。失败时看 /root/morrow-ecs.log 及 /etc/morrow/ecs-stage，日志留在实例内并注意脱敏。保留原卷、请求记录和配置，不自动清空数据库。若尚未产生阶段文件，查看 /root/morrow-ecs.exit 及 systemd 状态。

## 运行内容

- 在 /opt/morrow/releases 下解包应用和依赖。Docker 卷使用宿主默认位置，私有配置在 /etc/morrow/runtime.env，运行目录为 /srv/morrow/runtime。首次设置随机凭据，开启 TEST 支付、测试短信收件箱和营销事务，关闭外部支付回调与余额测试充值。不会传输电脑上的 local.env、演示数据库、浏览器会话或个人资料。
- 10 个中间件容器、12 个 Java 服务和 1 个三站 Nginx。RocketMQ 的 10911 绑定 Docker 网桥，其他应用和中间件使用回环。生成的 /etc/morrow/LOCAL-ACCESS.md 只在服务器管理员目录留存。
- 首次在空库中创建合成账号、两家店、两条地址、四件样品及图片，其中两件可购，一件零库存，一件下架。重复执行不会补回已用库存。使用此数据做功能测试，不能按本地展示库的 870 件商品验收内容一致性。
- 启动时检查服务及监听、MinIO 图片、搜索同步、三站入口、匿名访问拒绝和商品详情，发起 2 并发共 12 次搜索，然后登录并报价。不会在启动期间自动提交订单。

## 后续测试

```powershell
python -B infra/linux/ecs.py smoke @target
# 限本次私有 TEST 实例。会在测试库产生一笔模拟交易及退款记录。
python -B infra/linux/ecs.py trade-test @target
# 在独立进程中保持运行，关闭该进程会断开本机访问。
python -B infra/linux/ecs.py tunnel @target
```

- 隧道入口依次为 http://127.0.0.1:15180、http://127.0.0.1:15181、http://127.0.0.1:15182，文件入口为 http://127.0.0.1:19000。原电脑上的 5180 至 5182 保留给本地展示版。核对三站登录、权限隔离、搜索、图片、购物车、订单、售后及商家和平台操作。
- trade-test 使用合成账号和专属商品，验证报价、原单提交、TEST 渠道、模拟付款、未发货取消、商品款退款、营销补偿状态和订单关闭。按项目当前规则单列运费。请求标识持久化在 /srv/morrow/runtime/ecs-test-intent.json。意图未确认时只恢复原单。完成后重跑只报告已有结果。不要删除日志后反复提交。
- 本机复核时搜索有 total、pages，缺 pageNum 和 pageSize。重新核对输出中的 pageFieldsPresent，对照 API 契约单独记录。
- 通过后另做多账户注册登录、同一库存竞争、并发付款和重复通知、退款一致性及持续负载测试。使用独立测试数据和授权压测机，分别记录实际吞吐量、P95、P99、错误率和服务器资源。启动样本不能推算上限。本包不做生产支付、云上高可用或备份恢复验收。

## 复核与重新封包

```powershell
python -B -m unittest discover -s infra/linux/tests
python -B infra/linux/verify-deployment.py --compose
python -B infra/linux/pack_ecs.py --kit $kit --runtime infra/local/.runtime/source-delivery-20261221
python -B infra/linux/ecs.py verify --kit $kit
```

保留已验证的 middleware.tar、java.tar 及 support.tar 可重封应用。替换依赖或 Dockerfile 时须单独重建对应离线资源和锁，再完整复演。重封会改变发布号，已有部署走 infra/linux/README.md 的升级和备份流程。
