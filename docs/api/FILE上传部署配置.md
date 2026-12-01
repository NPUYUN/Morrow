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

在 Nacos `application.yml` 配置 `biz.oss.private-bucket`、`biz.oss.public-endpoint`，并配置可选的 `biz.files.scanner.host`、`biz.files.scanner.port`、`biz.files.scanner.timeout-ms`。`private-bucket` 必须由运维预建，禁止匿名读取；`biz.oss.bucket` 用作 READY 的公开产品/评价图片桶，访问策略应与公开资源约定一致。签名 URL 使用 `biz.oss.public-endpoint` 作为浏览器可达的 MinIO origin，不能指向仅容器可访问的内部地址。

对公开桶和私有桶分别套用 [MinIO CORS 模板](../../infra/minio/morrow-files-cors.example.json)。模板含本地三站 5180/5181/5182 和当前 Nginx 示例域名；正式部署须将 Origin 替换为实际 HTTPS 三站域名。只开放 `PUT/GET/HEAD` 和签名所需的 `Content-Type`、`x-amz-*` 请求头。不要向浏览器发送商城 Token 或 Cookie。

部署需执行 `database/migrations/20261130_biz_file_asset_service.sql`；本机现已纳入 `prepare.ps1` / `apply-migrations.ps1` 的可重复增量流程。旧 `attach_file` 不会迁移成 READY 文件，现有旧上传数据需要重新上传才能用于新商品、评价或售后引用。不得将私有附件的桶设为公开读。

FILE-002 使用 `Idempotency-Key`，请求摘要绑定 fileId 和 SHA-256。单一 fileId 只能由首个完成键消费；同键同体恢复当前结果，不同键或不同体冲突。READY 对象复制到独立最终 key，之后仍有效的旧 PUT 凭证只可能覆盖暂存对象，不会污染已确认内容。
