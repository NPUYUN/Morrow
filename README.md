# 鑫动商城 · Morrow

基于 Mall4Cloud 3.4 的互联网课程项目。消费者、商家和平台三站已分批接入真实服务，当前集成版本0.15.0；本轮补齐商家验货私有凭证、评价回复幂等及原请求恢复，已交付范围、真实联调证据及后续任务见下方协作入口。

## 开始开发

Node 22.20+，pnpm 11.25.0。

```powershell
pnpm install --frozen-lockfile
pnpm dev:consumer
```

在仓库根目录执行。消费者、商家、平台分别通过`pnpm dev:consumer`、`pnpm dev:merchant`、`pnpm dev:platform`启动，端口为5180/5181/5182。代理默认请求本机8000网关；后端及本机私有配置按[运行说明](infra/local/README.md)初始化。共享兼容入口在`frontend/morrow-web`单独运行，端口5173。

根目录提供`pnpm build`、`pnpm test`、`pnpm test:e2e`和`pnpm test:sites`。依赖使用根目录共享锁文件；浏览器首次需`pnpm --dir frontend/morrow-web exec playwright install chromium`。

## 协作入口

- [任务清单](docs/任务清单.md)：每轮完成项、待办、依赖及交接。
- [前后端接口交接](docs/api/前后端接口交接.md)：当前字段、权限、幂等与各接口的交付边界。
- [协作开发](docs/协作开发.md)：分支、提交、运行配置及提交边界。
- [当前进度](docs/progress.md) · [最新验收](docs/testing/商家验货凭证与回复幂等收尾-2026-12-03.md)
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

消费者 PC 已有搜索、分类导航、价格/库存筛选、排序分页、商品详情、多 SKU、登录恢复和购物车交互。所有业务请求经网关，未加入应用内 Mock。Playwright 使用隔离的接口夹具验证前端契约。

结算、支付、订单、退款、会员营销和三端联调仍在任务清单中；截图和测试通过不表示完整交易系统已验收。其他三个上游前端、Java 服务和规定中间件尚未完成本轮运行验证。

源码、锁文件、测试、CI、配置模板和共享文档提交 Git；提示词、本机配置、凭据、依赖缓存和构建产物排除。上游公开默认配置不用于本项目部署。

## 来源

固定上游 Mall4Cloud `3.4`，commit `ddbf6321b5cc05e08914817dd2ba9d03ef24104f`。保留 [LICENSE](LICENSE) 及版权，详见 [源码审计](docs/04-源码基线与差异审计.md)。课程 PDF/PPTX 保存在 `docs`，不改原件。
