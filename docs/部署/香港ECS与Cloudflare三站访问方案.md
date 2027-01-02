# Morrow 香港 ECS 与 Cloudflare 三站访问方案

适用于 `master/c8199a6` 的课程演示。下文使用示例域名，尚未创建香港实例、DNS 记录或 Cloudflare 项目。北京实例继续承担独立的私有 TEST 验收。

## 1. 确定访问范围

建议用一台华为云中国香港 ECS 提供业务、数据库、图片与文件服务。Cloudflare Pages 托管三个独立网页，消费者 PC 和手机 H5 共用一个网址。访客用浏览器打开即可，无需 SSH、VPN 或安装 APK。

| 入口示例 | 发布内容 | 访问范围 |
| --- | --- | --- |
| `shop.example.com` | 消费者站，含 H5 | 公开浏览，购物车、下单等操作保留商城登录 |
| `merchant.example.com` | 商家站 | 商家登录及店铺权限，建议叠加 Cloudflare Access |
| `admin.example.com` | 平台站 | 平台登录及岗位权限，建议叠加 Cloudflare Access |
| `origin.example.com` | 香港本机 API 代理 | Access 的 Service Auth 策略仅放行指定 Pages Functions 服务令牌 |
| `files.example.com` | 香港本机对象存储代理 | 商品公共图片可读，私有附件凭短期签名读写 |

