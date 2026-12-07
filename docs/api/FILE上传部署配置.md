# FILE 上传部署配置

本地和部署环境需先完成存储桶与扫描器配置，FILE-001—004 才会对浏览器可用。上传凭证固定 5 分钟；文件先进入私有暂存桶，校验内容、摘要和病毒扫描通过后才发布至对应的 READY 桶。未配置/不可用扫描器时状态保持 `PROCESSING`，不能引用或返回公开 URL。

## 浏览器入口

| 操作 | 方法与路径 | 请求/响应要点 |
| --- | --- | --- |
| 申请票据 | `POST /mall4cloud_biz/a/files/upload-ticket` | 请求 `scene/fileName/contentType/size/sha256`；响应 `fileId` 字符串、`uploadUrl`、`method=PUT`、签名 `headers`、UTC `expiresAt`、该用途 `maxSize` |
| 完成上传 | `POST /mall4cloud_biz/a/files/{fileId}/complete` | 必带 `Idempotency-Key`，请求体含 `sha256`；同键同体可恢复，换键/异体冲突；扫描处理中返回 `PROCESSING` |
| 查询状态 | `GET /mall4cloud_biz/a/files/{fileId}` | 只允许票据所有者；状态为 `UPLOADING/PROCESSING/READY/REJECTED`，仅 READY 有可用读取 URL |
| 删除文件 | `DELETE /mall4cloud_biz/a/files/{fileId}` | 只允许所有者；存在业务引用时拒绝删除 |

`fileId` 是十进制字符串。公开图片 READY 后返回公开资源 URL；售后、店铺资质和发票属于私有用途，仅业务服务通过 api-biz 内部引用桥获得 5 分钟签名读取 URL。内部 claim/release/access 不是浏览器 API，旧 `attach_file` 记录也不是可引用的 READY 文件。

在 Nacos `application.yml` 配置 `biz.oss.private-bucket`、`biz.oss.public-endpoint`，并配置可选的 `biz.files.scanner.host`、`biz.files.scanner.port`、`biz.files.scanner.timeout-ms`。`private-bucket` 必须在上传前创建并禁止匿名读取；`biz.oss.bucket` 用作 READY 的公开产品/评价图片桶，只开放匿名下载。本机启动会执行 `infra/local/scripts/initialize-minio.ps1`，从 Nacos 模板和同名环境变量幂等确保这两个桶及策略，保留已有对象和其他桶；独立部署仍须先完成对应初始化。签名 URL 使用 `biz.oss.public-endpoint` 作为浏览器可达的 MinIO origin，不能指向仅容器可访问的内部地址。

支持 BucketCors 的部署可参考 [CORS 模板](../../infra/minio/morrow-files-cors.example.json)，按实际版本和 HTTPS 三站域名配置。当前本机 MinIO 2024 镜像内的 `mc` 不提供 `cors set`，采用 Compose 环境变量 `MINIO_API_CORS_ALLOW_ORIGIN` 配置精确 origin；默认包含三站 5180/5181/5182、对应 localhost，以及旧开发入口 5173。初始化脚本实际验证所有已配置 origin 的 PUT / Content-Type 预检并拒绝未知 origin，未经核验不报告初始化成功。修改该环境变量后须重建 MinIO 进程并保留数据卷；不调用不支持的 S3 BucketCors API。浏览器 PUT 只携带签名所需的请求头，不发送商城 Token 或 Cookie。

部署需执行 `database/migrations/20261130_biz_file_asset_service.sql`；本机现已纳入 `prepare.ps1` / `apply-migrations.ps1` 的可重复增量流程。旧 `attach_file` 不会迁移成 READY 文件，现有旧上传数据需要重新上传才能用于新商品、评价或售后引用。不得将私有附件的桶设为公开读。

