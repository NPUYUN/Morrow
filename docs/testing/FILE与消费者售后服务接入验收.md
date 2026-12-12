# FILE 与消费者售后服务接入验收

> 此文保留并行开发阶段记录。最终构建、迁移、修复和真实联调结论以[消费者 v0.9 统一收尾验收](消费者v0.9统一收尾验收.md)为准。

日期：2026-11-30。参考前端只读提交 `1a3804c9655bb2ada5eab1e94f69970ca41db420`；接口路径与字段以冻结 v1 OpenAPI 和验收场景为准。本轮代码位于 Morrow 工作区，未暂存、未提交。

## FILE-001—004 实现

新增 `/mall4cloud_biz/a/files` 的上传凭证、完成、查询、删除入口，以及 api-biz 内部文件引用 Feign 桥。所有公开 `fileId` 输出为十进制字符串；ID、`sysType`、用户与商家租户共同构成所有权，越身份的同数值 ID 不会匹配。

上传凭证有效 5 分钟，按 scene/MIME 限制：头像图片 1 MiB；商品、评价、横幅及售后图片 10 MiB；售后 MP4 50 MiB；资质图片/PDF、发票 PDF 10 MiB。服务端对私有 staging 对象再次检查真实字节数、声明 MIME、文件头魔数和 SHA-256。完成时将字节复制到独立 quarantine 快照；之后仍有效的旧 PUT 凭证只能覆盖 staging，不能污染已确认快照或 READY 对象。

扫描明确 CLEAN 后才发布 READY。ClamAV 未配置、超时或返回不可判定结果时保持 PROCESSING；感染文件成为 REJECTED。完成键与请求摘要持久化：同键同 SHA 查询/恢复原结果，异键或异体返回冲突；格式、摘要、MIME、大小、过期拒绝码随记录保存。暂存对象尚未到达时返回 FILE_NOT_READY，且不消费完成键。已删除文件的并发扫描不能重新转为 READY。

AFTERSALE、SHOP_QUALIFICATION、INVOICE 使用私有桶，只有内部签名读取桥按引用签发 5 分钟 URL，不返回公开链接。引用前锁定并验证 READY、owner/sysType/tenant/scene；引用持有期间删除返回 RESOURCE_IN_USE。claim/release 和删除锁定同一文件行。商品/评价公开图在引用桥回传公开 URL；私有文件的 URL 字段保持空值。旧 `attach_file` 未迁移为 READY。

迁移：`database/migrations/20261130_biz_file_asset_service.sql`。部署：见 [FILE 上传部署配置](../api/FILE上传部署配置.md) 与 `infra/minio/morrow-files-cors.example.json`。迁移未执行；私有 bucket、公开 endpoint、bucket CORS 与 ClamAV 均未在本轮真实环境变更。

## 前端真实 API 适配

- `src/api/files.ts` 实现 FILE-001—004 和上传流程；FILE-002 必带稳定 `Idempotency-Key`。UNKNOWN 后保留同一 fileId/键/摘要，重试前读取 FILE-003；PROCESSING 只查询状态。storage PUT 使用短时签名 URL、凭证 headers 和原始 File 字节，`withCredentials=false`，不走商城 API client，不附商城 Token/Cookie。登录账号变化会中止后续阶段；文件恢复键纳入本站退出/401 清理范围。
- 订单详情仍使用 `/mall4cloud_order/p/myOrder/order_detail`；本人售后读取 `/mall4cloud_order/a/aftersales/page`、`/{aftersaleId}`，申请与撤销使用 POST 和原幂等键；物流读取 `/mall4cloud_order/a/orders/{orderId}/logistics`，承运商字典读取 `/mall4cloud_order/ua/logistics/carriers`。
- 本人评价列表及主评/追评使用 `/mall4cloud_product/a/reviews/page`、`/a/reviews`、`/a/reviews/{reviewId}/append`。不请求旧 `member/{key}`。ReviewMine 使用 `canAppend`、`appendDeadline`、`appendContent`、`appendCreatedAt`、`orderItemId`；订单 ID 仅通过 `/mall4cloud_order/p/myOrder/search_order` 的明细关联得到，无法匹配则隐藏订单和追评链接。完成主评只关闭当前 orderItemId 的入口。
- 订单实付展示不以商品总额兜底；售后按钮以 availableActions 与逐行 refundableFee/refundableQuantity 为准；订单收货、主评响应即时更新页面状态。主评/追评图片在 ReviewMine 中按实际 URL 展示。

