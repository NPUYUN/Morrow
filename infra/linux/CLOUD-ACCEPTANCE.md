# Linux / 华为云课程环境验收

本文用于独立授权的云实例或隔离 Linux 主机。当前仓库的 Windows 展示环境不参与操作。这里的命令不会自行购买资源。所有写入步骤均应在实例、网络和数据范围获得授权后执行。域名、证书、目录与账号由执行者替换。

## 1. 本机离线门禁

在 Morrow 根目录执行

```powershell
python infra/linux/verify-deployment.py --compose
python -m unittest discover -s infra/linux/tests -v
python -m unittest discover -s infra/local/tests -p test_migration_registry.py
python -m unittest discover -s infra/backup/tests
python infra/linux/package-release.py --runtime <专用构建记录目录> --check
```

第一项检查登记到 730、SQL 文件集合、发布依赖、12 个应用的有效端口与健康路径、三站代理和默认禁用配置。Compose 检查使用不插值的 config，不启动容器。最后一项核对源码指纹、JAR 和静态资源与构建记录。构建记录缺失或不一致时，先在授权的隔离构建环境完成对应构建，再重复检查。不要使用旧展示进程的产物替代当前版本。

通过后选择不存在的发布目录

```powershell
python infra/linux/package-release.py --runtime <专用构建记录目录> --output infra/local/.runtime/releases/<版本>
python infra/local/.runtime/releases/<版本>/infra/linux/manage.py verify
```

仅传输该发布目录及经可信通道记录的清单摘要。发布包不包含 .env、运行目录或私钥。源码工作树若有未提交修改，清单的 commit 只标识 HEAD，实际产物还要核对指纹。

迁移按 SQL 原始字节校验。Windows 与 Linux 的 Git 换行设置可能不同，已有数据库升级前核对历史记录中的校验和与发布包内的 SQL。不要为消除差异重写历史 SQL 或修改数据库历史。发生不一致时停止升级，使用与原发布包相同的迁移字节并调查差异。

## 2. 实例准备

使用 Linux x86_64、Docker Engine / Compose v2、PowerShell 7、Python 3、可用镜像源。安装 Bash、curl、age、flock、openssl、GNU coreutils、tar、gzip。Elasticsearch 需满足宿主机内核参数和磁盘要求。资源、镜像拉取与磁盘容量在实例上核实，特别关注 ClamAV 首次加载签名与十二个 JVM 的内存。

将可信发布包放在 `/opt/morrow/releases/<版本>`。目录和 JAR、静态资源须对容器用户可读。运行时放在 `/srv/morrow/runtime`，配置放在 `/etc/morrow`，均仅授权管理员访问。下面从发布目录执行

```bash
RELEASE=/opt/morrow/releases/release-20261221
cd "$RELEASE"
python3 infra/linux/manage.py verify
python3 -m venv /opt/morrow/venv
. /opt/morrow/venv/bin/activate
python3 -m pip install -r infra/local/requirements.txt
sudo install -d -m 700 /etc/morrow /srv/morrow/runtime
sudo pwsh -NoProfile -File infra/local/scripts/new-env.ps1 -OutputPath /etc/morrow/runtime.env
sudo chmod 600 /etc/morrow/runtime.env
ip -4 address
```

使用受保护的编辑器修改环境文件，勿将内容打印到终端或提交。保持所有生成的随机凭据。将 `MORROW_COMPOSE_PROJECT` 设置为本实例独有的 `morrow-*` 名称，`MORROW_RUNTIME_DIR` 设置为 `/srv/morrow/runtime`，`MORROW_HOST_IP` 设置为宿主机实际拥有、容器可达的私网 IPv4。该地址供 RocketMQ 广播并绑定 10911，须限制为宿主机和 Docker 网段访问。不要照抄示例 IP。将以下公开配置替换为实际 HTTPS 域名

```text
MORROW_SITE_PUBLIC_ORIGIN=https://consumer.example.invalid
MORROW_FILE_PUBLIC_ORIGIN=https://files.example.invalid
MORROW_AUTH_CAPTCHA_PUBLIC_BASE_URL=https://consumer.example.invalid/api
MINIO_API_CORS_ALLOW_ORIGIN=https://consumer.example.invalid,https://merchant.example.invalid,https://platform.example.invalid
```

默认保持 `MORROW_PAYMENT_ADAPTER=disabled`、`MORROW_AUTH_SMS_TEST_SINK_ENABLED=false`、`MORROW_MARKETING_TRANSACTIONS_ENABLED=false`。只在隔离的课程演示实例明确设置 `MORROW_PAYMENT_ADAPTER=test`、`MORROW_PAYMENT_TEST_CONTROL_ENABLED=true`，需要测试余额入账时再设置 `MORROW_BALANCE_TEST_CREDIT_ENABLED=true`。若验收营销交易，显式启用 `MORROW_MARKETING_TRANSACTIONS_ENABLED=true`。这些开关不得指向真实支付或短信渠道。内网管理、数据库、Nacos、Redis、ES、RocketMQ、MinIO 控制台不开放公网。安全组仅对授权来源开放 HTTPS，HTTP 仅用于跳转，限制 10911 的来源并检查宿主防火墙。