FILE-002 使用 `Idempotency-Key`，请求摘要绑定 fileId 和 SHA-256。单一 fileId 只能由首个完成键消费；同键同体恢复当前结果，不同键或不同体冲突。READY 对象复制到独立最终 key，之后仍有效的旧 PUT 凭证只可能覆盖暂存对象，不会污染已确认内容。

## 商家验货附件（2026-12-03）

`AFTERSALE_INSPECTION` 是独立私有用途，仅商家可申请，FILE-001 额外要求 `contextId=aftersaleId`。服务端通过内部订单桥核验当前店铺及 RETURNING 售后；其他用途不得携带 contextId。消费者 `AFTERSALE` 协议保持兼容，不能将其文件用于商家验货。图片上限10 MiB，MP4上限50 MiB，每次验货最多9个不同文件。

验货只认领扫描确认 CLEAN/READY、同店且同售后上下文的文件，引用类型为 `ORDER_AFTERSALE_INSPECTION`。商家售后详情的 `inspectionEvidence` 提供短时签名 URL，消费者响应省略该字段。验货写响应在全局事务内可以先返回无 URL 的 READY 元数据，客户端提交完成后回读详情。上传者仍可查询已绑定文件或重放原 complete，但新上传及认领只能发生在 RETURNING 状态；已引用文件拒绝普通删除。

增量迁移 `20261203_aftersale_inspection_file_context.sql` 分别升级 `mall4cloud_biz.morrow_file_asset.context_id` 和 `mall4cloud_order.order_aftersale_refund_outbox.global_xid`，已注册到 prepare/apply-migrations。验货引用和订单变更使用 Seata，全局结果不确定时不提前释放引用或发起退款。TC 清理终态记录后，待办恢复还需全局锁及持久化提交凭据，不能单凭 Finished 判定成功。

## 本机 ClamAV 扫描器

`infra/local/docker-compose.yml` 使用 Cisco Talos 发布的官方镜像 `clamav/clamav:1.4.7-debian13-slim`，并固定多架构 manifest digest `sha256:72cf8d43f4479f38c30bc76010e6d2659ef627df23e578948169f3498f60ef29`。镜像/部署说明见 [Cisco Talos ClamAV Docker 文档](https://github.com/Cisco-Talos/clamav/blob/main/README.Docker.md) 和 [官方镜像仓库](https://hub.docker.com/r/clamav/clamav)。病毒库持久化到 `clamav-data:/var/lib/clamav`，由镜像内 FreshClam 更新；不得为重建服务删除该卷。

ClamD 的 3310 端口只发布到 `127.0.0.1:${CLAMAV_PORT}`。Java 服务运行于 Windows 主机，因此 `CLAMAV_HOST` 应为 `127.0.0.1`，不能使用容器服务名。`Import-MorrowEnv` 会把空值修正为 loopback 默认值；`.env.example` 也给出该值。扫描最大文件/INSTREAM 限额为 64 MiB，覆盖当前 50 MiB 上传上限。

健康检查不以容器进程、端口或单独 `PING` 判定健康。它先读取 ClamD `VERSION` 并要求已加载的签名库版本非零，再用 `clamdscan --stream` 发送官方 EICAR 无害测试模式且只接受 EICAR 命中结果；这同时证明签名库已加载且 daemon 能完成流式扫描。`start-infra.ps1` 等待此检查成功后再继续。首次使用新卷需要下载签名库，应预留足够网络、磁盘和内存；建议 Docker 至少可用 2 GiB 内存和 1 GiB 空闲磁盘。初始签名下载或加载未完成期间，业务文件保持 `PROCESSING`。

Docker 不可用、签名库未就绪、连接失败、超时或 ClamD 返回不明结果都不会被解释为 CLEAN；状态只会在扫描确认后变为 `READY` 或 `REJECTED`。服务恢复后，对原 fileId 调用 FILE-003（GET）即可继续扫描，不需要重新发票据。真实链路脚本和剩余业务验收见 [真实扫描器与 READY 文件验收](../testing/真实扫描器READY文件与带图业务验收.md)。
