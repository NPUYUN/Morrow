# 接口契约维护

在仓库根目录运行，Python 3.12：

```powershell
python -m pip install -r docs/api/tools/requirements.txt
python docs/api/tools/build_contract.py
python docs/api/tools/validate_contract.py
```

修改入口：contract_models.py字段模型，contract_operations.py具体方法/路径/身份/权限/优先级/规则，contract_errors.py错误码。source_inventory.py只做Spring注解静态路径扫描；build_contract.py生成OpenAPI、操作/字段文档、Postman模板及机器清单。手写总约定、迁移和验收场景同步修改。

实施清单是协作者维护的工作记录，生成器只追加新项，保留完成状态/证据；删除操作时人工迁移旧行。不能直接修改生成JSON代替模型源，API contract CI会重新生成并检查差异。

校验范围：本地引用、参数/请求/响应示例的JSON Schema 2020-12验证、权限元数据、错误码、源码证据存在、Postman请求覆盖、操作/模型/实施清单覆盖、35个管理模块映射、23组正反例、报价示例金额汇总。不是完整OpenAPI元规范认证，也不执行HTTP、数据库、支付渠道或事务测试。结果写contract-validation-v1.json；runtimeBackendTested始终false，真实验收另写实施清单和测试证据。

生成稳定性检查用git diff；实际Token、签名密钥、运行配置不进模板，Postman需自行设置baseUrl/accessToken、种子ID与新幂等键。inside签名由受控适配器或测试脚本生成，不能仅填写示例nonce/timestamp当成有效鉴权。
