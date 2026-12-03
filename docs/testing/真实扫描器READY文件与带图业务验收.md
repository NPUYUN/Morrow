# 真实扫描器、READY 文件与带图业务验收

## 范围和当前证据

本记录覆盖 FILE 的 MinIO 上传、ClamAV 实扫、READY 发布、前端 PROCESSING 恢复，以及主评/追评和商品图片的业务引用。完整回归必须使用本机合成身份与独立夹具。

最终统一收尾见[消费者v0.11验收](消费者v0.11统一收尾验收.md)。本机已用JDK17重建12服务；ClamAV固定镜像和病毒库健康，MinIO公开/私有桶、下载/私有策略和三站CORS实测通过。初次缺少公开桶导致文件13 CLEAN后发布503，补齐初始化后用原fileId/key恢复READY。文件16在仅暂停scanner时保持PROCESSING，恢复容器后同key达到READY。此处为本轮新HTTP证据，不沿用旧98项PROCESSING记录冒充READY。

真实AFTERSALE/SHOP_QUALIFICATION上传达到READY，授权下载SHA-256一致、匿名访问403；有效PNG+标准ZIP内EICAR经FILE完整链进入REJECTED且无URL。商品图片POST/PUT、换图释放、同店第二员工复用、跨店拒绝、主评/追评图片引用及PENDING公开隐藏共42项显式业务检查通过。产品删除及图片删除都在TC终态/undo清零后执行，独立员工/角色清理；合成PENDING评价、REVIEW图片引用与SQL完成状态订单保留审计。订单完成状态由SQL夹具建立，不能作为实际支付/履约证据。

## 部署要求

- `infra/local/docker-compose.yml` 固定 Cisco Talos 官方镜像 `clamav/clamav:1.4.7-debian13-slim` 的多架构 manifest digest，并将病毒库保存在 `clamav-data` named volume。重建服务时保留此卷。
- ClamD 只发布在 `127.0.0.1:${CLAMAV_PORT}`；Windows 主机上的 Java 服务使用 `CLAMAV_HOST=127.0.0.1`、`CLAMAV_PORT=3310`。不可把 Compose 服务名配置给主机进程。
- 容器健康检查先读取 ClamD `VERSION` 并要求已加载的签名库编号非零，再通过 `clamdscan --stream` 实际扫描 EICAR 无害测试模式并要求命中。首次下载/加载病毒库时会保持未健康；`start-infra.ps1` 最长等待 20 分钟。
- FILE 业务负样本使用有效 1×1 PNG 后附标准 ZIP，ZIP 内为未修改的 68 字节 `eicar.com`。收尾时 Python 构造的该结构样本经真实容器 `clamdscan --stream` 扫描，返回退出码 1、`stream: Eicar-Test-Signature FOUND`；标准独立 EICAR 和 ZIP 也命中。旧样本“PNG 后直接附 EICAR 文本”实扫为 OK，不能用于感染拒绝断言。没有修改扫描策略或添加自定义签名。上述容器样本证据仍须结合 FILE HTTP 的 REJECTED 且无 URL 结果，才算业务感染拒绝通过，不得将 MIME 拒绝当作扫描成功。
- Windows AMSI 拒绝了包含固定编码测试归档的旧脚本形式，现已移除编码归档：脚本保留明确可读的标准 EICAR 说明，只在显式 `-IncludeInfectionCheck` 时通过 `MemoryStream/ZipArchive` 在内存构造测试样本，不写 Windows 样本文件。默认命令只验证 CLEAN/READY，不报告感染拒绝通过。`-ValidateFixturesOnly` 可在不读取凭据、不访问网络/数据库、不写文件的情况下检查脚本加载和内存 ZIP 构造；本轮此模式已实际执行成功。若终端防病毒仍阻止该显式安全测试，保留拦截记录，在 Linux 容器中完成同一标准测试，不禁用防病毒或增加例外。
- 上传上限为 50 MiB；ClamD 的单文件/INSTREAM 限额为 64 MiB，扫描上限为 128 MiB。

## 主对话执行顺序

