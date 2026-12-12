# 微信小程序 CLI 开发

2026-12-07，已在本机 Morrow Consumer 验证。使用微信官方开发者工具 CLI 与官方 `miniprogram-automator@0.13.0`，不需要另装第三方 MCP。

## 日常命令

仓库根执行，先安装锁定依赖。Windows 启动脚本需要 PowerShell 7（pwsh），工程已有本机 project.config.json；协作者按小程序 README 创建自己的配置。

```powershell
pnpm mini:consumer -- start
pnpm mini:consumer -- status
pnpm mini:consumer -- page /pages/categories/categories
pnpm mini:consumer -- inspect .category-choice
pnpm mini:consumer -- tap .category-choice
pnpm mini:consumer -- capture categories
pnpm mini:consumer -- smoke
```

选择器应取当前 WXML 中的实际 class；`inspect` 读取元素，`tap` 模拟点击。`smoke` 走九个注册页面并保存截图，最后回到首页；不添加购物车夹具、不登录、不建单。生成文件在 `frontend/morrow-consumer-miniprogram/.runtime/devtools/`，不提交。

启动时调用本机 `cli.bat auto --project <工程绝对路径> --auto-port 19420`，随后 SDK 连接 `ws://127.0.0.1:19420`。通过 getApp 的 application 标记确认当前项目。`WECHAT_DEVTOOLS_CLI` 可覆盖 CLI 路径；`MORROW_MINI_AUTO_PORT` 可覆盖端口。同一项目只保留一个自动化控制者。

CLI 安装路径本机为 `D:/微信web开发者工具/cli.bat`。工具退出不关闭开发者工具窗口；没有使用上传、发布、真实微信登录或支付命令。本机 CLI/HTTP 服务已开启；新环境若提示未开启，需在开发者工具安全设置中手动开启后重试。

## 已验证及限制

| 能力 | 本机结果 |
| --- | --- |
| 打开项目并连接 SDK | 已通过，中文工程路径可用 |
| 当前页面 / 数据 / 系统信息 | 已通过；公共摘要不输出密码、会话和 AppID |
| 页面导航、元素查询与点击 | SDK 支持，命令入口已提供 |
| 九页自动巡检、原生模拟器截图 | 已通过，390×762、基础库2.32.3 |
| 构建、预览、上传命令 | 官方 CLI 有相应能力；本轮未执行上传或发布 |
| 真机、正式微信渠道 | 未验收 |

先调用 currentPage/systemInfo 初始化桥接，再 evaluate；本机新工具直接 evaluate 曾超时。Windows 使用 pwsh 调用 bat，再 SDK connect，避开 Node 直接 spawn bat 的兼容问题。`cli agent render/get-dom` 操作的是 Agent 卡片，不是小程序页面树；不作为本项目 DOM 自动化入口。`cli engine build` 本机返回不支持，未计为编译成功。

页面外观仍需看渲染图，但采集和导航现在由 CLI 批量完成。数据与事件定位优先用 SDK，减少手动切页及整窗截图。

来源：[微信官方 CLI 文档](https://developers.weixin.qq.com/miniprogram/dev/devtools/cli.html)、[自动化快速开始](https://developers.weixin.qq.com/miniprogram/dev/devtools/auto/quick-start.html)、[官方 SDK npm 包及 README](https://www.npmjs.com/package/miniprogram-automator)。本机命令以已安装 CLI help 与 SDK 声明为准。
