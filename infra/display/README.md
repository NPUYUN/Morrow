# 复现北京演示商城

在已经运行的商城上，执行 `python -B infra/display/import_display.py apply ...` 即可上传图片、追加商品、刷新分类缓存、同步搜索并检查首页。首次部署请按下文选择 [Windows 本机](#windows) 或 [Linux 服务器](#linux) 的步骤。所有命令都从仓库或发布包根目录执行。

## 展示内容

| 内容 | 导入数量 |
| --- | ---: |
| 展示店铺、品牌 | 24 家、48 个 |
| 分类 | 平台 204 项、店铺 120 项 |
| 商品、规格、初始可用库存 | 864 款、2,592 个 SKU、400,086 件 |
| 公开图片 | 1,457 个对象，1,148 份去重文件，约 40.3 MiB |
| 平台首页 | 3 张主轮播、2 张侧图、6 个精选区块共 60 张商品卡 |
| 店铺首页 | 每店 1 张轮播、1 个推荐区块 |
| 平台热搜 | 新增 9 条 |

展示数据来自 12 月 21 日交付版的公开目录。北京站原有 3 款上架课程，所以搜索共显示 **867 款**。只有展示数据的空商城显示 864 款。旧订单、销量、评价、用户、收货地址、管理身份、私有图片和登录凭据不随包提供。原有经理账号仍管理自己的课程店，新增的 24 家店用于浏览展示，商家履约和支付退款测试请继续使用专用测试店铺。

普通 Git 克隆即可取得完整图片，无需 Git LFS、网盘或外部图床。应用自己的 Logo、侧边海报和入口插画随前端代码构建。不要用离线原型模式检查数据库里的商品。

## 离线检查

只需 Python 3.10 或更高版本，以下命令不连接服务器，也不读取私有配置。

```sh
python -B infra/display/import_display.py check
python -B -m unittest discover -s infra/display/tests
```

成功时显示 `CHECK PASS`。检查覆盖 23 张表的展示数据、店铺与图片归属、分类、库存、搜索投影、图片字节及署名文件。保留 [素材署名](NOTICE.txt) 和 [逐图来源](photos.json)。商品照片来自 Amazon Berkeley Objects，按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 使用，专题图来源见署名文件。

<a id="windows"></a>
## Windows 本机

首次运行需要 Git、PowerShell 7.2+、Docker Desktop（Linux 容器、Compose v2）、JDK 17、Maven 3.9+、Python 3.10+、Node.js 22.20+ 和 pnpm 11.25.0。确认 `java -version` 和 `mvn -version` 都使用 JDK 17。首次安装需要网络下载依赖、容器镜像及 ClamAV 特征库。详见 [本机服务说明](../local/COMPLETE-LOCAL.md)。

在 PowerShell 中执行。已有运行中的 `morrow-complete` 可跳到导入步骤，不要重建环境文件。

```powershell
git clone --branch master https://github.com/NPUYUN/Morrow.git
Set-Location Morrow
python -B infra/display/import_display.py check
python -m pip install -r infra/local/requirements.txt
pnpm install --frozen-lockfile
$localEnv = 'infra/local/.runtime/complete-local/local.env'
if (-not (Test-Path -LiteralPath $localEnv)) {
    pwsh -NoProfile -File infra/local/scripts/new-env.ps1 -OutputPath $localEnv
}
# 仅首次创建课程样品时，用仓库中的同款课程封面代替旧外部图片。
$env:MORROW_DISPLAY_COURSE_COVER = '1'
pwsh -NoProfile -File infra/local/local.ps1 start
pwsh -NoProfile -File infra/local/local.ps1 status
```

检查 12 个 Java 服务与三站均已启动。新环境默认关闭支付，查看商城无需打开支付。登录信息保存在本机 `infra/local/.runtime/complete-local/LOCAL-ACCESS.md`。该文件和 `local.env` 仅供本机使用。首次创建课程封面选项不会改写旧商品的图片。

**导入和复查**。先确认预检输出的项目名和图片地址，再执行后两条命令。任何一步失败时，请先看下方恢复说明。

```powershell
$localEnv = 'infra/local/.runtime/complete-local/local.env'
python -B infra/display/import_display.py plan --env $localEnv
python -B infra/display/import_display.py apply --env $localEnv
python -B infra/display/import_display.py verify --env $localEnv
```

打开 [首页](http://127.0.0.1:5180/)、[全部商品](http://127.0.0.1:5180/search)、[耳机详情](http://127.0.0.1:5180/products/9910000000123)、[店铺](http://127.0.0.1:5180/shops/9921400000000)。另有 [商家端](http://127.0.0.1:5181/) 和 [平台端](http://127.0.0.1:5182/)。默认图片源为 `http://127.0.0.1:9000`，消费者站会代理公开商品图片。验收后可用 `pwsh -NoProfile -File infra/local/local.ps1 stop` 停止本机服务并保留卷。

<a id="linux"></a>
## Linux 服务器

1. 新主机先按 [Linux 发布说明](../linux/README.md) 从当前 Git 版本生成发布包，配置独立部署并执行 `manage.py init` 和 `start`。构建依赖和服务镜像需单独准备。新打包流程会收录 Git 已跟踪的 `infra/display/`。已有 R11 部署可直接在同机的当前 Git 检出目录执行下方命令，不需要覆盖应用目录。请勿替换线上运行配置或在存量机器重复执行整机初始化。
2. 检查迁移 750 已执行，MySQL 8、Redis、MinIO、Elasticsearch、Canal、商品服务和三站均就绪。脚本经本机 Docker 确认 Compose 项目，入口为消费者站 `5180`，补缺索引时读取商品服务 `9104`，MinIO 仅连回环 `9000`，ES 端口读取私有环境配置。支付适配器限 `test` 或 `disabled`。
3. 选择访问方式后再导入。北京私有预览使用 `MORROW_FILE_PUBLIC_ORIGIN=http://127.0.0.1:19000`，表示浏览器的图片入口。若用自己的 HTTPS 图片域名，请先配置公开图片的只读反向代理和对应的 `MORROW_FILE_PUBLIC_ORIGIN`，不得包含路径、查询参数、凭据或尾部斜杠。这个地址会写入商品数据与索引，事后改环境变量不会修改已保存的链接。
4. 在目标服务器上，使用有权访问本机 Docker 和私有配置的账户执行。命令只传文件路径。已有服务器应先确认备份可用，选没有并发编辑商品的时段。

```bash
set -e
PY=/opt/morrow/venv/bin/python
ENV_FILE=/etc/morrow/runtime.env
RUNTIME=/srv/morrow/runtime
"$PY" -B infra/display/import_display.py check
"$PY" -B infra/display/import_display.py plan --env "$ENV_FILE" --runtime "$RUNTIME"
"$PY" -B infra/display/import_display.py apply --env "$ENV_FILE" --runtime "$RUNTIME"
"$PY" -B infra/display/import_display.py verify --env "$ENV_FILE" --runtime "$RUNTIME"
```

按实际安装位置替换以上路径。私有配置与运行目录必须是现有部署的一对，不能直接使用示例文件。新建 [ECS TEST 环境](../linux/ECS-TEST.md) 时，先完成基础课程商品初始化和三站健康检查，再追加展示目录。ECS 的历史离线发布包不会随 Git 提供。

### 在浏览器查看私有服务器

北京模式下，在浏览器所在电脑保持下列连接。自行替换尖括号占位符，并通过可信渠道核对服务器指纹。若已有相同端口的项目隧道，直接复用。

```sh
ssh -N -o ExitOnForwardFailure=yes -i "<本机私钥路径>" -L 127.0.0.1:15180:127.0.0.1:5180 -L 127.0.0.1:15181:127.0.0.1:5181 -L 127.0.0.1:15182:127.0.0.1:5182 -L 127.0.0.1:19000:127.0.0.1:9000 "<用户>@<服务器地址>"
```

访问 [云端首页](http://127.0.0.1:15180/)、[搜索](http://127.0.0.1:15180/search)、[详情](http://127.0.0.1:15180/products/9910000000123)、[店铺](http://127.0.0.1:15180/shops/9921400000000)、[商家](http://127.0.0.1:15181/) 和 [平台](http://127.0.0.1:15182/)。各服务实际运行在服务器上。缺少最后一条图片转发时，页面可能打开而照片加载失败。无需向公网开放数据库、MinIO 控制台或微服务端口。

## 如何判断结果和恢复

| 命令或状态 | 含义与处理 |
| --- | --- |
| `plan` | 只做预检，使用连接内临时表，对业务表、图片和索引均不写入。确认目标项目、图片地址与数量。 |
| `NEW` | 目标商品编号段尚未使用。允许保留已有课程商品。店铺重名、编号或外部关联冲突、平台已有首页区块、已预分配的号段重叠都会停止导入。 |
| `MATCHED` | 目录已存在，且与初始展示快照一致。再次执行 `apply` 不重插业务数据，可补齐缺失的对象或搜索记录。 |
| `APPLY PASS` | 图片逐个核对类型和 SHA-256。商品、库存、首页、文件引用、店名登记和两个 Leaf 号段水位在同一数据库事务中写入并复核。只失效相关分类等缓存，等待 Canal 后仅为缺项读取实时商品并用 ES `create` 补齐。 |
| `VERIFY PASS` | 复核全部商品的索引关键字段、图片以及真实 Web 首页、24 家店的推荐、搜索总数和一款商品的详情。浏览器端仍应亲自确认图片入口连通。 |
| 中断或冲突 | 先重新运行 `plan`。数据库事务失败时，已上传图片可能保留，重跑会核对并复用。数据库已提交但后续失败时，修复服务后再执行 `apply`。若有不同内容、部分占号、库存或价格已变，立即停止，保留原记录，改用独立演示环境或单独评估迁移。 |

这是初始展示快照的严格比对工具，实际交易改变库存后可能提示差异。它不会重置库存、清库、改绑用户或覆盖同名对象。不要直接执行 `catalog/product.ndjson` 中的原始索引动作，不要把私有配置、会话或整库备份提交到 Git。
