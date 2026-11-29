# 鑫动商城 · Morrow

基于 Mall4Cloud 3.4 的互联网课程项目。当前优先完成三端网页原型：消费者购物与会员、商家管理、平台审核与运营。业务接口保留，真实服务和 uni-app 按任务清单继续集成。

当前前端v0.4.0：白色顶栏、橙红主操作、统一圆角/字重/反馈，已覆盖购物与两套管理工作区。[评审采纳与验证](docs/testing/前端设计优化-v0.4.md)。

## 检查页面原型

```powershell
cd frontend/morrow-web
pnpm install --frozen-lockfile
pnpm prototype
```

打开 <http://127.0.0.1:5174/prototype> 查看全部入口。顶部可切换消费者、商家、平台与数据状态；操作保存在当前浏览器会话，支持重置。原型付款不会产生实际资金操作。

[页面清单](docs/原型页面清单.md) · [接口预留 v0.3](docs/api/原型接口预留-v0.3.md)。原型使用本地演示数据；普通构建排除适配器、数据和示例图片。后端连接模式如下。

## 开始开发

Node 22.20+，pnpm 11.25.0。

```powershell
cd frontend/morrow-web
pnpm install --frozen-lockfile
Copy-Item .env.example .env.local
pnpm dev
```

访问 http://127.0.0.1:5173 。开发代理默认请求本机 8000 端口网关；在 `.env.local` 设置 `MORROW_API_TARGET`。后端未运行时显示加载失败及重试。

根目录提供 `pnpm dev`、`pnpm build`、`pnpm test`、`pnpm test:e2e` 快捷命令；依赖安装仍在前端目录执行。浏览器测试首次需 `pnpm exec playwright install chromium`。

## 协作入口

- [任务清单](docs/任务清单.md)：每轮完成项、待办、依赖及交接。
- [完整接口交接 v1](docs/api/接口开发总约定-v1.md)：274操作、262模型、字段/错误/权限/幂等、OpenAPI与Postman。
- [后端逐项实施清单](docs/api/后端接口实施清单-v1.md) · [前端迁移](docs/api/前端接口迁移-v1.md) · [验收场景](docs/api/接口验收场景-v1.md)
- [协作开发](docs/协作开发.md)：分支、提交、运行配置及提交边界。
- [当前进度](docs/progress.md) · [本轮验收](docs/testing/前端原型验收-v0.3.md)
- [课程与项目文档](docs/README.md)

本轮以消费者前端为重点，后端交接给 @Zxt-NWPU。每轮提交同步更新任务、接口及验收记录，在 PR 中 @ 协作者说明需要处理的任务编号。

## 目录

| 路径 | 内容 |
| --- | --- |
| `frontend/morrow-web` | 新消费者 PC 前端，Vue 3 / TypeScript / Vite / Pinia / Element Plus |
| `frontend/mall4cloud-uniapp` | 上游 H5、微信小程序 |
| `frontend/mall4cloud-multishop` | 上游商家后台 |
| `frontend/mall4cloud-platform` | 上游平台后台 |
| `backend` | 12 个应用服务及 common/api 聚合模块 |
| `database` | 上游初始化 SQL，项目迁移在此维护 |
| `docs` | 需求、设计、接口、任务、验证和来源材料 |
| `.github` | PR 模板和消费者前端 CI |

## 当前能力

消费者 PC 已有搜索、分类导航、价格/库存筛选、排序分页、商品详情、多 SKU、登录恢复、购物车、结算报价/提交、支付查询/二维码及订单列表/详情/取消/收货前端。普通模式业务请求经网关，原型模式单独加载演示适配器。Playwright 使用隔离的接口夹具验证前端契约。

报价和支付组接口待后端实现，地址与订单查询复用上游；退款、会员营销和三端联调仍在任务清单中；截图和测试通过不表示完整交易系统已验收。其他三个上游前端、Java 服务和规定中间件尚未完成本轮运行验证。

源码、锁文件、测试、CI、配置模板和共享文档提交 Git；提示词、本机配置、凭据、依赖缓存和构建产物排除。上游公开默认配置不用于本项目部署。

## 来源

固定上游 Mall4Cloud `3.4`，commit `ddbf6321b5cc05e08914817dd2ba9d03ef24104f`。保留 [LICENSE](LICENSE) 及版权，详见 [源码审计](docs/04-源码基线与差异审计.md)。课程 PDF/PPTX 保存在 `docs`，不改原件。