## 3. 初始化、启动与 HTTPS

以下操作会启动中间件并执行迁移。仅在确认目标为独立实例和专用项目后执行。init 还会写入合成账号及缺失的演示协议配置。凭据仅写入私有配置目录。

```bash
. /opt/morrow/venv/bin/activate
sudo /opt/morrow/venv/bin/python3 infra/linux/manage.py init --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
sudo /opt/morrow/venv/bin/python3 infra/linux/manage.py start --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
sudo /opt/morrow/venv/bin/python3 infra/linux/manage.py status --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
sudo /opt/morrow/venv/bin/python3 infra/linux/manage.py logs --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime --service order
```

12 个应用和 nginx 应为 healthy。网关 8000、三站 5180/5181/5182 仅监听回环。检查 `ss -lnt` 与容器健康状态。启动失败先查对应日志和依赖，不执行 down -v、不清库、不重灌种子。

配置 DNS 指向已授权实例。把 [edge-nginx.conf.example](edge-nginx.conf.example) 中四个域名、证书路径和实际桶名改为部署值，安装到宿主 Nginx 的 http 配置目录。证书须覆盖四个域名，私钥保存在发布包外。文件域名仅代理指定桶的签名请求和公开图片，保留 Host、路径、查询参数。禁止记录签名 URL。校验后加载宿主入口

```bash
sudo nginx -t
sudo systemctl reload nginx
curl -fsSI https://consumer.example.invalid/
curl -fsSI https://merchant.example.invalid/
curl -fsSI https://platform.example.invalid/
curl -fsS 'https://consumer.example.invalid/api/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=5' | python3 -c 'import json,sys; r=json.load(sys.stdin); print("code:",r.get("code"),"data present:",r.get("data") is not None)'
```

核对证书链与域名，HTTP 跳转 HTTPS，接口返回业务信封且浏览器无混合内容。若已有数据库存储回环图片 URL，需单独盘点并由授权业务流程重新发布图片；修改环境变量不会改写历史记录。检查公开图片从文件域名加载，私有文件仅凭授权短期签名读取。不得公开私有桶。

## 4. 三站业务验收

1. 消费者站用桌面浏览器和手机宽度分别打开首页、分类、搜索、详情、购物车、地址、结算和订单。刷新深层路由，核对同一 HTTPS 域名下 /api 请求、无原型数据、数量及分金额。用私有目录中生成的合成账号登录。
2. 商家站用授权商家登录，核对本店商品、库存、订单和售后。通过正常上传控件申请上传票据，浏览器向签名地址 PUT，完成扫描后确认 READY，再在本店商品中引用。检查私有凭证不能匿名读取、异店不可读取。验证图片跨站展示和 CORS 预检。
3. 平台站用授权平台账号审核演示商品或售后，验证具名权限与商家隔离。无权限账号应拒绝访问。操作均使用本次独立创建的合成对象。
4. 在明确启用 TEST 的环境以消费者创建订单，记录订单、支付组、原幂等键和金额。收银台选择 TEST 渠道，按页面设置该笔测试结果并查询至成功。核对订单状态和库存。商家按业务状态发货或消费者发起未发货取消退款。商家审核退款，查询 TEST 退款终态及订单权益、库存流水，确认仅一次。UNKNOWN 保留原请求、版本及幂等键查询恢复，禁止新建付款或退款意图。实际操作以服务端返回动作和状态为准。
5. 记录上述对象 ID 和不含凭据的状态。执行下面的受控服务重启，再登录查询原订单、售后、图片与账本，核对金额和状态不变。重启会执行迁移检查，仅在授权窗口运行。

```bash
sudo -E /opt/morrow/venv/bin/python3 infra/linux/manage.py stop --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
sudo -E /opt/morrow/venv/bin/python3 infra/linux/manage.py start --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
sudo -E /opt/morrow/venv/bin/python3 infra/linux/manage.py status --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
```

stop 停止应用与入口，保留中间件和命名卷。普通 start 不执行演示身份种子和库存重置。

## 5. 备份与隔离恢复

按 [备份说明](../backup/README.md) 在受保护目录准备 age 公钥、独立保管的私钥及设置文件。将运行时生成的 `compose.resolved.json` 私密复制到 `/etc/morrow/compose.resolved.json`，权限 0600。它包含凭据，且记录当前发布路径，每次发布后必须刷新。创建 root 所有、0700 的备份目录。以 `infra/backup/backup-settings.example` 为模板填写实际发布目录、Compose 文件、环境文件、备份目录及公钥。配置根为 `/etc/morrow`。