1. 本机确认 `.env` 中的 `CLAMAV_HOST=127.0.0.1`、`CLAMAV_PORT=3310`；不要复制或回显 `.env`。按主对话的串行流程启动基础设施、应用并重建 biz 服务。确认容器健康状态为 `healthy`，且健康检查日志无签名加载错误。
2. 用合成消费者验证公开 REVIEW 图片：

   ```powershell
   ./infra/local/scripts/verify-file-ready.ps1 -Scene REVIEW -KeepReadyFile
   ```

   记录返回的 READY `fileId`。脚本执行 upload-ticket、只带签名头的原始字节 MinIO PUT、FILE-002、FILE-003、真实 CLEAN 扫描和 READY URL 下载 SHA-256 对比。评价主评和追评各需一张独立 READY 图片，因此为主评/追评准备时将此命令分别运行两次。感染拒绝需单独明确执行 `verify-file-ready.ps1 -Scene REVIEW -IncludeInfectionCheck`，或由主对话在 Linux 内存中构造同一标准归档并走真实 FILE 上传链路；要求 `REJECTED` 且没有 URL，不能以默认 positive 命令替代。

3. 分别验证私有售后凭证、资质上传者短时 URL及匿名访问：

   ```powershell
   ./infra/local/scripts/verify-file-ready.ps1 -Scene AFTERSALE
   ./infra/local/scripts/verify-file-ready.ps1 -Scene SHOP_QUALIFICATION
   ```

   `SHOP_QUALIFICATION` 使用未建店消费者身份上传。脚本下载授权 URL 并核对 SHA-256，再移除签名查询参数匿名读取，要求匿名请求失败。终态、未引用的合成文件通过 FILE 删除接口清理；非终态文件保留，不得手工删除对象或状态行。

4. 按需验证扫描服务不可用后的同 fileId 恢复。由主对话先确认没有其他并行 FILE 验收，再仅停止 ClamAV 服务（保留 `clamav-data` 卷），随后运行：

   ```powershell
   ./infra/local/scripts/verify-file-processing-recovery.ps1 -Phase Begin
   ```

   `Begin` 在 scanner 不可达时取得票据、PUT 字节，记录 fileId、SHA-256、原完成键（不保存 Token/凭据），执行第一次 complete，并要求仍为 `PROCESSING`。主对话恢复同一个 ClamAV 容器并等待 EICAR 健康检查成功，然后运行：

   ```powershell
   ./infra/local/scripts/verify-file-processing-recovery.ps1 -Phase Resume
   ```

   `Resume` 使用已保存的 fileId、完成键和摘要重放 complete，再读取同一 fileId，要求 READY 并核对下载字节摘要。不发新票据、不删卷；UNKNOWN/PROCESSING 继续保留状态文件，先查清再清理。

5. 为商品图片准备两个 PRODUCT 场景的 READY 文件。分别执行两次以下命令，并保留脚本输出的两个 fileId：

   ```powershell
   ./infra/local/scripts/verify-file-ready.ps1 -Scene PRODUCT -KeepReadyFile
   ```

   用专属合成商家和有效类目 ID 执行真实 ProductWrite HTTP 创建/更新：

   ```powershell
   ./infra/local/scripts/verify-product-image-write.ps1 `
     -CategoryId <有效平台类目ID> `
     -ShopCategoryId <本店类目ID> `
     -FileId <原图READY-fileId> `
     -ReplacementFileId <替换图READY-fileId>
   ```

   脚本经过正式商家 SPU POST/PUT 入口，核验原图被引用后删除返回 `409 RESOURCE_IN_USE`，换图后新图仍受保护。默认创建无销售属性的单 SKU 草稿；如需额外覆盖规格支路，可传 `-SaleAttributeId <有效销售属性ID>`，同时声明 `规格:标准`。脚本保留旧图、草稿和新图，由主对话核对 TC/全局事务终态及 undo 清零后，通过 FILE-004 删除旧图证明引用已释放，再通过正式商品/文件接口清理剩余夹具；不得在 TC/全局事务仍为 UNKNOWN 时清理。另以同店第二员工复用该店图片更新一次；跨店请求应拒绝，不要只用前端隐藏按钮代替权限验收。

