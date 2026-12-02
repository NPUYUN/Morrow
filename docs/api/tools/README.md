# Morrow API 契约维护

本目录随 Morrow 仓库独立使用，不依赖相邻的 `Morrow-frontend` checkout。生成器从本仓库 `backend/` 扫描源码，所有导入均为同目录模块。

在仓库根目录运行，Python 3.12：

```powershell
python -m pip install -r docs/api/tools/requirements.txt
python docs/api/tools/build_contract.py
python docs/api/tools/validate_contract.py
```

修改入口：`contract_models.py` 字段模型与响应场景，`contract_operations.py` 方法/路径/身份/权限/优先级/规则，`contract_errors.py` 错误码。`source_inventory.py` 只做 Spring 注解静态路径扫描；`build_contract.py` 生成 OpenAPI、操作/字段文档、Postman 模板及机器清单。手写总约定、迁移、验收场景和响应差异记录按需同步。

生成的 OpenAPI 和源码清单用规范化的 backend Java 相对路径及内容计算 SHA-256，不嵌入 Git 提交号、绝对路径或运行时间。当前 checkout HEAD 与运行时间只写入 `.gitignore` 排除的 `docs/api/contract-generation-run.json`。Windows/Linux 的 CRLF/LF 在计算前归一化；在源码不变时重复生成应保持提交产物无差异。

实施清单是协作者维护的工作记录，生成器只追加新项，保留完成状态/证据；删除操作时人工迁移旧行。不能直接修改生成JSON代替模型源，API contract CI会重新生成并检查差异。

校验范围：本地引用、参数/请求/响应各命名示例的 JSON Schema 2020-12 验证、权限元数据、错误码、源码证据存在、Postman 请求覆盖、操作/模型/实施清单覆盖、35 个管理模块映射、正反例及报价示例金额汇总。另检查代表性的 null/UNAVAILABLE 示例、错误示例、AUTH-008 `data: null` 与消费者响应不暴露 `SHIP`。不是完整 OpenAPI 元规范认证，也不执行 HTTP、数据库、支付渠道或事务测试。结果写入 `contract-validation-v1.json`；`runtimeBackendTested` 始终为 `false`，真实验收另写实施清单和测试证据。

`.github/workflows/api-contract.yml` 会重新生成受管产物并检查 Git diff。人工维护的实施清单只追加缺少的操作行，不覆盖现有状态或证据。

真实 HTTP 检查单独运行：

```powershell
python docs/api/tools/probe_http_contract.py
```

探针使用 `MORROW_API_BASE_URL`（含网关 `/api` 前缀）、原始 `MORROW_CONSUMER_TOKEN`、`MORROW_CONTRACT_ORDER_ID`，可选提供 `MORROW_CONTRACT_NO_SHIPMENT_ORDER_ID`、`MORROW_CONTRACT_UNKNOWN_ORDER_ID`、`MORROW_CONTRACT_FILE_ID`。无配置的场景逐项报告 `NOT_RUN`；连接失败或响应不符合 OpenAPI 会报告 `FAILED`。空注册请求只有设置 `MORROW_CONTRACT_REGISTER_INVALID_PROBE=1` 才发送。确认收货是写操作，只有设置 `MORROW_CONTRACT_RECEIPT_PROBE=1`，并同时提供专用测试订单 `MORROW_CONTRACT_RECEIPT_ORDER_ID`、原版本 `MORROW_CONTRACT_RECEIPT_VERSION`、显式稳定的 `MORROW_CONTRACT_RECEIPT_IDEMPOTENCY_KEY` 时才执行。结果未知时保留原订单、版本和键查询恢复，不生成随机新键重做；CI 不启用该开关。报告不记录网关地址、Token、响应体、测试 ID 或幂等键，写入被忽略的 `docs/testing/api-http-contract-probe.json`。

`.github/workflows/backend.yml` 执行 Java 17 的 `mvn -B -ntp -f backend/pom.xml test`；`summarize_surefire.py` 从嵌套模块 XML 动态汇总数目，失败报告作为 artifact 保留。该 Maven CI 与契约生成/探针 CI 独立于现有前端 CI。

生成稳定性检查用git diff；实际Token、签名密钥、运行配置不进模板，Postman需自行设置baseUrl/accessToken、种子ID与新幂等键。inside签名由受控适配器或测试脚本生成，不能仅填写示例nonce/timestamp当成有效鉴权。