当前 Compose 中 Seata 使用 file store。备份前隔离入口写流量，等待全部全局事务结束并核实持久会话已排空。仅在确认后，在受保护的本次备份设置中设置 `MORROW_SEATA_STORE_MODE=file` 和 `MORROW_SEATA_DRAIN_CONFIRMED=YES_AFTER_STOP`。没有可靠排空证据时停止备份流程。不得将确认标志永久放入无人值守定时器。备份会暂停应用并恢复，需安排窗口。执行

```bash
sudo bash -c 'set -a; source /etc/morrow/backup-settings; set +a; exec bash "$MORROW_REPO_ROOT/infra/backup/backup-db.sh"'
```

检查成对的加密 SQL、配置归档与 COMPLETE manifest。MinIO 字节不在数据库归档中。停写窗口内另外使用受保护的对象存储备份机制保存两个桶的对象、必要元数据及版本，并核对清单和校验和。可用已授权、预配置的 mc alias 将对象复制至独立加密备份目标，禁止使用 --remove。对象版本历史及恢复策略需单独验证。

对未启用对象版本历史的演示桶，可在确认所有对象写入均已暂停后使用下列示例。别名须事先在受保护的 mc 配置中建立，目标使用本次备份专属的新前缀。数据库备份脚本会恢复应用，因此复制期间仍须保持入口及后台对象写入暂停。无法证明停写时使用存储侧一致性快照，并记录对应恢复点。

```bash
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
mc mirror --preserve source/mall4cloud "encrypted-backup/$STAMP/mall4cloud"
mc mirror --preserve source/morrow-private "encrypted-backup/$STAMP/morrow-private"
mc diff source/mall4cloud "encrypted-backup/$STAMP/mall4cloud"
mc diff source/morrow-private "encrypted-backup/$STAMP/morrow-private"
```

`mc diff` 只作清单初查，另核对受保护的对象校验和与必要元数据。恢复时仅向新建的隔离桶执行反向复制，例如 `mc mirror --preserve "encrypted-backup/$STAMP/mall4cloud" isolated/mall4cloud`，私有桶同理，随后核对引用和权限。启用版本控制的桶还需使用支持版本历史的备份方案。

在隔离恢复主机或窗口中，使用与备份相同的发布版本和迁移登记。将 `restore-settings.example` 中的路径填入受保护的恢复环境，私钥不入库。用实际归档路径替换下方变量

```bash
export MORROW_REPO_ROOT=/opt/morrow/releases/release-20261221
export MORROW_ACTIVE_CONFIG_ROOT=/etc/morrow
export MORROW_RESTORE_REPORT_DIR=/srv/morrow/restore-reports
export MORROW_BACKUP_AGE_IDENTITY_FILE=/run/secrets/morrow-age-identity
ARCHIVE=/srv/morrow/database-backups/morrow-db-YYYYMMDDTHHMMSSZ.sql.gz.age
TARGET=morrow-restore-$(date -u +%Y%m%dT%H%M%SZ)
sudo --preserve-env=MORROW_REPO_ROOT,MORROW_ACTIVE_CONFIG_ROOT,MORROW_RESTORE_REPORT_DIR,MORROW_BACKUP_AGE_IDENTITY_FILE \
  bash "$MORROW_REPO_ROOT/infra/backup/restore-db-isolated.sh" --archive "$ARCHIVE" --apply \
  --isolated-target "$TARGET" --config-target "/srv/morrow/$TARGET-config"
```

恢复脚本要求本地已有 mysql:8.0.35 镜像，创建无网络的新容器及新卷，拒绝已有目标，保留恢复结果供审查。核对报告中的迁移摘要、关键表数量、资金、库存与权益汇总。单独把对象备份恢复至隔离 MinIO，核对对象与文件引用，再审查解密出的配置，改为隔离的项目名、地址和端口后启动隔离应用做只读查询。没有完成对象恢复和应用查询前，不认定完整恢复成功。隔离卷及审计记录保留，由负责人另行处置。

升级或回滚使用 README 中的 `upgrade` / `rollback`，必须先配置上述备份。脚本拒绝缺少当前迁移的目标，不执行数据库降级。切换失败时先核对实际已应用迁移与备份，再决定兼容版本或隔离恢复，勿直接回退数据库。

## 6. 证据边界

离线检查只证明文件、配置与静态对应关系。HTTPS 证书、域名解析、镜像启动、云网络、扫描与对象存储、TEST 交易、重启和恢复均须在实例上分别验收。保留脱敏证据及失败原因，禁止记录密码、Token、签名 URL 或真实个人信息。