[华为云备案说明](https://support.huaweicloud.com/icp_faq/icp_05_0102.html)将香港列入无需办理中国大陆 ICP 备案的区域。公开业务源站、数据库和图片均落在香港；不把北京测试节点用作公网回源。

Cloudflare Pages 可自动分配 `项目名.pages.dev`。它覆盖前端地址，[使用 Tunnel 发布稳定应用](https://developers.cloudflare.com/tunnel/get-started/)还要将一个自己控制的域名接入 Cloudflare。若已有可用域名，直接增加上述子域名即可。不要依赖随机的 Quick Tunnel 链接分发正式演示地址。若为管理站启用了 Access，须同时限制默认 `pages.dev` 入口及预览部署，防止绕开自定义域名上的访问策略。

### 只做课程演示，暂时没有自己的域名

可以先在 Cloudflare 查看账号是否可用 [Workers VPC Services](https://developers.cloudflare.com/workers-vpc/configuration/vpc-services/)。按官方文档，该功能目前为 Beta。下面是一条独立的试验路线，需要实际验证可达性、签名文件和请求额度。

1. 在香港运行 `cloudflared`，通过 Tunnel 将本机受限的 API 代理、对象代理分别注册为两项 VPC Service。仅允许连接这两个目标。不要把数据库和管理端口加入绑定。
2. 为三个 Web 站分别建 Worker，用 [Static Assets](https://developers.cloudflare.com/workers/static-assets/routing/single-page-application/) 绑定第 4 节中对应的 dist。设置 `not_found_handling = "single-page-application"`、`run_worker_first = ["/api/*"]`，由 Worker 通过 API 对应的 VPC Service 转发请求。需单独编写路由，且保持第 3 节的鉴权、接口范围和测试功能限制。
3. 单独建立受限文件 Worker 对接对象代理，将其 HTTPS 地址配置为文件服务域名。签名时和访问 MinIO 时外部 Host 必须一致。上传、下载和过期检查通过前不要分发链接。
4. 用 [workers.dev](https://developers.cloudflare.com/workers/configuration/routing/workers-dev/) 提供的地址设置三站构建变量和服务端白名单，例如 `https://morrow-shop.<账号子域>.workers.dev`。先用受限入口验收，再开放消费者浏览。这条路线不需要给香港后端分配一个公开的 Tunnel 主机名。若使用自有域名和 Pages，继续按下文配置，不必重复部署 Workers。

## 2. 准备香港服务器

1. 在华为云控制台选中国香港区域，购买按需计费 Linux x86_64 ECS。建议先匹配北京测试机的 8 vCPU、32 GiB 内存、80 GiB 系统盘，便于沿用现有服务规模。这是建议配置，不是最低要求。需要能访问互联网，可用弹性公网 IP 或已有的出网方式。SSH 入站仅放行维护者当前公网 IP 的 /32。
2. 建议从已核实的源码构建新环境，仅迁移合成演示数据。原机使用多轮 Compose 覆盖挂载，旧目录单独复制会漏掉新版服务。若考虑跨区镜像，先核对[华为云镜像复制限制](https://support.huaweicloud.com/intl/zh-cn/ims_faq/faq_20190802_2.html)和控制台目标区域。避免把旧 SSH 密钥、访问令牌、测试账号口令和历史日志整机带到公开实例。
3. 按仓库 [Linux 环境说明](../../infra/linux/CLOUD-ACCEPTANCE.md)准备发布包和独立的环境文件。项目当前后端包使用 JDK 17 和 Maven 的 `-Dprofiles.active=local` 资源过滤，检查 JAR 内的 `bootstrap.yml` 没有未替换的占位符。这里的构建参数不决定公网授权。香港另建运行配置和独立凭据，不套用北京私有实例的固定地址检查。
4. 空白环境按仓库 `manage.py` 的 verify、init、start、status 流程执行。已有数据走[备份恢复流程](../../infra/backup/README.md)，恢复前确认新库隔离，核对旧 SQL 原始字节和迁移记录，不把一键初始化重复应用到恢复库。确认已执行登记号 750，核对备注权限。单独迁移 MinIO 对象，更新商品、店铺、轮播等图片的地址，重建搜索索引，抽查数据库与搜索两边的结果一致。不要把运行中的 MySQL 数据目录直接复制到新实例。
5. 外部仅经 `cloudflared` 建立出站隧道，保持站点、网关、MinIO 和中间件端口只供本机或内部网络访问。限制性防火墙须允许 Tunnel 的 7844 出站。只有采用其他直连方案才需要额外规划公网 Web 入站端口。

**当前发布包检查**　`python -B infra/linux/verify-deployment.py --compose` 通过 197 项离线检查。现有 `infra/local/.runtime` 缺少 `site-build.json`，通用打包器的 `--check` 尚未通过。北京使用的是基于已有镜像和旧服务包的增量部署。香港新机需要完整包。待选定网址后，在独立构建环境按 [start-backend.ps1](../../infra/local/scripts/start-backend.ps1) 和 [sites.ps1](../../infra/local/scripts/sites.ps1) 的构建及启动流程产生真实的 `backend-build.json`、`backend-pids.json` 和 `site-build.json`。再用相同运行目录执行 `python infra/linux/package-release.py --runtime <运行目录> --check`，通过后才输出完整包。不要手写或复制其他版本的构建记录。

2027 年 1 月 2 日对北京测试库的只读抽查中，1,170 条商品主图、1 条轮播图、3 家店铺中的 2 个店铺标识使用了本机回环地址。商品数据包含历史压测样本。当时在售的 3 个商品名称不同，但共享同一主图和同一组图地址。通过北京本机 MinIO 读取，3 个主图请求均返回 HTTP 200，内容摘要相同。迁移前需选定实际展示的商品集，为它们配好对应图片并更新地址。只迁移这批压测数据会让公开商城看起来只有几件商品且图片重复。

## 3. 配置域名与接口

将下列示例换为最终域名。配置位置参考 [runtime.env.example](../../infra/linux/runtime.env.example)。公开实例默认关闭测试控制，模拟交易放在受限测试环境。

```dotenv
MORROW_SITE_PUBLIC_ORIGIN=https://shop.example.com
MORROW_FILE_PUBLIC_ORIGIN=https://files.example.com
MORROW_AUTH_CAPTCHA_PUBLIC_BASE_URL=https://shop.example.com/api
MINIO_API_CORS_ALLOW_ORIGIN=https://shop.example.com,https://merchant.example.com,https://admin.example.com
MORROW_PAYMENT_ADAPTER=disabled
MORROW_PAYMENT_TEST_CONTROL_ENABLED=false
MORROW_BALANCE_TEST_CREDIT_ENABLED=false
MORROW_AUTH_SMS_TEST_SINK_ENABLED=false
```

1. 在 Cloudflare 上新增域名并按提示完成 DNS 托管。在 Zero Trust 里新建 Tunnel，按控制台命令将连接器安装到香港 ECS，确认状态健康。连接器令牌只保存在服务器。配置两个公开主机名，分别指向香港上两个只监听回环的代理。可自行选用未占用的本地端口。
2. `origin.example.com` 只接收 `/api/` 下的业务路径。若复用站点 Nginx 的 5180 等端口，保留 `/api`，由[站点代理](../../infra/linux/nginx.conf)去掉一次。若新建 API 专用代理并直连网关 8000，则在该代理去掉一次。禁止访问内部服务接口、测试付款回调、测试充值、短信读取、运维和调试路径。优先按业务路径和允许的方法配置。关闭 API 缓存。
3. 为 origin 创建 [Access 服务令牌](https://developers.cloudflare.com/cloudflare-one/access-controls/service-credentials/service-tokens/)，Access 策略选 Service Auth。三个 Pages 项目分别配置服务端加密变量。Pages Functions 添加 `CF-Access-Client-Id` 和 `CF-Access-Client-Secret`，忽略访客自带的同名头。保留商城原始 `Authorization`、`locale`、`Idempotency-Key`、请求体和查询参数。禁止转发到访客指定的目标主机，禁止将令牌带到跳转地址。前端公开构建变量中不要存放任何密钥。
4. `files.example.com` 按[对象代理示例](../../infra/linux/edge-nginx.conf.example)保留签名中的 Host、路径及完整查询参数。只开放指定桶和必要的方法。私有下载、上传和签名响应禁止缓存，不记录签名参数。不要公开 MinIO 控制台。数据库里如果已有 `http://127.0.0.1:19000/...` 等绝对地址，需先更新来源数据。当前 [mediaUrl](../../frontend/morrow-web/src/lib/media.ts) 对绝对链接直接返回。

## 4. 在 Cloudflare 上发布三站

使用仓库要求的 Node.js 和 pnpm。在仓库根目录用 PowerShell 构建，下面的链接都要替换。

```powershell
$env:VITE_CONSUMER_URL = 'https://shop.example.com'
$env:VITE_MERCHANT_URL = 'https://merchant.example.com'
$env:VITE_PLATFORM_URL = 'https://admin.example.com'
$env:VITE_API_BASE_URL = '/api'
$env:VITE_MEDIA_BASE_URL = 'https://files.example.com'
pnpm install --frozen-lockfile
pnpm run build:sites
pnpm run check:sites
```

| Pages 项目名示例 | 上传目录 |
| --- | --- |
| morrow-consumer | `frontend/morrow-consumer/dist` |
| morrow-merchant | `frontend/morrow-merchant/dist` |
| morrow-platform | `frontend/morrow-platform/dist` |

在 Workers & Pages 创建三个 Pages 项目。为每站添加 [Pages Functions 多段路由](https://developers.cloudflare.com/pages/functions/routing/) `functions/api/[[path]].js`，按上一节代理业务请求。该函数需在上线前实现和验证，当前 Vite 开发代理不随构建产物发布。保证历史路由刷新回到入口页，API 错误仍返回原始状态码和 JSON。

使用 [Wrangler 发布](https://developers.cloudflare.com/pages/get-started/direct-upload/)。在包含对应 `functions` 文件夹的工作目录中执行 `npx wrangler pages deploy <该站构建产物绝对路径> --project-name <该站项目名>`。单独拖拽静态目录不会编译函数。在每个项目的 [Custom domains](https://developers.cloudflare.com/pages/configuration/custom-domains/) 中绑定相应域名，确认 DNS 和 HTTPS 已生效。

## 5. 公开前的验收

- 关闭本机 SSH 隧道和电脑上的开发服务器。用手机蜂窝网络从外网打开消费者首页、搜索、详情、购物车和登录页，刷新深层链接并检查图片、验证码。
- 浏览器请求不指向 localhost、127.0.0.1、北京地址或明文 HTTP。未登录请求私有接口被拒绝。登录、退出和失效会话按预期工作。验证用户、商家、平台权限边界。
- 商家与平台站验证登录、员工只读权限、订单备注、跨店隔离和媒体访问。直访 origin 和未授权的管理站备用域名应被拒绝。
- 用测试账号核验签名上传、签名过期和内容隔离。确认未公开测试验证码、资金控制、后台默认口令和服务管理端口。只在受限 TEST 环境验收模拟付款、发货和退款。
- 通过后把消费者正式网址或二维码发给同学，后台仅向授权人员分发。香港验收完再决定是否释放北京资源，避免两地持续计费。