## 验证证据与限制

| 检查 | 结果 | 证据边界 |
| --- | --- | --- |
| 冻结安装与格式 | 通过 | `pnpm install --frozen-lockfile`、`pnpm format:check` |
| 前端类型检查 | 通过 | Vue/TypeScript 编译检查，不代表网关服务可用 |
| Vitest | 79 通过 | 包含文件完成请求的同键恢复、PUT 无凭据配置、场景大小限制、状态读取及站点清理；其余已有测试保持 |
| 消费者 Playwright | 34/34 通过 | 使用 Playwright API 夹具验证页面/请求适配；新增本机 Chromium→本机跨站存储 HTTP fixture 的原始 PUT，确认 Origin/允许 Origin、字节、Content-Type、无 Authorization/Cookie；不是 MinIO 或真实网关验收 |
| 三站与生产包隔离 | 普通/原型三站构建、`check:sites`、共享构建、生产隔离和普通隔离均通过；三站浏览器 60 通过/39 按角色跳过 | 原型适配器不作为普通模式后端证据 |
| FILE 数据库、MinIO、ClamAV | 未做真实验证 | 本轮按分工未运行 Maven、未执行迁移、未重启共享服务；没有通过 FILE 构建运行的服务可供 ticket→PUT→READY 验收 |
| 浏览器 CORS PUT | 本机浏览器跨站 PUT 夹具通过 | 请求携带本站 Origin，服务端回允许该 Origin，Chromium 上传原始文件且未带商城 Token/Cookie；本次未观察到 OPTIONS，真实 MinIO bucket 的预检策略、签名 URL 与生产站点 CORS 仍待部署后验证 |
| 隔离、私有 URL、引用/删除竞争 | 代码路径已实现，真实数据库与对象存储场景待验 | 本轮没有把静态检查或夹具结果写成并发业务验收 |

扫描器未配置/不可用时 PROCESSING 是明确边界，不能把测试适配器返回或旧附件记录当作 READY。

## 需要后续协作修正的精确接口点

统一收尾已修复评价 adapter 的 URL 映射，读取 biz 提供的公开 URL；商品图也已接入引用保护。真实扫描器未配置，带图 READY 与跨服务回滚证据仍待补充，不能把源码修复写成完整带图上传验收。

订单/售后、评价、库存、权限代码在 Morrow 工作区可见，但本轮没有运行它们的 Maven 测试或重启服务；以主对话统一 reactor 与真实联调结果为准。新增 `FilePolicyTest` 仅为测试源码，未运行。

## 移动端合同边界

消费者与商家仍使用 sysType=0/1，平台=2；本轮没有创建移动工程或新增角色。AUTH-013 是微信小程序 `wx.login code` 登录，AUTH-014 是带 bindTicket、手机号、短信 requestId/code 及幂等键的首次绑定；它们不是原生 App OAuth 合同。PAY-002 只接收 channel 与余额专用 paymentPassword，WECHAT 是否可用以服务端 channels/enabled/mode 为准，当前冻结模型没有小程序/App 专属支付参数。FILE-001—004 可复用所有权、scene、摘要、签名与状态契约，但小程序/App 的上传 API、合法上传域名、平台文件选择及本地会话安全存储仍须移动端适配验收。没有小程序/App 实包或真机证据。
