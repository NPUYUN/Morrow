# Morrow Consumer

消费者原生微信小程序，v0.4.0。采用微信开发者工具的 TypeScript + Sass 编译插件。miniprogram/services/config.ts 默认 remote 模式，开发工具连接本机 http://127.0.0.1:8000。真机需配置已登记的 HTTPS 网关。切换 prototype 可使用离线目录和本机购物车。

本轮按消费者优化参考调整17页，详情及购物车接线修正见[交付记录](../../docs/design/消费者改版交付-2026-12-09.md)。本轮未运行类型检查、构建、巡检或业务测试；下列检查命令仅供后续恢复验证时使用。

## 打开与检查

微信开发者工具打开**本目录**，项目名`Morrow Consumer`，源码根为`miniprogram/`。点击“编译”后应出现鑫动商城首页。旧版九页曾通过官方SDK导航和渲染检查（390×762，基础库2.32.3），属于历史证据。当前17页含远程交易、售后/取件/介入、评价、会员和资料编辑；按本轮要求不运行模拟器和真机测试。

已有本机`project.config.json`时直接使用。新协作者先复制`project.config.example.json`为`project.config.json`，再选择自己的测试号。共享模板使用`touristappid`，本机实际AppID和工具偏好不提交。

仓库根目录执行：

```powershell
pnpm install --frozen-lockfile
pnpm check:mini:consumer
```

检查页面与组件文件、JSON、资源、导航、事件处理函数、SCSS 编译、严格 TypeScript，以及 7 项原型测试和 5 项结算巡检测试。结算测试使用内存模拟的账户和报价服务。实测远程报价需要在开发者工具登录测试账号，准备有效地址后运行 `pnpm mini:consumer -- smoke --require-quote`。

## CLI 开发

安装后在仓库根执行 `pnpm mini:consumer -- start`，再用 `status`、`page /pages/categories/categories`、`inspect <选择器>`、`tap <选择器>`、`capture <名称>` 和 `smoke`。使用官方 miniprogram-automator 0.13.0，仅为开发依赖，不进入小程序运行时。Windows启动依赖PowerShell 7；默认自动化端口19420。CLI路径可通过WECHAT_DEVTOOLS_CLI覆盖。详见[CLI开发说明](../../docs/微信小程序CLI开发.md)。

截图与巡检JSON位于本目录.runtime/devtools，默认忽略；本机AppID和私有配置仍不提交。页面巡检完成后返回首页。

## 页面与数据

远程入口包含首页、分类、搜索、商品、购物车、结算、订单、登录、会员、店铺、地址、订单详情、支付、售后与评价。订单详情可查询物流。会员页面接积分账户、签到、流水、本人优惠券和消息。服务端未提供的能力会显示实际失败信息。

网络统一走 services/transport.ts，响应使用原始文本无损解析 ID。消费者会话在 session.ts 中隔离账户代次、轮换令牌。写入恢复使用原始正文和稳定幂等键。上传凭证、PUT 字节、complete、READY 查询见 attachments.ts。

离线数据使用 morrow.consumerMini.prototype.*，远程账户不会导入这些数据。正式请求失败后保留失败状态。

2026-12-09 交付以源码为准，本轮按用户要求没有执行模型测试、模拟器巡检或真实交易联调。旧九页离线巡检记录对应 v0.2.1。

## 提交边界

提交源码、资源、类型、检查脚本、配置模板和文档。忽略实际/私有项目配置、依赖、缓存、构建产物与设计提示记录。类型文件保留腾讯MIT版权；GetApp泛型约束与[官方声明](https://github.com/wechat-miniprogram/api-typings/blob/master/types/wx/lib.wx.app.d.ts)一致。当前使用WebView渲染以适配Grid布局；基础库版本沿用本机2.32.3，未调整用户工具设置。