6. 消费者评价使用订单组提供的**专属已完成合成订单**，其中至少两个不同 `orderItemId`。不得对演示订单或真实客户订单写评价。将步骤 2 的 REVIEW READY 文件用于一行主评，再以另一张 REVIEW READY 文件追评；使用不同的随机 `Idempotency-Key`。主评请求示例：

   ```http
   POST /mall4cloud_product/a/reviews
   Authorization: <原始 accessToken>
   Idempotency-Key: <至少16位随机键>
   Content-Type: application/json
   ```

   ```json
   {"orderItemId":"<A行ID>","rating":5,"content":"仅合成数据的图片评价","imageFileIds":["<READY fileId>"],"anonymous":true}
   ```

   要求返回 PENDING，另一行仍可主评；公开评价列表和公开聚合不得显示 PENDING。对返回的 reviewId 追评：

   ```http
   POST /mall4cloud_product/a/reviews/<reviewId>/append
   Authorization: <原始 accessToken>
   Idempotency-Key: <另一随机键>
   Content-Type: application/json
   ```

   ```json
   {"content":"仅合成数据的图片追评","imageFileIds":["<另一张READY fileId>"],"version":1}
   ```

   要求本人列表 `canAppend=false`、版本递增；再次提交旧链接必须返回 `REVIEW_ALREADY_APPENDED`。引用中的两张评价图片删除都应被拒绝。评价审核/奖励入口不在本轮范围；没有受支持的撤销入口时保留合成 PENDING 评价，并明确登记清理依赖，不直接改表。

7. 对所有用例核对 FILE 删除、业务引用和全局事务 undo 状态。仅当每项都为终态且 undo 清零后，才能用正式商品/评价/文件业务 API 清理夹具。私有附件没有真实售后/资质引用时只能验证上传者的短时 URL 与匿名拒绝，不能声称完成了售后授权读链路。

上传和商品脚本会在 `infra/local/.runtime/` 写入每次独立夹具的恢复记录，只保存 ID、摘要、原 complete key 和处理阶段，不保存 Token、密码或签名 URL。POST/PUT 结果未知时保留记录，先按 fileId、SPU ID 或唯一 merchantCode 查明状态，不能直接重跑创建。`verify-file-ready.ps1` 和 `verify-product-image-write.ps1` 支持 `-AccountEnvPrefix <进程环境变量前缀>`，用该前缀下的 `_PHONE`（消费者）或 `_USERNAME`（商家）及 `_PASSWORD` 读取专属合成账户；不得为了验收给公共演示商家扩大权限。

## 可独立运行的自动化测试

扫描器、FILE 状态和引用保护：

```powershell
mvn -f backend/pom.xml -pl mall4cloud-biz -am `
  -Dtest=ClamAvFileScannerTest,FileAssetServiceTest `
  -Dsurefire.failIfNoSpecifiedTests=false test
```

前端 PROCESSING 恢复及会话隔离：

```powershell
pnpm --dir frontend/morrow-web exec vitest run src/api/files.test.ts
```

已有商品引用事务单元测试（不启动共享服务）：

```powershell
mvn -f backend/pom.xml -pl mall4cloud-product -am `
  -Dtest=ProductImageReferenceTest,ProductWriteAdapterTest `
  -Dsurefire.failIfNoSpecifiedTests=false test
```

## 本轮实现边界

- READY 仍只由 `ClamAvFileScanner` 的 CLEAN 结果触发；仅完整 `stream: OK` 回复判为 CLEAN，未知、多行、daemon ERROR 或未终止回复不能发布 READY。感染为 REJECTED，不可用/超时/未就绪维持 PROCESSING。单元测试用本地 fake ClamD 只验证协议与超时，不代替上述真实 EICAR 容器验证。
- 文件恢复 UI 在当前 REVIEW/追评/售后上下文列出待恢复文件，用户可手动 GET 原 fileId；只有 READY 可提交。会话摘要、业务路由上下文、原 complete key/body/hash 都留在当前站点 sessionStorage，PUT 继续只发签名凭证头和原始字节。
- 商家商品正式页仍是只读参考；本轮脚本验证后端 ProductWrite 入口，不代表商品编辑 UI 已交付。
- 文件服务与订单评价测试为完整业务清理提供依赖；如果专属订单行、第二同店员工、类目夹具、文件审计/undo 或评价审核撤销能力未准备，则如实标记未执行并保留非终态记录。
